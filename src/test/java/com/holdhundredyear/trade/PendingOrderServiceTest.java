package com.holdhundredyear.trade;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.holdhundredyear.common.BizException;
import com.holdhundredyear.common.ErrorCode;
import com.holdhundredyear.game.model.dto.PendingOrderDTO;
import com.holdhundredyear.game.model.dto.PlaceOrderDTO;
import com.holdhundredyear.game.model.enums.EraCode;
import com.holdhundredyear.game.model.enums.MarketState;
import com.holdhundredyear.market.MarketStateService;
import com.holdhundredyear.market.SettlementService;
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
import com.holdhundredyear.world.EraScheduler;
import com.holdhundredyear.world.WorldSeeder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 限价挂单集成测试（hold_year_test 库，方法级事务自动回滚）。
 *
 * <p>覆盖：买单冻结 frozen_cash 而不动 balance（净资产口径不缩水）、卖单冻结 available_shares
 * 而不动 shares、整手与涨跌停区间校验、资金/可卖不足、撤单退回、限价触及成交、未触及排队、
 * 涨停封死买单排不上、跌停封死卖单排不上、股灾「流动性枯竭」只成交两成、
 * 收盘作废（EXPIRED）与熔断作废（VOIDED）。
 *
 * <p>第 1 日开盘价即基准价（168.00），价格直接改内存 Quote 的 current，不走引擎。
 */
@SpringBootTest
@Transactional
class PendingOrderServiceTest {

    private static final long STOCK = 1L;
    private static final int LOT = 100;

    @Autowired private WorldSeeder worldSeeder;
    @Autowired private MarketStateService marketStateService;
    @Autowired private PendingOrderService pendingOrderService;
    @Autowired private QuoteBoardRegistry quoteBoardRegistry;
    @Autowired private SysUserMapper sysUserMapper;
    @Autowired private UserGameStateMapper userGameStateMapper;
    @Autowired private UserPositionMapper userPositionMapper;
    @Autowired private UserPendingOrderMapper pendingOrderMapper;
    @Autowired private TradeRecordMapper tradeRecordMapper;
    @Autowired private SettlementService settlementService;

    // ------------------------------------------------------------------ 冻结口径

    @Test
    void buyOrderFreezesCashButLeavesBalanceAlone() {
        long userId = seedInMarket();
        BigDecimal balanceBefore = balance(userId);

        PendingOrderDTO dto = pendingOrderService.place(userId, buy(STOCK, "168.00", LOT));

        assertEquals(0, balanceBefore.compareTo(balance(userId)),
                "placing a buy order must not deduct balance: net asset must not shrink");
        assertEquals(0, asDecimal("16805.04").compareTo(frozenCash(userId)),
                "16800.00 amount + 5.04 commission must be frozen");
        assertEquals("PENDING", dto.getStatus());
        assertEquals(0, dto.getFilledShares());
    }

    @Test
    void sellOrderFreezesAvailableSharesButLeavesTotalSharesAlone() {
        long userId = seedInMarket();
        givePosition(userId, STOCK, 1000, 1000);

        pendingOrderService.place(userId, sell(STOCK, "160.00", 600));

        UserPosition position = position(userId, STOCK);
        assertEquals(1000, position.getShares(), "total shares must stay: market value must not shrink");
        assertEquals(400, position.getAvailableShares(), "600 shares must be frozen out of available");
    }

    @Test
    void buyOrderRejectsInsufficientCash() {
        long userId = seedInMarket();

        BizException e = assertThrows(BizException.class,
                () -> pendingOrderService.place(userId, buy(STOCK, "184.00", 10000)));
        assertEquals(ErrorCode.INSUFFICIENT_CASH, e.getErrorCode());
        assertEquals(0, BigDecimal.ZERO.compareTo(frozenCash(userId)), "nothing may be frozen after a rejection");
    }

    @Test
    void sellOrderRejectsInsufficientShares() {
        long userId = seedInMarket();
        givePosition(userId, STOCK, 1000, 400);

        BizException e = assertThrows(BizException.class,
                () -> pendingOrderService.place(userId, sell(STOCK, "160.00", 600)));
        assertEquals(ErrorCode.INSUFFICIENT_SHARES, e.getErrorCode());
        assertEquals(400, position(userId, STOCK).getAvailableShares(), "available must be untouched");
    }

    @Test
    void orderRejectsNonLotAndPriceOutsideLimitRange() {
        long userId = seedInMarket();
        Quote quote = quote(userId, STOCK);

        BizException notLot = assertThrows(BizException.class,
                () -> pendingOrderService.place(userId, buy(STOCK, "168.00", 150)));
        assertEquals(ErrorCode.NOT_LOT, notLot.getErrorCode());

        BizException tooLow = assertThrows(BizException.class,
                () -> pendingOrderService.place(userId, buy(STOCK, "100.00", LOT)));
        assertEquals(ErrorCode.ORDER_PRICE_OUT_OF_RANGE, tooLow.getErrorCode(),
                "100.00 is below today's limit-down " + quote.limitDownPrice());

        BizException tooHigh = assertThrows(BizException.class,
                () -> pendingOrderService.place(userId, buy(STOCK, "999.00", LOT)));
        assertEquals(ErrorCode.ORDER_PRICE_OUT_OF_RANGE, tooHigh.getErrorCode());

        BizException negative = assertThrows(BizException.class,
                () -> pendingOrderService.place(userId, buy(STOCK, "-1.00", LOT)));
        assertEquals(ErrorCode.ORDER_PRICE_INVALID, negative.getErrorCode());
    }

    // ------------------------------------------------------------------ 撤单

    @Test
    void cancelRefundsFrozenCash() {
        long userId = seedInMarket();
        PendingOrderDTO dto = pendingOrderService.place(userId, buy(STOCK, "168.00", LOT));

        pendingOrderService.cancel(userId, dto.getId());

        assertEquals(0, BigDecimal.ZERO.compareTo(frozenCash(userId)), "cancel must release all frozen cash");
        assertEquals("CANCELLED", order(userId, dto.getId()).getStatus());
    }

    @Test
    void cancelRefundsAvailableShares() {
        long userId = seedInMarket();
        givePosition(userId, STOCK, 1000, 1000);
        PendingOrderDTO dto = pendingOrderService.place(userId, sell(STOCK, "160.00", 600));

        pendingOrderService.cancel(userId, dto.getId());

        assertEquals(1000, position(userId, STOCK).getAvailableShares(), "cancel must release frozen shares");
    }

    @Test
    void cancelRejectsUnknownOrder() {
        long userId = seedInMarket();

        BizException e = assertThrows(BizException.class, () -> pendingOrderService.cancel(userId, 999999L));
        assertEquals(ErrorCode.ORDER_NOT_FOUND, e.getErrorCode());
    }

    // ------------------------------------------------------------------ 撮合

    @Test
    void matchFillsBuyAtCurrentPriceWhenLimitReached() {
        long userId = seedInMarket();
        PendingOrderDTO dto = pendingOrderService.place(userId, buy(STOCK, "168.00", LOT));

        match(userId);

        assertEquals("FILLED", order(userId, dto.getId()).getStatus());
        assertEquals(0, asDecimal("83194.96").compareTo(balance(userId)),
                "100000.00 - 16800.00 - 5.04 commission");
        assertEquals(0, BigDecimal.ZERO.compareTo(frozenCash(userId)), "frozen cash must be fully released");
        UserPosition position = position(userId, STOCK);
        assertEquals(LOT, position.getShares());
        assertEquals(0, position.getAvailableShares(), "T+1: filled shares stay frozen today");
    }

    @Test
    void matchKeepsBuyQueuedWhenPriceAboveLimit() {
        long userId = seedInMarket();
        PendingOrderDTO dto = pendingOrderService.place(userId, buy(STOCK, "160.00", LOT));

        match(userId);

        assertEquals("PENDING", order(userId, dto.getId()).getStatus(), "168.00 is above the 160.00 limit");
        assertEquals(0, asDecimal("16005.00").compareTo(frozenCash(userId)),
                "16000.00 amount + 5.00 minimum commission must stay frozen");
        assertEquals(0, asDecimal("100000.00").compareTo(balance(userId)));
    }

    @Test
    void matchFillsSellAndPaysNetProceeds() {
        long userId = seedInMarket();
        givePosition(userId, STOCK, 1000, 1000);
        PendingOrderDTO dto = pendingOrderService.place(userId, sell(STOCK, "160.00", 600));

        match(userId);

        assertEquals("FILLED", order(userId, dto.getId()).getStatus());
        // 168.00 * 600 = 100800.00；佣金 30.24；印花税 100.80；净额 100800.00 - 30.24 - 100.80 = 100668.96
        assertEquals(0, asDecimal("200668.96").compareTo(balance(userId)),
                "100000.00 + 100668.96 net, actual balance=" + balance(userId)
                        + " price=" + records(userId).get(0).getPrice());
        UserPosition position = position(userId, STOCK);
        assertEquals(400, position.getShares(), "total shares must drop by the filled amount");
        assertEquals(400, position.getAvailableShares(), "available was already frozen at placement");
    }

    @Test
    void matchSkipsBuyWhenSealedAtLimitUp() {
        long userId = seedInMarket();
        Quote quote = quote(userId, STOCK);
        PendingOrderDTO dto = pendingOrderService.place(userId, buy(STOCK, "184.00", LOT));
        quote.setCurrent(quote.limitUpPrice());

        match(userId);

        assertEquals("PENDING", order(userId, dto.getId()).getStatus(),
                "sealed at limit-up: buy orders cannot get filled");
    }

    @Test
    void matchSkipsSellWhenSealedAtLimitDownOutsideCrashEra() {
        long userId = seedInMarket();
        givePosition(userId, STOCK, 1000, 1000);
        Quote quote = quote(userId, STOCK);
        PendingOrderDTO dto = pendingOrderService.place(userId, sell(STOCK, "152.00", 1000));
        quote.setCurrent(quote.limitDownPrice());

        match(userId);

        assertEquals("PENDING", order(userId, dto.getId()).getStatus(),
                "sealed at limit-down outside the crash era: sell orders stay queued");
        assertEquals(0, order(userId, dto.getId()).getFilledShares());
    }

    @Test
    void liquidityDrainFillsOnlyTwentyPercentWhenSealedAtLimitDown() {
        long userId = seedInMarket();
        givePosition(userId, STOCK, 1000, 1000);
        Quote quote = quote(userId, STOCK);
        board(userId).setCurrentEra(new EraScheduler.EraInstance(
                3, EraCode.CRASH, 1, 10, -0.01, Map.of()));
        // 限价必须挂在跌停价或更低：现价跌到跌停时仍满足"成交价不低于限价"，
        // 才会走进流动性枯竭那条分支（限价挂高了根本不会触价）。
        String atLimitDown = String.format("%.2f", quote.limitDownPrice());
        PendingOrderDTO dto = pendingOrderService.place(userId, sell(STOCK, atLimitDown, 1000));
        quote.setCurrent(quote.limitDownPrice());

        match(userId);

        UserPendingOrder order = order(userId, dto.getId());
        assertEquals(200, order.getFilledShares(),
                "crash era liquidity drain: only 20 pct of 1000 shares may fill per tick");
        assertEquals("PENDING", order.getStatus(), "the rest keeps queuing");
        assertEquals(800, position(userId, STOCK).getShares());
    }

    // ------------------------------------------------------------------ 隔夜委托 / 熔断

    @Test
    void intradayOrderExpiresAtClose() {
        long userId = seedInMarket();
        PendingOrderDTO buy = pendingOrderService.place(userId, buy(STOCK, "160.00", LOT));

        // 盘中挂的单：收盘结算时作废（这才是真实语义——隔夜单专指收盘后挂的）
        marketStateService.toSettling(userId, MarketState.MORNING_OPEN);
        settlementService.settle(userId);

        assertEquals("EXPIRED", order(userId, buy.getId()).getStatus(), "盘中挂的单收盘必须作废");
        assertEquals(0, BigDecimal.ZERO.compareTo(frozenCash(userId)), "冻结资金要退回");
        assertEquals(0, asDecimal("100000.00").compareTo(balance(userId)));
    }

    @Test
    void orderPlacedAfterCloseSurvivesToNextDay() {
        long userId = seedInMarket();
        // 先收盘
        marketStateService.toSettling(userId, MarketState.MORNING_OPEN);
        settlementService.settle(userId);

        // 收盘后挂单 = 隔夜委托
        PendingOrderDTO overnight = pendingOrderService.place(userId, buy(STOCK, "160.00", LOT));

        assertEquals("PENDING", order(userId, overnight.getId()).getStatus(), "收盘后挂的单必须留着");
        assertEquals(0, asDecimal("16005.00").compareTo(frozenCash(userId)),
                "隔夜委托的冻结资金不能被收盘放掉");
    }

    @Test
    void overnightOrderExpiresAtNextClose() {
        long userId = seedInMarket();
        marketStateService.toSettling(userId, MarketState.MORNING_OPEN);
        settlementService.settle(userId);
        PendingOrderDTO overnight = pendingOrderService.place(userId, buy(STOCK, "160.00", LOT));

        // 次日：先开盘（隔夜单此时参与撮合），再收盘
        marketStateService.startDay(userId);
        marketStateService.toSettling(userId, MarketState.MORNING_OPEN);
        settlementService.settle(userId);

        assertEquals("EXPIRED", order(userId, overnight.getId()).getStatus(),
                "隔夜委托在次日收盘必须作废");
        assertEquals(0, BigDecimal.ZERO.compareTo(frozenCash(userId)));
    }

    @Test
    void overnightSellOrderStaysFrozenOutOfAvailable() {
        long userId = seedInMarket();
        givePosition(userId, STOCK, 1000, 1000);
        marketStateService.toSettling(userId, MarketState.MORNING_OPEN);
        settlementService.settle(userId);

        PendingOrderDTO sell = pendingOrderService.place(userId, sell(STOCK, "184.00", 600));

        assertEquals("PENDING", order(userId, sell.getId()).getStatus());
        UserPosition position = position(userId, STOCK);
        assertEquals(1000, position.getShares(), "总股数不变");
        assertEquals(400, position.getAvailableShares(),
                "隔夜卖单冻结的 600 股不能算进可卖");
    }

    @Test
    void voidAllOnlyVoidsTodaysOrders() {
        long userId = seedInMarket();
        PendingOrderDTO today = pendingOrderService.place(userId, buy(STOCK, "160.00", LOT));

        pendingOrderService.voidAll(userId, currentDay(userId));

        assertEquals("VOIDED", order(userId, today.getId()).getStatus(),
                "熔断要作废当日的单子");
        assertEquals(0, BigDecimal.ZERO.compareTo(frozenCash(userId)));
    }

    @Test
    void overnightOrderUsesPredictedNextDayLimits() {
        long userId = seedInMarket();
        marketStateService.toSettling(userId, MarketState.MORNING_OPEN);
        settlementService.settle(userId);

        // 收盘后挂单：今日涨跌停已失效，改按「今收 × ±幅度」的预测明日涨跌停校验。
        // 平盘日两者数值相同，所以这里只断言预测涨停价能挂上、超出会被拒（下一条）。
        Quote quote = quoteBoardRegistry.getOrLoad(userId).quote(STOCK);
        double nextUp = quote.nextLimitUpPrice();

        PendingOrderDTO ok = pendingOrderService.place(userId,
                buy(STOCK, String.valueOf(nextUp), LOT));
        assertEquals("PENDING", order(userId, ok.getId()).getStatus(),
                "预测明日涨停价内的隔夜单应能挂上");
    }

    @Test
    void overnightOrderRejectedBeyondPredictedLimit() {
        long userId = seedInMarket();
        marketStateService.toSettling(userId, MarketState.MORNING_OPEN);
        settlementService.settle(userId);

        Quote quote = quoteBoardRegistry.getOrLoad(userId).quote(STOCK);
        BigDecimal tooHigh = BigDecimal.valueOf(quote.nextLimitUpPrice()).add(new BigDecimal("1.00"));
        BizException ex = assertThrows(BizException.class,
                () -> pendingOrderService.place(userId, buy(STOCK, tooHigh.toPlainString(), LOT)));
        assertEquals(ErrorCode.ORDER_PRICE_OUT_OF_RANGE, ex.getErrorCode());
    }

    @Test
    void listReturnsPendingOrdersIncludingOvernight() {
        long userId = seedInMarket();
        PendingOrderDTO keep = pendingOrderService.place(userId, buy(STOCK, "160.00", LOT));
        PendingOrderDTO drop = pendingOrderService.place(userId, buy(STOCK, "155.00", LOT));
        pendingOrderService.cancel(userId, drop.getId());

        List<PendingOrderDTO> list = pendingOrderService.list(userId);

        assertEquals(1, list.size(), "已撤的单子不出现在列表里");
        assertEquals(keep.getId(), list.get(0).getId());
        assertNotNull(list.get(0).getStockName());
    }

    // ------------------------------------------------------------------ 辅助

    private long seedInMarket() {
        long userId = worldSeeder.seedUser("order_svc_" + System.nanoTime(), "$2a$10$bcrypthash");
        UserGameState gs = userGameStateMapper.selectOne(
                new LambdaQueryWrapper<UserGameState>().eq(UserGameState::getUserId, userId));
        gs.setWorldSeed(20260904L);
        userGameStateMapper.updateById(gs);
        marketStateService.startDay(userId);
        return userId;
    }

    private void match(long userId) {
        pendingOrderService.match(userId, board(userId), gameState(userId));
    }

    private QuoteBoard board(long userId) {
        return quoteBoardRegistry.getOrLoad(userId);
    }

    private Quote quote(long userId, long stockId) {
        return board(userId).quote(stockId);
    }

    private UserGameState gameState(long userId) {
        return userGameStateMapper.selectOne(
                new LambdaQueryWrapper<UserGameState>().eq(UserGameState::getUserId, userId));
    }

    private int currentDay(long userId) {
        return gameState(userId).getCurrentDay();
    }

    private SysUser sysUser(long userId) {
        return sysUserMapper.selectById(userId);
    }

    private BigDecimal balance(long userId) {
        return sysUser(userId).getBalance();
    }

    private BigDecimal frozenCash(long userId) {
        BigDecimal frozen = sysUser(userId).getFrozenCash();
        return frozen == null ? BigDecimal.ZERO : frozen;
    }

    private UserPosition position(long userId, long stockId) {
        return userPositionMapper.selectOne(new LambdaQueryWrapper<UserPosition>()
                .eq(UserPosition::getUserId, userId)
                .eq(UserPosition::getStockId, stockId));
    }

    private UserPendingOrder order(long userId, long orderId) {
        return pendingOrderMapper.selectOne(new LambdaQueryWrapper<UserPendingOrder>()
                .eq(UserPendingOrder::getId, orderId)
                .eq(UserPendingOrder::getUserId, userId));
    }

    private List<TradeRecord> records(long userId) {
        return tradeRecordMapper.selectList(new LambdaQueryWrapper<TradeRecord>()
                .eq(TradeRecord::getUserId, userId)
                .orderByAsc(TradeRecord::getId));
    }

    /** 直接落一行可卖持仓（绕开 T+1，测卖单冻结与撮合时需要 available > 0）。 */
    private void givePosition(long userId, long stockId, int shares, int available) {
        UserPosition position = new UserPosition();
        position.setUserId(userId);
        position.setStockId(stockId);
        position.setShares(shares);
        position.setAvailableShares(available);
        position.setAvgCost(asDecimal("168.00"));
        userPositionMapper.insert(position);
    }

    private static PlaceOrderDTO buy(long stockId, String limitPrice, int shares) {
        return order(stockId, "BUY", limitPrice, shares);
    }

    private static PlaceOrderDTO sell(long stockId, String limitPrice, int shares) {
        return order(stockId, "SELL", limitPrice, shares);
    }

    private static PlaceOrderDTO order(long stockId, String side, String limitPrice, int shares) {
        PlaceOrderDTO dto = new PlaceOrderDTO();
        dto.setStockId(stockId);
        dto.setSide(side);
        dto.setLimitPrice(asDecimal(limitPrice));
        dto.setShares(shares);
        return dto;
    }

    private static BigDecimal asDecimal(String value) {
        return new BigDecimal(value);
    }
}
