package com.holdhundredyear.market;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.holdhundredyear.common.BizException;
import com.holdhundredyear.common.ErrorCode;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.content.MarketComments;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.model.dto.DailySummaryDTO;
import com.holdhundredyear.game.model.dto.EquityCurveDTO;
import com.holdhundredyear.game.model.dto.HistoryStatsDTO;
import com.holdhundredyear.game.model.dto.IndexPointDTO;
import com.holdhundredyear.game.model.dto.IntradayPointDTO;
import com.holdhundredyear.game.model.dto.KlinePointDTO;
import com.holdhundredyear.game.model.dto.LeaderboardDTO;
import com.holdhundredyear.game.model.dto.MarketStateDTO;
import com.holdhundredyear.game.model.dto.StockQuoteDTO;
import com.holdhundredyear.game.model.enums.EraCode;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.game.model.enums.MarketState;
import com.holdhundredyear.market.entity.StockDailyBar;
import com.holdhundredyear.market.entity.UserDailySnapshot;
import com.holdhundredyear.market.entity.UserEra;
import com.holdhundredyear.market.entity.UserGameState;
import com.holdhundredyear.market.entity.UserMessage;
import com.holdhundredyear.market.mapper.StockDailyBarMapper;
import com.holdhundredyear.market.mapper.UserDailySnapshotMapper;
import com.holdhundredyear.market.mapper.UserEraMapper;
import com.holdhundredyear.market.mapper.UserGameStateMapper;
import com.holdhundredyear.market.mapper.UserMessageMapper;
import com.holdhundredyear.market.quote.Quote;
import com.holdhundredyear.market.quote.QuoteBoard;
import com.holdhundredyear.world.WorldRandom;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 市场查询聚合服务（Task 10.3，spec §11 市场侧只读接口）：state 聚合、daily-summary
 * 组装、leaderboard 与 equity-curve 查询。只读无锁——与 GameEndService.result 同一读取
 * 模式：数据源为 user_daily_snapshot（快照为唯一事实），排行榜 NPC 行解析自
 * npc_assets_json、玩家行以净资产追加（rankings/curve 为 private，这里等价重实现）。
 * skip/start 的编排留在 REST 层（MarketController），本服务仅提供查询与
 * requireGameState 读取入口。
 */
@Service
public class MarketQueryService {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 事件新闻来源（NPC/FUN/SYSTEM 均非新闻）。 */
    private static final Set<String> NEWS_SOURCES = Set.of("AUTHORITY", "MEDIA", "RUMOR", "INSIDER");
    private final UserGameStateMapper userGameStateMapper;
    private final UserEraMapper userEraMapper;
    private final UserDailySnapshotMapper userDailySnapshotMapper;
    private final UserMessageMapper userMessageMapper;
    private final StockDailyBarMapper stockDailyBarMapper;
    private final QuoteBoardRegistry quoteBoardRegistry;
    private final KlineAssembler klineAssembler;

    public MarketQueryService(UserGameStateMapper userGameStateMapper,
                              UserEraMapper userEraMapper,
                              UserDailySnapshotMapper userDailySnapshotMapper,
                              UserMessageMapper userMessageMapper,
                              StockDailyBarMapper stockDailyBarMapper,
                              QuoteBoardRegistry quoteBoardRegistry,
                              KlineAssembler klineAssembler) {
        this.userGameStateMapper = userGameStateMapper;
        this.userEraMapper = userEraMapper;
        this.userDailySnapshotMapper = userDailySnapshotMapper;
        this.userMessageMapper = userMessageMapper;
        this.stockDailyBarMapper = stockDailyBarMapper;
        this.quoteBoardRegistry = quoteBoardRegistry;
        this.klineAssembler = klineAssembler;
    }

    /**
     * 市场状态聚合：状态机值、年/年内日换算、当日纪元、段位、盘中打点与倒计时
     * （盘中 = 全天跳数 - tickIndex，其余状态 0）、世界种子、本局模式档案。无 game_state 抛 NOT_FOUND。
     */
    public MarketStateDTO state(long userId) {
        UserGameState gameState = requireGameState(userId);
        int currentDay = gameState.getCurrentDay();

        MarketStateDTO dto = new MarketStateDTO();
        dto.setMarketState(gameState.getMarketState());
        dto.setCurrentDay(currentDay);
        GameMode mode = GameMode.of(gameState.getGameMode());
        dto.setYear((currentDay - 1) / mode.getDaysPerYear() + 1);
        dto.setDayInYear((currentDay - 1) % mode.getDaysPerYear() + 1);
        dto.setMode(mode.name());
        dto.setTickMs(mode.getTickMs());
        dto.setDaySeconds(mode.daySeconds());
        dto.setTotalDays(mode.totalDays());
        dto.setLimitPct(mode.getLimitPct());
        UserEra era = eraForDay(userId, currentDay);
        if (era != null) {
            dto.setEraCode(era.getEraCode());
            dto.setEraName(EraCode.of(era.getEraCode()).getName());
        }
        dto.setTier(gameState.getTier());
        int liveTick = liveTickIndex(userId, gameState);
        dto.setTickIndex(liveTick);
        MarketState marketState = MarketState.valueOf(gameState.getMarketState());
        boolean trading = marketState == MarketState.MORNING_OPEN || marketState == MarketState.AFTERNOON_OPEN;
        // 倒计时按"当前这一段还剩几跳"算：早盘只有 45 跳，用全天 90 跳做基准会让早盘
        // 显示成午盘的两倍长（tick_index 是全天绝对跳号 0..90）。
        dto.setCountdownTicks(remainingTicksInSession(marketState, liveTick));
        dto.setWorldSeed(String.valueOf(gameState.getWorldSeed()));
        // 指数块当日涨跌幅（大盘页 StatusBar）：昨收取前日快照，无前日快照按基期 1000
        double prevIndex = GameConstants.INITIAL_INDEX;
        UserDailySnapshot prevSnapshot = snapshotAt(userId, currentDay - 1);
        if (prevSnapshot != null) {
            prevIndex = prevSnapshot.getIndexValue();
        }
        dto.setIndexValue(gameState.getIndexValue());
        dto.setPrevIndex(prevIndex);
        dto.setIndexDayPct(prevIndex > 0 ? (gameState.getIndexValue() / prevIndex - 1) * 100 : 0.0);
        // 暂停标记只在行情板已缓存时可读；没缓存说明这个世界当前没有在推，按未暂停下发
        QuoteBoard board = quoteBoardRegistry.peek(userId);
        dto.setPaused(board != null && board.isPaused());
        return dto;
    }

    /**
     * 单日收官总结：gameDay 为空取最近结算日（user_daily_snapshot 的 max(game_day)），
     * 指定日无快照或全无快照抛 NOT_FOUND。新闻/通知为当日消息标题（按落库序），
     * 评语按当日超额收益（dayReturnPct - indexDayPct）四档随机抽取，盐 "comment"+day
     * 保证同 seed 同日确定性。
     */
    public DailySummaryDTO dailySummary(long userId, Integer gameDay) {
        UserDailySnapshot snapshot = gameDay == null
                ? latestSnapshot(userId)
                : snapshotAt(userId, gameDay);
        if (snapshot == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        int day = snapshot.getGameDay();
        UserGameState gameState = requireGameState(userId);

        double dayReturnPct = snapshot.getDayReturnPct() != null ? snapshot.getDayReturnPct() : 0.0;
        double indexDayPct = snapshot.getIndexDayPct() != null ? snapshot.getIndexDayPct() : 0.0;

        DailySummaryDTO dto = new DailySummaryDTO();
        dto.setGameDay(day);
        dto.setDayReturnPct(dayReturnPct);
        dto.setIndexDayPct(indexDayPct);
        dto.setCash(snapshot.getCash().doubleValue());
        dto.setMarketValue(snapshot.getMarketValue().doubleValue());
        double marginDebt = snapshot.getDebt().doubleValue();
        double sharkDebt = snapshot.getSharkDebt() == null ? 0.0 : snapshot.getSharkDebt().doubleValue();
        dto.setDebt(marginDebt + sharkDebt);
        dto.setSharkDebt(sharkDebt);
        dto.setNetAsset(snapshot.getNetAsset().doubleValue());
        // 担保比例只按融资债算：券商不为高利贷平仓（spec §6.6）
        dto.setGuardRatio(marginDebt > 0 ? (dto.getCash() + dto.getMarketValue()) / marginDebt : 0.0);

        List<UserMessage> messages = messagesOfDay(userId, day);
        dto.setNews(messages.stream()
                .filter(message -> NEWS_SOURCES.contains(message.getSource())
                        && "EVENT".equals(message.getType()))
                .map(UserMessage::getTitle)
                .toList());
        // 提醒栏收 NOTIFY 与 ALERT 两种（ALERT 是"弹窗暂停"那一档，但晚报里同样要列出来，
        // 否则追保/强平/停牌潮这些最要紧的话反而从收盘总结里消失了）
        dto.setNotices(messages.stream()
                .filter(message -> "SYSTEM".equals(message.getSource())
                        && ("NOTIFY".equals(message.getType()) || "ALERT".equals(message.getType())))
                .map(UserMessage::getTitle)
                .toList());
        dto.setComment(comment(gameState.getWorldSeed(), day, dayReturnPct - indexDayPct));

        UserEra era = eraForDay(userId, day);
        dto.setEraName(era != null ? EraCode.of(era.getEraCode()).getName() : null);
        return dto;
    }

    /**
     * 营业部日排行榜：当日快照 npc_assets_json 的 8 个 NPC 行 + 玩家行（当日净资产，
     * gs 处于 BANKRUPT 时 status=BANKRUPT 否则 ACTIVE），按资产降序。默认最近结算日，
     * 无快照抛 NOT_FOUND。
     */
    public LeaderboardDTO leaderboard(long userId, Integer gameDay) {
        UserDailySnapshot snapshot = gameDay == null
                ? latestSnapshot(userId)
                : snapshotAt(userId, gameDay);
        if (snapshot == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        UserGameState gameState = requireGameState(userId);

        List<LeaderboardDTO.Row> rows = new ArrayList<>();
        String npcJson = snapshot.getNpcAssetsJson();
        if (npcJson != null && !npcJson.isBlank()) {
            JsonNode npcs = MAPPER.readTree(npcJson);
            for (int i = 0; i < npcs.size(); i++) {
                JsonNode npc = npcs.get(i);
                LeaderboardDTO.Row row = new LeaderboardDTO.Row();
                row.setName(npc.get("name").asString());
                row.setAsset(npc.get("asset").asDouble());
                row.setStatus(npc.get("status").asString());
                row.setIsPlayer(false);
                rows.add(row);
            }
        }
        LeaderboardDTO.Row player = new LeaderboardDTO.Row();
        player.setName("您");
        player.setAsset(snapshot.getNetAsset().doubleValue());
        player.setStatus(MarketState.BANKRUPT.name().equals(gameState.getMarketState())
                ? "BANKRUPT" : "ACTIVE");
        player.setIsPlayer(true);
        rows.add(player);
        rows.sort(Comparator.comparing(LeaderboardDTO.Row::getAsset).reversed());

        LeaderboardDTO dto = new LeaderboardDTO();
        dto.setGameDay(snapshot.getGameDay());
        dto.setRows(rows);
        return dto;
    }

    /**
     * 跨存档历史战绩（spec 附录 A.6，GET /api/leaderboard/history）：只给四个数。
     *
     * <p>口径：把全部存档的 user_daily_snapshot 按存档分组，每份存档取<b>最后一次结算</b>的快照算
     * 超额收益（净资产收益率 − 指数涨幅，与终局 {@code excessReturnPct} 同一口径），回撤按该存档
     * 净资产序列的"自峰值回撤"取最深。历史最佳 = 各存档超额的最大值、平均超额 = 算术平均、
     * 胜率 = 超额 &gt; 0 的存档占比、最大回撤 = 各存档回撤里最深的一个。
     *
     * <p>只统计<b>至少结算过一天</b>（末次快照 game_day ≥ 1）的存档：新建还没开盘的存档只有播种时
     * 写的第 0 天快照，超额恒为 0，把它算进胜率会把"跑赢指数的比例"稀释成假数字。
     * 一份这样的存档都没有时四个数全为 0。
     */
    public HistoryStatsDTO history() {
        List<UserDailySnapshot> snapshots = userDailySnapshotMapper.selectList(
                new LambdaQueryWrapper<UserDailySnapshot>()
                        .orderByAsc(UserDailySnapshot::getUserId)
                        .orderByAsc(UserDailySnapshot::getGameDay));
        Map<Long, List<UserDailySnapshot>> bySave = new LinkedHashMap<>();
        for (UserDailySnapshot snapshot : snapshots) {
            bySave.computeIfAbsent(snapshot.getUserId(), key -> new ArrayList<>()).add(snapshot);
        }

        double best = 0.0;
        double sum = 0.0;
        double worstDrawdown = 0.0;
        int counted = 0;
        int wins = 0;
        for (List<UserDailySnapshot> series : bySave.values()) {
            UserDailySnapshot last = series.get(series.size() - 1);
            if (last.getGameDay() == null || last.getGameDay() < 1) {
                continue;
            }
            double totalReturnPct = (last.getNetAsset().doubleValue()
                    / GameConstants.INITIAL_BALANCE - 1) * 100;
            double indexGainPct = (last.getIndexValue() / GameConstants.INITIAL_INDEX - 1) * 100;
            double excessPct = totalReturnPct - indexGainPct;
            best = counted == 0 ? excessPct : Math.max(best, excessPct);
            sum += excessPct;
            if (excessPct > 0) {
                wins++;
            }
            worstDrawdown = Math.max(worstDrawdown, maxDrawdownPct(series));
            counted++;
        }

        HistoryStatsDTO dto = new HistoryStatsDTO();
        dto.setBestExcessPct(counted == 0 ? 0.0 : best);
        dto.setAvgExcessPct(counted == 0 ? 0.0 : sum / counted);
        dto.setWinRatePct(counted == 0 ? 0.0 : wins * 100.0 / counted);
        dto.setMaxDrawdownPct(worstDrawdown);
        return dto;
    }

    /** 一份存档的净资产最大回撤（%，正数）：按 game_day 升序扫峰值，量"峰值 → 之后最低点"。 */
    private static double maxDrawdownPct(List<UserDailySnapshot> series) {
        double peak = 0.0;
        double drawdown = 0.0;
        for (UserDailySnapshot snapshot : series) {
            double netAsset = snapshot.getNetAsset().doubleValue();
            if (netAsset > peak) {
                peak = netAsset;
            }
            if (peak > 0) {
                drawdown = Math.max(drawdown, (peak - netAsset) / peak * 100);
            }
        }
        return drawdown;
    }

    /** 资产 vs 指数曲线：game_day 0..最新结算日快照升序映射；全无快照抛 NOT_FOUND。 */
    public EquityCurveDTO equityCurve(long userId) {
        List<UserDailySnapshot> snapshots = userDailySnapshotMapper.selectList(
                new LambdaQueryWrapper<UserDailySnapshot>()
                        .eq(UserDailySnapshot::getUserId, userId)
                        .orderByAsc(UserDailySnapshot::getGameDay));
        if (snapshots.isEmpty()) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        EquityCurveDTO dto = new EquityCurveDTO();
        dto.setPoints(snapshots.stream().map(snapshot -> {
            EquityCurveDTO.Point point = new EquityCurveDTO.Point();
            point.setGameDay(snapshot.getGameDay());
            point.setNetAsset(snapshot.getNetAsset().doubleValue());
            point.setIndexValue(snapshot.getIndexValue());
            return point;
        }).toList());
        return dto;
    }

    /** 读取 game_state 供 REST 层终局校验等使用，缺失抛 NOT_FOUND。 */
    public UserGameState requireGameState(long userId) {
        UserGameState gameState = userGameStateMapper.selectOne(
                new LambdaQueryWrapper<UserGameState>().eq(UserGameState::getUserId, userId));
        if (gameState == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return gameState;
    }

    /**
     * 24 只股票静态档案 + 本账户最新行情（spec §11 GET /api/stocks）：StockDefs 档案序，
     * 价格/涨跌幅/停牌/ST/封板读自行情板（世界锁内快照读取，changePct 为比率）。
     * 收盘/结算/终局态涨跌幅取持久化的当日收盘涨跌幅（Quote.lastClosePct）——
     * 结算 prev_close 双写后实时 dayChangePct() 恒为 0；盘中仍用实时涨跌幅。
     */
    public List<StockQuoteDTO> stocksWithQuotes(long userId) {
        UserGameState gameState = requireGameState(userId);
        boolean closed = isClosedLike(gameState.getMarketState());
        // 收盘/终局态：当日 bar 覆盖开高低与昨收——结算已把 state 的 prev_close/OHL
        // 双写重置为收盘价（为次日准备），bar 才是当日真实行情
        Map<Long, StockDailyBar> closedBars = closed
                ? barsOfDay(userId, gameState.getCurrentDay()) : Map.of();
        QuoteBoard board = quoteBoardRegistry.getOrLoad(userId);
        board.getLock().lock();
        try {
            List<StockQuoteDTO> rows = new ArrayList<>(board.getQuotes().size());
            for (Quote quote : board.getQuotes().values()) {
                StockDefs.StockDef def = StockDefs.byId(quote.getStockId());
                StockDailyBar bar = closedBars.get(quote.getStockId());
                StockQuoteDTO row = new StockQuoteDTO();
                row.setStockId(quote.getStockId());
                row.setCode(def.code());
                row.setName(def.name());
                row.setSector(def.sector());
                row.setBasePrice(def.basePrice());
                row.setPrevClose(bar != null ? prevCloseOf(bar) : quote.getPrevClose());
                row.setOpen(bar != null ? bar.getOpen().doubleValue() : quote.getOpen());
                row.setCurrent(quote.getCurrent());
                row.setHigh(bar != null ? bar.getHigh().doubleValue() : quote.getHigh());
                row.setLow(bar != null ? bar.getLow().doubleValue() : quote.getLow());
                row.setChangePct(closed && quote.getLastClosePct() != null
                        ? quote.getLastClosePct() : quote.dayChangePct());
                // 涨跌停价按"展示用的昨收"算：收盘态昨收取当日日K bar，与 prevClose 字段同源
        double limitPct = quote.effectiveLimitPct();
        double shownPrevClose = row.getPrevClose();
        // 无涨跌停（ETF）下发 0：前端据此隐藏涨跌停价、也不再按涨停/跌停拦单
        row.setLimitUp(quote.isLimitless() ? 0.0 : Quote.limitPrice(shownPrevClose, limitPct, true));
        row.setLimitDown(quote.isLimitless() ? 0.0 : Quote.limitPrice(shownPrevClose, limitPct, false));
        // 隔夜委托（收盘后挂单）按预测明日涨跌停校验，界面上也要给同一套数
        row.setNextLimitUp(quote.isLimitless() ? 0.0 : quote.nextLimitUpPrice());
        row.setNextLimitDown(quote.isLimitless() ? 0.0 : quote.nextLimitDownPrice());
        row.setLimitUpStreak(quote.getLimitUpStreak());
                row.setHalted(quote.isHalted());
                row.setSt(quote.isSt());
                row.setSealed(quote.getSealed().name());
                row.setEtf(StockDefs.isEtf(quote.getStockId()));
                rows.add(row);
            }
            return rows;
        } finally {
            board.getLock().unlock();
        }
    }

    /** 当日该用户全部日K bar，键为 stockId（收盘态行情展示用）；无 bar 的股票不下发覆盖。 */
    private Map<Long, StockDailyBar> barsOfDay(long userId, int gameDay) {
        List<StockDailyBar> bars = stockDailyBarMapper.selectList(
                new LambdaQueryWrapper<StockDailyBar>()
                        .eq(StockDailyBar::getUserId, userId)
                        .eq(StockDailyBar::getGameDay, gameDay));
        Map<Long, StockDailyBar> byStock = new LinkedHashMap<>();
        for (StockDailyBar bar : bars) {
            byStock.put(bar.getStockId(), bar);
        }
        return byStock;
    }

    /** 当日昨收：由 bar 涨跌幅反推 close/(1+pct)——结算后 prev_close 列已是收盘价；缺涨跌幅退化收盘价。 */
    private static double prevCloseOf(StockDailyBar bar) {
        double close = bar.getClose().doubleValue();
        Double pct = bar.getChangePct();
        return pct != null && pct > -1 ? close / (1 + pct) : close;
    }

    /** 已收盘/结算/终局态：行情展示走当日收盘涨跌幅通道（day_change_pct）。 */
    private static boolean isClosedLike(String marketState) {
        return MarketState.CLOSED.name().equals(marketState)
                || MarketState.SETTLING.name().equals(marketState)
                || MarketState.FINISHED.name().equals(marketState)
                || MarketState.BANKRUPT.name().equals(marketState);
    }


    /**
     * 个股日K序列（GET /api/stocks/{id}/kline，前复权口径见 {@link KlineAssembler}）。
     * 未知 stockId 抛 NOT_FOUND；取数与复权都在 {@link KlineAssembler} 里。
     */
    public List<KlinePointDTO> stockKline(long userId, long stockId, int limit) {
        UserGameState gs = requireGameState(userId);
        try {
            StockDefs.byId(stockId);
        } catch (IllegalArgumentException unknown) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return klineAssembler.kline(userId, stockId, limit, GameMode.of(gs.getGameMode()));
    }

    /**
     * 单股当日分时点序列（spec §11 GET /api/stocks/{id}/quotes）：固定 90 槽时间轴
     * （上午 09:30-11:30、下午 13:00-15:00 各 45 槽），已走的槽位带价、未到的槽位
     * price=null——前端以此画同花顺式固定时间轴分时图。缓冲来自行情板（cap 90，
     * 重启后从快照价重新积累）；未知 stockId 抛 NOT_FOUND。
     */
    public List<IntradayPointDTO> stockIntraday(long userId, long stockId) {
        requireGameState(userId);
        QuoteBoard board = quoteBoardRegistry.getOrLoad(userId);
        board.getLock().lock();
        try {
            Quote quote = board.getQuotes().get(stockId);
            if (quote == null) {
                throw new BizException(ErrorCode.NOT_FOUND);
            }
            int firstTick = board.getTickIndex() - quote.getIntraday().size();
            Double[] prices = quote.getIntraday().toArray(new Double[0]);
            List<IntradayPointDTO> points = new ArrayList<>(GameConstants.TOTAL_TICKS);
            List<String> labels = axisLabels();
            for (int tick = 0; tick < GameConstants.TOTAL_TICKS; tick++) {
                Double price = tick >= firstTick && tick < board.getTickIndex()
                        ? prices[tick - firstTick] : null;
                points.add(new IntradayPointDTO(labels.get(tick), price));
            }
            return points;
        } finally {
            board.getLock().unlock();
        }
    }

    /**
     * 百年指数当日分时（spec §11 GET /api/market/index）：固定 90 槽时间轴，规则同单股分时。
     */
    public List<IndexPointDTO> indexIntraday(long userId) {
        requireGameState(userId);
        QuoteBoard board = quoteBoardRegistry.getOrLoad(userId);
        board.getLock().lock();
        try {
            int firstTick = board.getTickIndex() - board.getIndexIntraday().size();
            Double[] values = board.getIndexIntraday().toArray(new Double[0]);
            List<IndexPointDTO> points = new ArrayList<>(GameConstants.TOTAL_TICKS);
            List<String> labels = axisLabels();
            for (int tick = 0; tick < GameConstants.TOTAL_TICKS; tick++) {
                Double value = tick >= firstTick && tick < board.getTickIndex()
                        ? values[tick - firstTick] : null;
                points.add(new IndexPointDTO(labels.get(tick), value));
            }
            return points;
        } finally {
            board.getLock().unlock();
        }
    }

    /** 固定 90 槽时间轴标签（每次调用重新生成，避免共享可变状态）。 */
    private static List<String> axisLabels() {
        List<String> labels = new ArrayList<>(GameConstants.TOTAL_TICKS);
        for (int tick = 0; tick < GameConstants.TOTAL_TICKS; tick++) {
            labels.add(tickLabel(tick));
        }
        return labels;
    }

    /** 跳数→盘中时刻标签：上午 09:30-11:30、下午 13:00-15:00 各 45 槽，
     *  首/末槽精确对齐 09:30/11:30/13:00/15:00（分母取 TICKS_PER_SESSION-1）。 */
    private static String tickLabel(int tick) {
        boolean morning = tick < GameConstants.TICKS_PER_SESSION;
        int sessionTick = morning ? tick : tick - GameConstants.TICKS_PER_SESSION;
        int offset = Math.round(sessionTick * 120f / (GameConstants.TICKS_PER_SESSION - 1));
        int base = morning ? 9 * 60 + 30 : 13 * 60;
        int minutes = base + offset;
        return "%02d:%02d".formatted(minutes / 60, minutes % 60);
    }

    /** 玩梗评语：按超额收益分档，WorldRandom.of(seed, "comment"+day) 确定性抽取一条。 */
    private String comment(long worldSeed, int day, double excessReturnPct) {
        List<String> pool;
        if (excessReturnPct >= 3.0) {
            pool = MarketComments.BIG_WIN;
        } else if (excessReturnPct >= 0.0) {
            pool = MarketComments.WIN;
        } else if (excessReturnPct > -3.0) {
            pool = MarketComments.LOSS;
        } else {
            pool = MarketComments.BIG_LOSS;
        }
        Random rng = WorldRandom.of(worldSeed, "comment" + day);
        return pool.get(rng.nextInt(pool.size()));
    }

    /** 最近结算日快照（max game_day），无则 null。 */
    private UserDailySnapshot latestSnapshot(long userId) {
        List<UserDailySnapshot> snapshots = userDailySnapshotMapper.selectList(
                new LambdaQueryWrapper<UserDailySnapshot>()
                        .eq(UserDailySnapshot::getUserId, userId)
                        .orderByDesc(UserDailySnapshot::getGameDay));
        return snapshots.isEmpty() ? null : snapshots.get(0);
    }

    /** 指定交易日快照，无则 null。 */
    private UserDailySnapshot snapshotAt(long userId, int gameDay) {
        return userDailySnapshotMapper.selectOne(new LambdaQueryWrapper<UserDailySnapshot>()
                .eq(UserDailySnapshot::getUserId, userId)
                .eq(UserDailySnapshot::getGameDay, gameDay));
    }

    /** 当日该用户消息，按落库序（id 升序）。 */
    private List<UserMessage> messagesOfDay(long userId, int day) {
        return userMessageMapper.selectList(new LambdaQueryWrapper<UserMessage>()
                .eq(UserMessage::getUserId, userId)
                .eq(UserMessage::getGameDay, day)
                .orderByAsc(UserMessage::getId));
    }

    /**
     * 当前跳号以内存行情板为准（P9 内存权威）：user_game_state.tick_index 每 5 跳才落一次库，
     * 用它做倒计时会让前端"停一下、然后突然跳好几秒"。板子未缓存（离线/刚重启）时退回库值。
     */
    private int liveTickIndex(long userId, UserGameState gs) {
        QuoteBoard board = quoteBoardRegistry.peek(userId);
        return board != null ? board.getTickIndex() : gs.getTickIndex();
    }

    /**
     * 本会话剩余跳数：早盘 = 45 - tickIndex，午盘 = 90 - tickIndex（tickIndex 是全天
     * 绝对跳号）；非交易态返回 0，越界一律夹到 0，绝不返回负数。
     */
    static int remainingTicksInSession(MarketState state, int tickIndex) {
        if (state == MarketState.MORNING_OPEN) {
            return Math.max(0, GameConstants.TICKS_PER_SESSION - tickIndex);
        }
        if (state == MarketState.AFTERNOON_OPEN) {
            return Math.max(0, GameConstants.TOTAL_TICKS - tickIndex);
        }
        return 0; // 未开盘/午休/结算/收盘/终局：没有"本会话剩余跳数"可言
    }

    /** 查询 day 所属纪元（user_era 行 start_day <= day <= end_day），无则 null。 */
    private UserEra eraForDay(long userId, int day) {
        List<UserEra> eras = userEraMapper.selectList(new LambdaQueryWrapper<UserEra>()
                .eq(UserEra::getUserId, userId)
                .orderByAsc(UserEra::getEraIndex));
        for (UserEra era : eras) {
            if (era.getStartDay() <= day && day <= era.getEndDay()) {
                return era;
            }
        }
        return null;
    }
}
