package com.holdhundredyear.trade;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.holdhundredyear.common.BizException;
import com.holdhundredyear.common.ErrorCode;
import com.holdhundredyear.event.NotifyPublisher;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.model.dto.PendingOrderDTO;
import com.holdhundredyear.game.model.dto.PlaceOrderDTO;
import com.holdhundredyear.game.model.enums.EraCode;
import com.holdhundredyear.game.model.enums.MarketState;
import com.holdhundredyear.market.QuoteBoardRegistry;
import com.holdhundredyear.market.entity.SysUser;
import com.holdhundredyear.market.entity.TradeRecord;
import com.holdhundredyear.market.entity.UserGameState;
import com.holdhundredyear.market.entity.UserPendingOrder;
import com.holdhundredyear.market.entity.UserPosition;
import com.holdhundredyear.market.mapper.SysUserMapper;
import com.holdhundredyear.market.mapper.TradeRecordMapper;
import com.holdhundredyear.market.mapper.UserGameStateMapper;
import com.holdhundredyear.market.mapper.UserPendingOrderMapper;
import com.holdhundredyear.market.mapper.UserPositionMapper;
import com.holdhundredyear.market.quote.Quote;
import com.holdhundredyear.market.quote.QuoteBoard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 限价挂单（2026-12-05）：当日有效，每跳撮合，收盘未成交自动作废。
 *
 * <p>它同时是 spec 附录 A.1 两条机制在游戏里的落点：
 * <ul>
 *   <li>纪元 3「流动性枯竭」——跌停封死时卖单每跳只成交委托量的两成（{@link #LIQUIDITY_DRAIN_RATIO}），
 *       其余继续排队；非股灾纪元跌停封死一律排不上；</li>
 *   <li>纪元 5「熔断日挂单作废」——熔断提前收工时当日挂单全部 {@code VOIDED}（{@link #voidAll}）。</li>
 * </ul>
 *
 * <p><b>冻结口径（不扣 balance）</b>：买单冻结 {@code sys_user.frozen_cash}，卖单冻结
 * {@code user_position.available_shares}；{@code balance} 与 {@code shares} 都不动，所以
 * 净资产 = balance + 市值 − 负债 的口径不受挂单影响。释放一律按股数比例（见 {@link #frozenOf}）。
 *
 * <p><b>并发协议</b>：{@link #place}/{@link #cancel} 与 TradeService 同款——世界锁 + 事务内提交，
 * 资金行与持仓行 FOR UPDATE 且固定"先资金后持仓"；{@link #match} 由
 * {@code WorldTickService.tickOne} 在世界锁与板锁内、同一事务里调用，自己不再取锁。
 *
 * <p>费率口径复用 {@code TradeService.commissionOf} / {@code STAMP_TAX_RATE}，不另立一套。
 */
@Service
public class PendingOrderService {

    /** 纪元 3 股灾「流动性枯竭」：跌停封死时卖单每跳只成交委托量的两成。 */
    static final double LIQUIDITY_DRAIN_RATIO = 0.2;

    private final QuoteBoardRegistry quoteBoardRegistry;
    private final SysUserMapper sysUserMapper;
    private final UserPositionMapper userPositionMapper;
    private final UserPendingOrderMapper pendingOrderMapper;
    private final TradeRecordMapper tradeRecordMapper;
    private final UserGameStateMapper userGameStateMapper;
    private final NotifyPublisher notifyPublisher;
    private final TransactionTemplate transactionTemplate;

    public PendingOrderService(QuoteBoardRegistry quoteBoardRegistry,
                               SysUserMapper sysUserMapper,
                               UserPositionMapper userPositionMapper,
                               UserPendingOrderMapper pendingOrderMapper,
                               TradeRecordMapper tradeRecordMapper,
                               UserGameStateMapper userGameStateMapper,
                               NotifyPublisher notifyPublisher,
                               PlatformTransactionManager transactionManager) {
        this.quoteBoardRegistry = quoteBoardRegistry;
        this.sysUserMapper = sysUserMapper;
        this.userPositionMapper = userPositionMapper;
        this.pendingOrderMapper = pendingOrderMapper;
        this.tradeRecordMapper = tradeRecordMapper;
        this.userGameStateMapper = userGameStateMapper;
        this.notifyPublisher = notifyPublisher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ------------------------------------------------------------------ 下单 / 撤单

    /** 挂单：校验通过即冻结资金或可卖股数，落一条 PENDING。 */
    public PendingOrderDTO place(long userId, PlaceOrderDTO dto) {
        requireParam(dto);
        quoteBoardRegistry.worldLock(userId).lock();
        try {
            return transactionTemplate.execute(status -> doPlace(userId, dto));
        } finally {
            quoteBoardRegistry.worldLock(userId).unlock();
        }
    }

    /** 撤单：退回尚未成交部分的冻结，状态转 CANCELLED。已成交/已作废的单子撤不掉。 */
    public void cancel(long userId, long orderId) {
        quoteBoardRegistry.worldLock(userId).lock();
        try {
            transactionTemplate.executeWithoutResult(status -> doCancel(userId, orderId));
        } finally {
            quoteBoardRegistry.worldLock(userId).unlock();
        }
    }

    private PendingOrderDTO doPlace(long userId, PlaceOrderDTO dto) {
        UserGameState gs = gameState(userId);
        requireTradingState(gs);
        requireLot(dto.getShares());
        String side = normalizeSide(dto.getSide());

        QuoteBoard board = quoteBoardRegistry.getOrLoad(userId);
        Quote quote = requireTradable(board, dto.getStockId());
        boolean overnight = isOvernight(MarketState.valueOf(gs.getMarketState()));
        BigDecimal limitPrice = requirePriceInRange(dto.getLimitPrice(), quote, dto.getStockId(), overnight);

        SysUser user = lockUser(userId);
        UserPendingOrder order = new UserPendingOrder();
        order.setUserId(userId);
        order.setStockId(dto.getStockId());
        order.setSide(side);
        order.setLimitPrice(limitPrice);
        order.setShares(dto.getShares());
        order.setFilledShares(0);
        order.setStatus("PENDING");
        order.setGameDay(gs.getCurrentDay());
        order.setCreatedTick(board.getTickIndex());

        if ("BUY".equals(side)) {
            BigDecimal frozen = frozenOf(limitPrice, dto.getShares());
            BigDecimal available = user.getBalance().subtract(nullToZero(user.getFrozenCash()));
            if (available.compareTo(frozen) < 0) {
                throw new BizException(ErrorCode.INSUFFICIENT_CASH);
            }
            user.setFrozenCash(nullToZero(user.getFrozenCash()).add(frozen));
            sysUserMapper.updateById(user);
        } else {
            UserPosition position = lockPosition(userId, dto.getStockId());
            if (position == null || position.getAvailableShares() < dto.getShares()) {
                throw new BizException(ErrorCode.INSUFFICIENT_SHARES);
            }
            position.setAvailableShares(position.getAvailableShares() - dto.getShares());
            userPositionMapper.updateById(position);
        }
        pendingOrderMapper.insert(order);
        return toDto(order, quote);
    }

    private void doCancel(long userId, long orderId) {
        UserGameState gs = gameState(userId);
        requireTradingState(gs);
        UserPendingOrder order = pendingOrderMapper.selectOne(new LambdaQueryWrapper<UserPendingOrder>()
                .eq(UserPendingOrder::getId, orderId)
                .eq(UserPendingOrder::getUserId, userId)
                .eq(UserPendingOrder::getStatus, "PENDING"));
        if (order == null) {
            throw new BizException(ErrorCode.ORDER_NOT_FOUND);
        }
        release(order);
        order.setStatus("CANCELLED");
        pendingOrderMapper.updateById(order);
    }

    // ------------------------------------------------------------------ 撮合（每跳）

    /**
     * 每跳撮合：由 {@code WorldTickService.tickOne} 在世界锁 + 板锁内、同一事务里调用。
     * 处理本账户所有仍 PENDING 的单子（2026-12-05 隔夜挂单：含昨天没成交的）；停牌股一律不成交。
     */
    public void match(long userId, QuoteBoard board, UserGameState gs) {
        List<UserPendingOrder> orders = pendingOrders(userId);
        if (orders.isEmpty()) {
            return;
        }
        boolean liquidityDrain = isLiquidityDrain(board);
        for (UserPendingOrder order : orders) {
            Quote quote = board.quote(order.getStockId());
            if (quote == null || quote.isHalted()) {
                continue;
            }
            int fill = fillableShares(order, quote, liquidityDrain);
            if (fill <= 0) {
                continue;
            }
            if ("BUY".equals(order.getSide())) {
                fillBuy(userId, order, quote, gs, board, fill);
            } else {
                fillSell(userId, order, quote, gs, board, fill);
            }
        }
    }

    /**
     * 本跳可成交的股数：限价没触及返回 0；涨停封死买单排不上、跌停封死卖单排不上——
     * 唯一的例外是股灾纪元的「流动性枯竭」，跌停封死时卖单还能成交两成。
     */
    private int fillableShares(UserPendingOrder order, Quote quote, boolean liquidityDrain) {
        double current = quote.getCurrent();
        double limit = order.getLimitPrice().doubleValue();
        int remaining = order.remainingShares();
        if ("BUY".equals(order.getSide())) {
            if (current > limit || !quote.canBuy()) {
                return 0;
            }
            return remaining;
        }
        if (current < limit) {
            return 0;
        }
        if (quote.canSell()) {
            return remaining;
        }
        if (!liquidityDrain) {
            return 0;
        }
        // 流动性枯竭：只成交剩余量的两成，向下取整到整手；凑不够一手就继续排队
        int part = (int) Math.floor(remaining * LIQUIDITY_DRAIN_RATIO / GameConstants.LOT_SIZE)
                * GameConstants.LOT_SIZE;
        return Math.max(0, Math.min(part, remaining));
    }

    private void fillBuy(long userId, UserPendingOrder order, Quote quote, UserGameState gs,
                         QuoteBoard board, int n) {
        SysUser user = lockUser(userId);
        BigDecimal price = priceOf(quote);
        BigDecimal amount = price.multiply(BigDecimal.valueOf(n));
        BigDecimal commission = TradeService.commissionOf(amount);
        BigDecimal total = amount.add(commission);

        // 冻结按股数比例释放；成交价不高于限价，实付不会超过释放额，可用现金只增不减
        user.setFrozenCash(nullToZero(user.getFrozenCash()).subtract(releaseOf(order, n)));
        user.setBalance(user.getBalance().subtract(total));
        sysUserMapper.updateById(user);

        UserPosition position = lockPosition(userId, order.getStockId());
        if (position == null) {
            position = new UserPosition();
            position.setUserId(userId);
            position.setStockId(order.getStockId());
            position.setShares(n);
            position.setAvailableShares(0); // T+1：当日买入不可卖
            position.setAvgCost(total.divide(BigDecimal.valueOf(n),
                    TradeService.costScale(order.getStockId()), RoundingMode.HALF_UP));
            userPositionMapper.insert(position);
        } else {
            int newShares = position.getShares() + n;
            BigDecimal newAvgCost = position.getAvgCost()
                    .multiply(BigDecimal.valueOf(position.getShares()))
                    .add(total)
                    .divide(BigDecimal.valueOf(newShares),
                            TradeService.costScale(order.getStockId()), RoundingMode.HALF_UP);
            position.setShares(newShares);
            position.setAvgCost(newAvgCost);
            userPositionMapper.updateById(position);
        }
        insertRecord(userId, order.getStockId(), "BUY", price, n, amount, commission,
                TradeService.ZERO_TAX, gs.getCurrentDay(), TradeService.chartTickIndex(board));
        markFilled(order, n);
        notifyFilled(order, quote, price, n, "买入");
    }

    private void fillSell(long userId, UserPendingOrder order, Quote quote, UserGameState gs,
                          QuoteBoard board, int n) {
        SysUser user = lockUser(userId);
        UserPosition position = lockPosition(userId, order.getStockId());
        if (position == null || position.getShares() < n) {
            // 持仓被强平/高利贷强卖清掉：挂单自然失效，不能凭空卖出
            order.setStatus("EXPIRED");
            pendingOrderMapper.updateById(order);
            return;
        }
        BigDecimal price = priceOf(quote);
        BigDecimal amount = price.multiply(BigDecimal.valueOf(n));
        BigDecimal commission = TradeService.commissionOf(amount);
        BigDecimal tax = amount.multiply(TradeService.STAMP_TAX_RATE).setScale(2, RoundingMode.HALF_UP);
        BigDecimal net = amount.subtract(commission).subtract(tax);
        user.setBalance(user.getBalance().add(net));
        sysUserMapper.updateById(user);

        int left = position.getShares() - n;
        if (left == 0) {
            userPositionMapper.deleteById(position.getId());
        } else {
            position.setShares(left);
            userPositionMapper.updateById(position); // available_shares 挂单时已冻结，不动
        }
        insertRecord(userId, order.getStockId(), "SELL", price, n, amount, commission,
                tax, gs.getCurrentDay(), TradeService.chartTickIndex(board));
        markFilled(order, n);
        notifyFilled(order, quote, price, n, "卖出");
    }

    private void markFilled(UserPendingOrder order, int n) {
        order.setFilledShares(order.getFilledShares() + n);
        if (order.getFilledShares() >= order.getShares()) {
            order.setStatus("FILLED");
        }
        pendingOrderMapper.updateById(order);
    }

    // ------------------------------------------------------------------ 收盘 / 熔断作废

    /**
     * 收盘作废：{@code gameDay <= day} 的所有仍 PENDING 的单子退回冻结并转 EXPIRED。
     *
     * <p><b>隔夜委托的正确语义（2026-12-05 修正）</b>：隔夜单是<b>收盘后挂的单</b>，
     * 不是"盘中挂的单能过夜"。两者靠时序自然区分：
     * <ol>
     *   <li>今天<b>盘中</b>挂的 A → 今天收盘结算调 expireAll(今天) → A 作废；</li>
     *   <li>今天<b>收盘后</b>挂的 B → expireAll 已经执行过了，B 留着 → 明天开盘参与撮合；</li>
     *   <li>明天收盘 expireAll(明天) → 把 gameDay ≤ 明天 的一并作废，于是 B 只活一个交易日。</li>
     * </ol>
     * 这与真实券商的"夜市委托仅下一交易日有效"一致，不需要新增字段。
     *
     * <p><b>必须早于 T+1 解冻</b>：解冻会把 available_shares 直接置成 shares，
     * 挂单冻结的那部分若还在单子里就会被重复放出来。
     */
    public void expireAll(long userId, int day) {
        List<UserPendingOrder> orders = pendingOrderMapper.selectList(
                new LambdaQueryWrapper<UserPendingOrder>()
                        .eq(UserPendingOrder::getUserId, userId)
                        .le(UserPendingOrder::getGameDay, day)
                        .eq(UserPendingOrder::getStatus, "PENDING")
                        .orderByAsc(UserPendingOrder::getId));
        for (UserPendingOrder order : orders) {
            release(order);
            order.setStatus("EXPIRED");
            pendingOrderMapper.updateById(order);
        }
    }

    /**
     * 熔断提前收工作废（spec 附录 A.1 纪元 5）：<b>当日</b>挂的单全部转 VOIDED 并退回冻结。
     *
     * <p>只作废当日的——熔断之后玩家还能挂隔夜委托（留到次日），那些不该被这次熔断清掉。
     */
    public void voidAll(long userId, int day) {
        List<UserPendingOrder> orders = pendingOrderMapper.selectList(
                new LambdaQueryWrapper<UserPendingOrder>()
                        .eq(UserPendingOrder::getUserId, userId)
                        .eq(UserPendingOrder::getGameDay, day)
                        .eq(UserPendingOrder::getStatus, "PENDING")
                        .orderByAsc(UserPendingOrder::getId));
        for (UserPendingOrder order : orders) {
            release(order);
            order.setStatus("VOIDED");
            pendingOrderMapper.updateById(order);
        }
        if (!orders.isEmpty()) {
            notifyPublisher.system(userId, day, "熔断：当日挂单作废",
                    "今天触发了熔断，今天盘中挂的单全部作废，冻结的资金与可卖股数已原路退回；"
                            + "收盘后挂的隔夜委托不受影响。");
        }
    }

    /** 退回尚未成交部分的冻结：买单按股数比例退 frozen_cash，卖单退 available_shares。 */
    private void release(UserPendingOrder order) {
        int remaining = order.remainingShares();
        if (remaining <= 0) {
            return;
        }
        if ("BUY".equals(order.getSide())) {
            SysUser user = lockUser(order.getUserId());
            user.setFrozenCash(nullToZero(user.getFrozenCash()).subtract(releaseOf(order, remaining)));
            sysUserMapper.updateById(user);
        } else {
            UserPosition position = lockPosition(order.getUserId(), order.getStockId());
            if (position != null) {
                position.setAvailableShares(position.getAvailableShares() + remaining);
                userPositionMapper.updateById(position);
            }
        }
    }

    // ------------------------------------------------------------------ 查询

    /** 仍挂着的单子（前端「当前委托」列表）：含隔夜的老单子。 */
    public List<PendingOrderDTO> list(long userId) {
        UserGameState gs = gameState(userId);
        QuoteBoard board = quoteBoardRegistry.getOrLoad(userId);
        List<PendingOrderDTO> result = new ArrayList<>();
        for (UserPendingOrder order : pendingOrders(userId)) {
            result.add(toDto(order, board.quote(order.getStockId())));
        }
        return result;
    }

    // ------------------------------------------------------------------ 内部工具

    /**
     * 该账户所有仍挂着的单子（2026-12-05 隔夜挂单：不再限当日）。
     *
     * <p>原先是「当日有效、收盘作废」；改成跨日有效后，挂单会一直留到成交或撤单。
     * 隔夜的卖单冻结量在 {@code SettlementService.unfreezeT1} 里要扣掉——否则 T+1 解冻
     * 把 available_shares 直接置成 shares，等于把冻结的股份又放出去一次。
     */
    private List<UserPendingOrder> pendingOrders(long userId) {
        return pendingOrderMapper.selectList(new LambdaQueryWrapper<UserPendingOrder>()
                .eq(UserPendingOrder::getUserId, userId)
                .eq(UserPendingOrder::getStatus, "PENDING")
                .orderByAsc(UserPendingOrder::getId));
    }

    /** 该账户各票被挂单冻结的可卖股数（T+1 解冻时要用：available = shares − 这个量）。 */
    public Map<Long, Integer> frozenSharesByStock(long userId) {
        Map<Long, Integer> frozen = new LinkedHashMap<>();
        for (UserPendingOrder order : pendingOrders(userId)) {
            if ("SELL".equals(order.getSide())) {
                frozen.merge(order.getStockId(), order.remainingShares(), Integer::sum);
            }
        }
        return frozen;
    }

    /** 买单冻结额 = 限价 × 股数 + 按该金额算的佣金（佣金最低 5 元按整单收一次）。 */
    private static BigDecimal frozenOf(BigDecimal limitPrice, int shares) {
        BigDecimal amount = limitPrice.multiply(BigDecimal.valueOf(shares));
        return amount.add(TradeService.commissionOf(amount));
    }

    /** 整单冻结额里属于 n 股的那一份（按股数比例）。 */
    private static BigDecimal releaseOf(UserPendingOrder order, int n) {
        BigDecimal full = frozenOf(order.getLimitPrice(), order.getShares());
        return full.multiply(BigDecimal.valueOf(n))
                .divide(BigDecimal.valueOf(order.getShares()), 2, RoundingMode.HALF_UP);
    }

    private boolean isLiquidityDrain(QuoteBoard board) {
        return board.getCurrentEra() != null && board.getCurrentEra().code() == EraCode.CRASH;
    }

    private static BigDecimal nullToZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private BigDecimal priceOf(Quote quote) {
        int scale = StockDefs.isEtf(quote.getStockId()) ? 3 : 2;
        return BigDecimal.valueOf(quote.getCurrent()).setScale(scale, RoundingMode.HALF_UP);
    }

    private void requireParam(PlaceOrderDTO dto) {
        if (dto == null || dto.getStockId() == null || dto.getLimitPrice() == null
                || dto.getShares() == null || dto.getSide() == null) {
            throw new BizException(ErrorCode.PARAM_ERROR);
        }
    }

    private static String normalizeSide(String side) {
        String upper = side.trim().toUpperCase();
        if (!"BUY".equals(upper) && !"SELL".equals(upper)) {
            throw new BizException(ErrorCode.PARAM_ERROR);
        }
        return upper;
    }

    private UserGameState gameState(long userId) {
        UserGameState gs = userGameStateMapper.selectOne(
                new LambdaQueryWrapper<UserGameState>().eq(UserGameState::getUserId, userId));
        if (gs == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return gs;
    }

    /**
     * 挂单/撤单的市场态门禁：<b>除终态外都允许</b>。
     *
     * <p><b>为什么不是"仅开盘时段"</b>（2026-12-05 修正）：隔夜委托就是<b>收盘后挂的单</b>，
     * 早先那道"仅两个开盘时段可挂单"的门禁把它整个挡在门外。真实券商里：
     * 盘中的委托当日有效、收盘自动作废；收盘后（夜市）挂的委托留到下一交易日。
     * 两条语义靠时序区分——{@code expireAll} 在收盘结算时执行过一次，
     * 之后挂的单自然就留到了次日。
     *
     * <p>午休挂单同样放行：下午开盘就会撮合。
     */
    private void requireTradingState(UserGameState gs) {
        MarketState state = MarketState.valueOf(gs.getMarketState());
        switch (state) {
            case FINISHED, BANKRUPT -> throw new BizException(ErrorCode.FINISHED_STATE);
            default -> {
                // 盘中挂单当日有效；收盘后挂单是隔夜委托。撮合只在 tick 推进时发生，
                // 收盘后单子挂着不动，不会凭空成交。
            }
        }
    }

    private void requireLot(int shares) {
        if (shares <= 0 || shares % GameConstants.LOT_SIZE != 0) {
            throw new BizException(ErrorCode.NOT_LOT);
        }
    }

    private Quote requireTradable(QuoteBoard board, long stockId) {
        Quote quote = board.getQuotes().get(stockId);
        if (quote == null) {
            throw new BizException(ErrorCode.STOCK_NOT_FOUND);
        }
        if (quote.isHalted()) {
            throw new BizException(ErrorCode.HALTED);
        }
        return quote;
    }

    /** 限价必须为正，且落在今日涨跌停之间（ETF 无涨跌停，只查正数）。 */
    private BigDecimal requirePriceInRange(BigDecimal limitPrice, Quote quote, long stockId, boolean overnight) {
        if (limitPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BizException(ErrorCode.ORDER_PRICE_INVALID);
        }
        int scale = StockDefs.isEtf(stockId) ? 3 : 2;
        BigDecimal price = limitPrice.setScale(scale, RoundingMode.HALF_UP);
        if (price.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BizException(ErrorCode.ORDER_PRICE_INVALID);
        }
        if (quote.isLimitless()) {
            return price;
        }
        // 隔夜委托按**预测明日**涨跌停校验（今收 × ±幅度）：今天的板到明天就失效了，
        // 明天的 prevClose 就是今天的收盘价。盘中挂单仍用今天的板。
        double upRaw = overnight ? quote.nextLimitUpPrice() : quote.limitUpPrice();
        double downRaw = overnight ? quote.nextLimitDownPrice() : quote.limitDownPrice();
        BigDecimal up = BigDecimal.valueOf(upRaw).setScale(scale, RoundingMode.HALF_UP);
        BigDecimal down = BigDecimal.valueOf(downRaw).setScale(scale, RoundingMode.HALF_UP);
        if (price.compareTo(up) > 0 || price.compareTo(down) < 0) {
            throw new BizException(ErrorCode.ORDER_PRICE_OUT_OF_RANGE);
        }
        return price;
    }

    /** 收盘后（含未开盘）挂的单是隔夜委托：要用预测明日涨跌停校验。 */
    private static boolean isOvernight(MarketState state) {
        return state != MarketState.MORNING_OPEN
                && state != MarketState.AFTERNOON_OPEN
                && state != MarketState.LUNCH_BREAK;
    }

    private SysUser lockUser(long userId) {
        SysUser user = sysUserMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getId, userId)
                .last("FOR UPDATE"));
        if (user == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return user;
    }

    /** 持仓行悲观锁 FOR UPDATE：与 lockUser 组成先资金后持仓的固定锁序。 */
    private UserPosition lockPosition(long userId, long stockId) {
        return userPositionMapper.selectOne(new LambdaQueryWrapper<UserPosition>()
                .eq(UserPosition::getUserId, userId)
                .eq(UserPosition::getStockId, stockId)
                .last("FOR UPDATE"));
    }

    private void insertRecord(long userId, long stockId, String tradeType, BigDecimal price, int shares,
                              BigDecimal amount, BigDecimal commission, BigDecimal tax, int gameDay,
                              int tickIndex) {
        TradeRecord record = new TradeRecord();
        record.setUserId(userId);
        record.setStockId(stockId);
        record.setTradeType(tradeType);
        record.setPrice(price);
        record.setShares(shares);
        record.setAmount(amount);
        record.setCommission(commission);
        record.setTax(tax);
        record.setGameDay(gameDay);
        record.setTickIndex(tickIndex);
        tradeRecordMapper.insert(record);
    }

    private void notifyFilled(UserPendingOrder order, Quote quote, BigDecimal price, int n, String verb) {
        String name = StockDefs.byId(order.getStockId()).name();
        boolean done = order.getFilledShares() >= order.getShares();
        notifyPublisher.system(order.getUserId(), order.getGameDay(),
                "挂单成交：" + name,
                name + " " + verb + " " + n + " 股，成交价 ¥" + price
                        + (done ? "，挂单已全部成交。" : "，挂单还剩 " + order.remainingShares() + " 股在排队。"),
                order.getStockId());
    }

    private PendingOrderDTO toDto(UserPendingOrder order, Quote quote) {
        PendingOrderDTO dto = new PendingOrderDTO();
        dto.setId(order.getId());
        dto.setStockId(order.getStockId());
        dto.setStockName(StockDefs.byId(order.getStockId()).name());
        dto.setSide(order.getSide());
        dto.setLimitPrice(order.getLimitPrice());
        dto.setShares(order.getShares());
        dto.setFilledShares(order.getFilledShares());
        dto.setStatus(order.getStatus());
        dto.setGameDay(order.getGameDay());
        dto.setCurrentPrice(quote == null ? null : quote.getCurrent());
        return dto;
    }
}
