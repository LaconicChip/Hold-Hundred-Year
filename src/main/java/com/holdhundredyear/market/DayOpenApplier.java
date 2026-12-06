package com.holdhundredyear.market;

import com.holdhundredyear.event.HaltService;
import com.holdhundredyear.event.NotifyPublisher;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.constants.StockDefs.StockDef;
import com.holdhundredyear.game.model.enums.ScriptType;
import com.holdhundredyear.game.model.enums.SealState;
import com.holdhundredyear.market.engine.IndexCalculator;
import com.holdhundredyear.market.engine.PriceShock;
import com.holdhundredyear.market.engine.SealMachine;
import com.holdhundredyear.market.entity.UserScriptDay;
import com.holdhundredyear.market.entity.UserStockState;
import com.holdhundredyear.market.mapper.UserStockStateMapper;
import com.holdhundredyear.market.quote.Quote;
import com.holdhundredyear.market.quote.QuoteBoard;
import com.holdhundredyear.world.WorldRandom;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 开盘落地：把一个交易日开盘前该发生的价格变动全部作用到行情板与 {@code user_stock_state}。
 *
 * <p>顺序由 {@code MarketStateService.openDay} 决定，本类只负责执行：
 * 隔夜跳空 → 停牌复牌补跌 → 剧本日强制行为（含熔断补强、停牌潮、钉板）→ 统一重算开盘指数。
 *
 * <p>所有掷点都走 {@link WorldRandom} 的固定盐（"gap"/"resume"/"script"/"rescue"/"circuit"/
 * "halt"+day），所以同种子同结果；方法本身不持状态，可安全在用户世界锁内调用。
 */
@Component
class DayOpenApplier {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 黑7月崩盘（spec §4.4）：钉跌停的科技板块（现实里科技崩得最深）。 */
    private static final Set<String> CRASH_DOWN_SECTORS = Set.of("半导体", "算力", "通信");

    /** 黑7月崩盘：不参与"扩大跌停面"的防御板块——它们只靠纪元的相对系数少跌，绝不逆势涨停。 */
    private static final Set<String> CRASH_DEFENSIVE_SECTORS = Set.of("银行", "煤炭", "白酒");

    /**
     * 黑7月"基本全崩"的扩面比例：科技之外的股票按 {@code sealRatio × 本系数} 洗牌钉跌停。
     * 0.7 让跌停面覆盖约六成个股——读起来是"除了防御板块全崩"，而不是只有科技在跌；
     * 再高就会连续 2~3 天把全市场钉死，跌得比 2015 年真实走势还惨。
     */
    private static final double CRASH_BROAD_FACTOR = 0.7;

    /** 科技板块（算力/半导体/通信）：十月再崩与政策底兑现的"科技优先"口径。 */
    private static final Set<String> TECH_SECTORS = Set.of("算力", "半导体", "通信");

    /** 漂亮50 的蓝筹口径（MSCI 纳入的受益方向）。 */
    private static final Set<String> BLUE_CHIP_SECTORS = Set.of("白酒", "家电", "医药", "保险", "银行");

    /** 2021 核心资产（茅指数）口径：核心资产崩盘砸的就是这三块。 */
    private static final Set<String> CORE_ASSET_SECTORS = Set.of("白酒", "家电", "医药");

    /** 高 β（≥1.2）小票池：小票闪崩砸的就是它们（与妖股三幕同一口径，按 StockDefs 派生）。 */
    private static final Set<Long> HIGH_BETA_IDS = StockDefs.ALL.stream()
            .filter(s -> s.beta() >= 1.2)
            .map(StockDef::id)
            .collect(Collectors.toUnmodifiableSet());

    /** "百元股"口径：昨收 ≥ 50 元的股票（本局价格带 4.5~168 元，50 元以上是高价那一档）。 */
    private static final double HUNDRED_YUAN_FLOOR = 50.0;

    private static final Map<Long, String> SECTOR_BY_STOCK_ID = StockDefs.ALL.stream()
            .collect(Collectors.toUnmodifiableMap(StockDef::id, StockDef::sector));

    private final UserStockStateMapper userStockStateMapper;
    private final HaltService haltService;
    private final NotifyPublisher notifyPublisher;
    private final SealMachine sealMachine = new SealMachine();
    private final IndexCalculator indexCalculator = new IndexCalculator();

    DayOpenApplier(UserStockStateMapper userStockStateMapper,
                   HaltService haltService,
                   NotifyPublisher notifyPublisher) {
        this.userStockStateMapper = userStockStateMapper;
        this.haltService = haltService;
        this.notifyPublisher = notifyPublisher;
    }

    /** 隔夜跳空落地：每股按 user_stock_state.gap_pct 经 SealMachine.applyOpenGap 写入行情板，
     *  并把 open/high/low/current 回写 stock_state、gap_pct 清零；停牌股价格冻结、gap 保留。 */
    void applyOvernightGaps(long userId, QuoteBoard board, int newDay, long worldSeed) {
        Random rng = WorldRandom.of(worldSeed, "gap" + newDay);
        List<UserStockState> states = userStockStateMapper.selectList(
                new LambdaQueryWrapper<UserStockState>()
                        .eq(UserStockState::getUserId, userId)
                        .orderByAsc(UserStockState::getStockId));
        for (UserStockState state : states) {
            if (Boolean.TRUE.equals(state.getHalted())) {
                continue;
            }
            Quote quote = board.quote(state.getStockId());
            double gapPct = state.getGapPct() != null ? state.getGapPct() : 0.0;
            sealMachine.applyOpenGap(quote, gapPct, rng);
            state.setOpenPrice(BigDecimal.valueOf(quote.getOpen()));
            state.setHighPrice(BigDecimal.valueOf(quote.getHigh()));
            state.setLowPrice(BigDecimal.valueOf(quote.getLow()));
            state.setCurrentPrice(BigDecimal.valueOf(quote.getCurrent()));
            state.setGapPct(0.0);
            userStockStateMapper.updateById(state);
        }
    }

    /** 停牌复牌补跌（spec §4.4）：halt_until_day 到期的停牌股当日复牌，rng salt "resume"+day，
     *  每股（stockId 升序）先掷路径 double——<0.15 妖股出关（+10% 一字涨停），否则补跌
     *  −(5%+5%·u)——再经 SealMachine.applyOpenGap 落地（妖股路径额外消费封板时长 int）。
     *  halted=false、halt_until_day=null、limit_up_streak=0、陈旧 gap_pct 一并清零
     *  （UpdateWrapper 显式 set null，updateById 会忽略 null 字段）。
     *  未到期或无限期停牌股保持冻结：无跳空、无复牌、价格不动。 */
    void resumeHaltedStocks(long userId, QuoteBoard board, int newDay, long worldSeed) {
        Random rng = WorldRandom.of(worldSeed, "resume" + newDay);
        List<UserStockState> states = userStockStateMapper.selectList(
                new LambdaQueryWrapper<UserStockState>()
                        .eq(UserStockState::getUserId, userId)
                        .orderByAsc(UserStockState::getStockId));
        for (UserStockState state : states) {
            if (!Boolean.TRUE.equals(state.getHalted())
                    || state.getHaltUntilDay() == null || state.getHaltUntilDay() > newDay) {
                continue;
            }
            Quote quote = board.quote(state.getStockId());
            quote.setHalted(false);
            quote.setLimitUpStreak(0);
            double roll = rng.nextDouble();
            double resumeGap = roll < 0.15 ? 0.10 : -(0.05 + 0.05 * rng.nextDouble());
            sealMachine.applyOpenGap(quote, resumeGap, rng);
            userStockStateMapper.update(null, new UpdateWrapper<UserStockState>()
                    .eq("user_id", userId)
                    .eq("stock_id", state.getStockId())
                    .set("halted", false)
                    .set("halt_until_day", null)
                    .set("open_price", BigDecimal.valueOf(quote.getOpen()))
                    .set("high_price", BigDecimal.valueOf(quote.getHigh()))
                    .set("low_price", BigDecimal.valueOf(quote.getLow()))
                    .set("current_price", BigDecimal.valueOf(quote.getCurrent()))
                    .set("limit_up_streak", 0)
                    .set("gap_pct", 0.0));
        }
    }

    /** 剧本日强制行为（spec §4.4）：千股涨停/跌停按 sealRatio 洗牌选股钉板（rng salt
     *  "script"+day，停牌股排除）；救市日全市场 +2%~4% ONCE 冲击入队（salt "rescue"+day）；
     *  制裁闪崩把 params.targetStockId 钉死跌停；黑7月"基本全崩"——科技全部钉跌停，
     *  其余非防御股按 sealRatio×0.7 扩面钉跌停，银行/煤炭/白酒不钉板（也不逆势涨停）；
     *  十月收官崩全体温和低开（salt "autumn"+day）并追一条市场级负冲击；
     *  妖股连板把 params.stockIds 钉涨停；停牌潮（前置阶段，早于钉板）
     *  冻结那几只票并通知；一字断魂刀把 params.targetStockId 钉死跌停并通知；
     *  熔断/IPO 开盘无行为。强制钉板覆盖跳空落地的价格，
     *  current_price 回写 stock_state 保持库内一致。 */
    void applyScriptDayBehaviors(long userId, QuoteBoard board, List<UserScriptDay> scriptDays,
                                 int newDay, long worldSeed) {
        if (scriptDays.isEmpty()) {
            return;
        }
        // 2026-12 新增剧本日共用一条按天重播种的随机流（盐 "erascript"+day）：
        // 剧本日行按 ScriptType 声明顺序处理，消费顺序固定，同种子同日必得同结果。
        Random eraRng = WorldRandom.of(worldSeed, "erascript" + newDay);
        // 前置：停牌类剧本（停牌潮、千股停牌）必须先于任何钉板落地。它和"千股跌停"排在同一天，
        // 若按声明顺序让跌停先钉板，这批票会被一起钉成跌停板，"停牌躲股灾、复牌再补跌"那一幕就演不成了。
        for (UserScriptDay scriptDay : scriptDays) {
            ScriptType preType = ScriptType.valueOf(scriptDay.getScriptType());
            if (preType == ScriptType.HALT_SWARM) {
                haltHotSwarm(userId, board, MAPPER.readTree(scriptDay.getParamsJson()), newDay);
            } else if (preType == ScriptType.MASS_HALT) {
                haltMass(userId, board, MAPPER.readTree(scriptDay.getParamsJson()), newDay, eraRng);
            }
        }
        Random shuffleRng = WorldRandom.of(worldSeed, "script" + newDay);
        for (UserScriptDay scriptDay : scriptDays) {
            ScriptType type = ScriptType.valueOf(scriptDay.getScriptType());
            JsonNode params = MAPPER.readTree(scriptDay.getParamsJson());
            switch (type) {
                case LIMIT_UP_ALL -> sealAllDirection(userId, board,
                        params.get("sealRatio").asDouble(), SealState.UP, shuffleRng);
                case LIMIT_DOWN_ALL -> sealAllDirection(userId, board,
                        params.get("sealRatio").asDouble(), SealState.DOWN, shuffleRng);
                case RESCUE -> board.getShocks().enqueue(new PriceShock(0L, true,
                        0.02 + 0.02 * WorldRandom.of(worldSeed, "rescue" + newDay).nextDouble(),
                        1, PriceShock.Decay.ONCE));
                case SANCTION -> {
                    long ts = params.get("targetStockId").asLong();
                    forceSealStock(userId, board, ts, SealState.DOWN);
                    // 制裁闪崩 → 当日在跌停封死并停牌 1~3 天 → 复牌补跌（盐 "halt"+day 单个 int 确定性）
                    int days = 1 + WorldRandom.of(worldSeed, "halt" + newDay).nextInt(3);
                    haltService.haltForDays(userId, board, ts, newDay, days);
                }
                case CRASH_WEEK -> sealCrashSectors(userId, board,
                        params.get("sealRatio").asDouble(), shuffleRng);
                case AUTUMN_CRASH -> applyAutumnCrashOpen(userId, board, params, newDay, worldSeed);
                case CIRCUIT_BREAKER -> applyCircuitBreakerOpen(userId, board, newDay, worldSeed);
                case HOT_STREAK -> {
                    // 连板：名单里的票钉在涨停价（停牌中的由 forceSealStock 自己跳过）
                    for (JsonNode id : params.get("stockIds")) {
                        forceSealStock(userId, board, id.asLong(), SealState.UP);
                    }
                }
                case HALT_SWARM -> {
                    // 已在上面的前置阶段落地（顺序要求，不看声明次序）
                }
                case HUN_DAO -> {
                    long daoStockId = params.get("targetStockId").asLong();
                    forceSealStock(userId, board, daoStockId, SealState.DOWN);
                    notifyPublisher.system(userId, newDay, "一字断魂刀",
                            StockDefs.byId(daoStockId).name() + " 开盘即跌停、全天封死，救市后的第一刀砍在它身上。",
                            daoStockId);
                }
                case IPO -> {
                    // IPO 由打新流程处理（Phase 9.2）。
                }
                // ---- 2026-12 纪元重设计新增（附录 A.1）----
                case BROKER_LIMIT_UP -> {
                    sealSectors(userId, board, Set.of("券商"), SealState.UP);
                    notice(userId, newDay, "券商集体涨停",
                            "券商板块开盘即封涨停——这一轮行情的发动机，今天踩到了油门。");
                }
                case MARGIN_MILESTONE -> {
                    // 依据：两融破 2 万亿是情绪里程碑，不是国家队入场，量级比救市日（+2%~+4%）小一档；
                    // 2026-12-04 为守住有机贴板绝对量闸门再收一档（+0.7%~+1.4%）。
                    marketShock(board, 0.007, 0.014, 1.0, eraRng);
                    notice(userId, newDay, "两融余额破两万亿",
                            "融资余额第一次站上两万亿，杠杆资金还在往里冲。");
                }
                case MASS_HALT -> {
                    // 已在上面的前置阶段落地（停牌必须先于钉板，顺序要求，不看声明次序）
                }
                case CRASH_2 -> {
                    // 依据：股灾 2.0 的量级介于收官崩（-1.5%~-3.5% 跳空）与黑7月崩盘日（钉板）之间；
                    // 2026-12-04 为保整体偏牛再收一档（跳空 -1.5%~-3.2%），仍是"重演跌停"级别。
                    gapAllStocks(userId, board, 0.015, 0.032, -1.0, eraRng);
                    marketShock(board, 0.004, 0.010, -1.0, eraRng);
                    notice(userId, newDay, "股灾2.0",
                            "千股跌停重演，前一轮的伤口还没结痂就又裂开一次。");
                }
                case BABY_BOTTOM -> {
                    // 依据：附录 A.1 明写"婴儿底反弹次日跳空 +4%~+6%"。
                    gapAllStocks(userId, board, 0.040, 0.060, 1.0, eraRng);
                    notice(userId, newDay, "婴儿底反弹",
                            "双降落地，指数跳空高开——有人把这儿叫婴儿底，也有人说只是下跌中继。");
                }
                case CIRCUIT_SUSPENDED -> {
                    // 依据：暂停熔断只是止血，量级取全剧最小的正冲击档（+0.5%~+1.5%）。
                    marketShock(board, 0.005, 0.015, 1.0, eraRng);
                    notice(userId, newDay, "熔断机制暂停",
                            "交易所宣布暂停熔断机制，今天不再提前收工——但盘面还得自己走。");
                }
                case MSCI_INCLUSION -> {
                    // 依据：外资按指数配置蓝筹，利好集中在白马板块，不带小票。
                    sectorShock(board, BLUE_CHIP_SECTORS, 0.015, 0.030, 1.0, eraRng);
                    notice(userId, newDay, "MSCI 纳入",
                            "国际指数把 A 股纳入，蓝筹白马被外资按权重买了一遍。");
                }
                case SMALL_CAP_FLASH -> {
                    // 依据：漂亮50 行情里小票的杀跌是"闪崩"级别（跳空 -5%~-8%），不封板。
                    gapStocks(userId, board, HIGH_BETA_IDS, 0.050, 0.080, -1.0, eraRng);
                    notice(userId, newDay, "小票闪崩",
                            "资金从题材小票里夺路而逃，高弹性那批开盘就往下砸。");
                }
                case TARIFF_LANDED -> {
                    // 依据：首轮关税生效当日的跳空量级与收官崩同档（-1.5%~-3%），另追一条盘中余震。
                    gapAllStocks(userId, board, 0.015, 0.030, -1.0, eraRng);
                    marketShock(board, 0.005, 0.012, -1.0, eraRng);
                    notice(userId, newDay, "关税落地",
                            "加征关税正式生效，全市场一起往下走——清单上的行业一个都跑不掉。");
                }
                case RETALIATION_LIST -> {
                    // 依据：附录 A.1 农业只在"反制清单"当天脉冲（+3%~+6%），别的时候不给正系数。
                    sectorShock(board, Set.of("农业"), 0.030, 0.060, 1.0, eraRng);
                    notice(userId, newDay, "反制清单",
                            "对等反制清单出炉，农业种业当天逆势脉冲——全场只有这一块是红的。");
                }
                case NING_KING_LIMIT_UP -> {
                    long target = params.path("targetStockId").asLong(3L);
                    forceSealStock(userId, board, target, SealState.UP);
                    sectorShock(board, Set.of("新能源"), 0.015, 0.030, 1.0, eraRng);
                    notice(userId, newDay, "宁王涨停",
                            StockDefs.byId(target).name() + " 开盘封死涨停，赛道信仰又回来了。", target);
                }
                case CORE_ASSET_CRASH -> {
                    // 依据：2021 核心资产杀估值，家电/白酒/医药是重灾区（中证网口径：家电全年 -19.54%）。
                    sectorShock(board, CORE_ASSET_SECTORS, 0.030, 0.060, -1.0, eraRng);
                    notice(userId, newDay, "核心资产崩盘",
                            "抱团的核心资产集体杀估值，喝酒吃药的那批票今天最惨。");
                }
                case LITHIUM_BOOM -> {
                    // 依据：盐湖提锂是 2021 的题材主线，利好落在新能源与周期（钢铁）。
                    sectorShock(board, Set.of("新能源", "钢铁"), 0.020, 0.040, 1.0, eraRng);
                    notice(userId, newDay, "盐湖提锂",
                            "盐湖提锂技术突破，锂矿与新能源整车一起被资金抢筹。");
                }
                case HUGE_VOLUME -> {
                    // 依据：天量成交是情绪高点的标志，量级与两融里程碑同档（2026-12-04 收一档）。
                    marketShock(board, 0.007, 0.014, 1.0, eraRng);
                    notice(userId, newDay, "天量成交",
                            "成交额创出天量，多空双方在高位换手——谁在买，谁在卖？");
                }
                case STORAGE_SUPER_CYCLE -> {
                    // 依据：存储涨价是 2026H1 的业绩主线，利好集中在半导体。
                    sectorShock(board, Set.of("半导体"), 0.030, 0.060, 1.0, eraRng);
                    notice(userId, newDay, "存储超级周期",
                            "存储芯片报价连涨，半导体板块的业绩预期又被往上抬了一档。");
                }
                case HUNDRED_YUAN_BOOM -> {
                    // 依据：百元股大爆发是抱团行情的尾部特征，只抬高价那一档。
                    List<Long> highPrice = new ArrayList<>();
                    for (Quote quote : board.getQuotes().values()) {
                        if (!StockDefs.isEtf(quote.getStockId()) && !quote.isHalted()
                                && quote.getPrevClose() >= HUNDRED_YUAN_FLOOR) {
                            highPrice.add(quote.getStockId());
                        }
                    }
                    stockShocks(board, highPrice, 0.020, 0.040, 1.0, eraRng);
                    notice(userId, newDay, "百元股大爆发",
                            "高价股集体上冲，百元股俱乐部一天多了好几张新面孔。");
                }
                case COMPUTE_OVERSUPPLY -> {
                    sealSectors(userId, board, Set.of("算力"), SealState.DOWN);
                    notice(userId, newDay, "算力过剩",
                            "算力租赁报价松动，算力板块开盘即封跌停——这是这一轮崩盘的导火索。");
                }
                case VIOLENT_REBOUND -> {
                    // 依据：附录 A.1"暴力反弹"，跳空 +3%~+6%（比婴儿底反弹小一档）。
                    gapAllStocks(userId, board, 0.030, 0.060, 1.0, eraRng);
                    notice(userId, newDay, "暴力反弹",
                            "超跌之后资金抢反弹，指数跳空高开——空头说这是逃命波。");
                }
                case MONTH_END_REBOUND -> {
                    // 依据：月末反弹是资金回补，量级与两融里程碑同档（2026-12-04 收一档）。
                    marketShock(board, 0.007, 0.016, 1.0, eraRng);
                    notice(userId, newDay, "月末反弹",
                            "月末资金回补，指数收出一根像样的阳线。");
                }
                case OCTOBER_CRASH -> {
                    // 依据：十月再崩是"股灾 2.0"级别（跳空 -2%~-4%），但只钉科技、不扩面。
                    gapAllStocks(userId, board, 0.020, 0.040, -1.0, eraRng);
                    sealSectors(userId, board, TECH_SECTORS, SealState.DOWN);
                    notice(userId, newDay, "十月再崩",
                            "十月单边再崩一轮，科技股开盘即封跌停——政策底还没来。");
                }
                case ETF_SUPPORT -> {
                    // 依据：ETF 托市是"国家队买宽基"，量级与两融里程碑同档（2026-12-04 收一档）。
                    marketShock(board, 0.007, 0.014, 1.0, eraRng);
                    notice(userId, newDay, "ETF 托市",
                            "宽基 ETF 出现天量净流入，指数被硬生生托住。");
                }
                case POLICY_BOTTOM -> applyPolicyBottomOpen(userId, board, newDay, eraRng);
            }
        }
    }

    /**
     * 全市场跳空：非 ETF、非停牌、**未封板**的股票按 sign×uniform(lo,hi) 落地开盘价并回写 stock_state。
     * 已封板的票必须跳过：同日若先有钉板剧本（千股跌停/一字断魂刀/券商涨停），再覆盖它的价格
     * 会留下"封板状态还在、价格却不在板上"的脏状态。
     */
    private void gapAllStocks(long userId, QuoteBoard board, double lo, double hi, double sign, Random rng) {
        for (Quote quote : board.getQuotes().values()) {
            if (quote.isHalted() || StockDefs.isEtf(quote.getStockId())
                    || quote.getSealed() != SealState.NONE) {
                continue;
            }
            applyGapAndPersist(userId, quote, sign * (lo + (hi - lo) * rng.nextDouble()), rng);
        }
    }

    /** 指定股票池跳空（停牌股与已封板股跳过）。 */
    private void gapStocks(long userId, QuoteBoard board, Set<Long> stockIds,
                           double lo, double hi, double sign, Random rng) {
        for (Quote quote : board.getQuotes().values()) {
            if (quote.isHalted() || !stockIds.contains(quote.getStockId())
                    || quote.getSealed() != SealState.NONE) {
                continue;
            }
            applyGapAndPersist(userId, quote, sign * (lo + (hi - lo) * rng.nextDouble()), rng);
        }
    }

    private void applyGapAndPersist(long userId, Quote quote, double gap, Random rng) {
        sealMachine.applyOpenGap(quote, gap, rng);
        userStockStateMapper.update(null, new UpdateWrapper<UserStockState>()
                .eq("user_id", userId)
                .eq("stock_id", quote.getStockId())
                .set("open_price", BigDecimal.valueOf(quote.getOpen()))
                .set("high_price", BigDecimal.valueOf(quote.getHigh()))
                .set("low_price", BigDecimal.valueOf(quote.getLow()))
                .set("current_price", BigDecimal.valueOf(quote.getCurrent())));
    }

    /** 全市场一次性冲击（ONCE）：幅度 sign×uniform(lo,hi)。 */
    private void marketShock(QuoteBoard board, double lo, double hi, double sign, Random rng) {
        board.getShocks().enqueue(new PriceShock(0L, true,
                sign * (lo + (hi - lo) * rng.nextDouble()), 1, PriceShock.Decay.ONCE));
    }

    /** 板块一次性冲击：按板块成员展开成逐股 shock（SECTOR 级不入队，见 PriceShock）。 */
    private void sectorShock(QuoteBoard board, Set<String> sectors, double lo, double hi,
                             double sign, Random rng) {
        List<Long> members = new ArrayList<>();
        for (Quote quote : board.getQuotes().values()) {
            if (quote.isHalted() || StockDefs.isEtf(quote.getStockId())) {
                continue;
            }
            if (sectors.contains(SECTOR_BY_STOCK_ID.get(quote.getStockId()))) {
                members.add(quote.getStockId());
            }
        }
        stockShocks(board, members, lo, hi, sign, rng);
    }

    /** 逐股一次性冲击（每只一个幅度）。 */
    private void stockShocks(QuoteBoard board, List<Long> stockIds, double lo, double hi,
                             double sign, Random rng) {
        for (Long stockId : stockIds) {
            board.getShocks().enqueue(new PriceShock(stockId, false,
                    sign * (lo + (hi - lo) * rng.nextDouble()), 1, PriceShock.Decay.ONCE));
        }
    }

    /** 板块整体钉板（停牌股与已封板股跳过——不把别的剧本钉好的板翻面）。 */
    private void sealSectors(long userId, QuoteBoard board, Set<String> sectors, SealState direction) {
        for (Quote quote : board.getQuotes().values()) {
            if (quote.isHalted() || StockDefs.isEtf(quote.getStockId())
                    || quote.getSealed() != SealState.NONE) {
                continue;
            }
            if (sectors.contains(SECTOR_BY_STOCK_ID.get(quote.getStockId()))) {
                forceSealStock(userId, board, quote.getStockId(), direction);
            }
        }
    }

    /**
     * 千股停牌（附录 A.1 纪元 3）：按 haltRatio 洗牌挑一批股票停牌 haltDays 天。
     * 依据：2015.7 真实口径是上千家公司停牌（沪深两市约四成），停 1~2 个交易日；
     * 复牌那天的补跌由既有"复牌补跌"（-5%~-10%）接管。
     */
    private void haltMass(long userId, QuoteBoard board, JsonNode params, int newDay, Random rng) {
        double haltRatio = params.path("haltRatio").asDouble(0.35);
        int haltDays = params.path("haltDays").asInt(1);
        List<Long> candidates = new ArrayList<>();
        for (Quote quote : board.getQuotes().values()) {
            if (!quote.isHalted() && !StockDefs.isEtf(quote.getStockId())) {
                candidates.add(quote.getStockId());
            }
        }
        Collections.shuffle(candidates, rng);
        int target = (int) Math.round(candidates.size() * haltRatio);
        List<Long> halted = new ArrayList<>();
        for (int i = 0; i < target && i < candidates.size(); i++) {
            haltService.haltForDays(userId, board, candidates.get(i), newDay, haltDays);
            halted.add(candidates.get(i));
        }
        notifyPublisher.alert(userId, newDay, "千股停牌：" + halted.size() + " 只股票停牌",
                "上市公司集体以" + haltDays + "天停牌躲跌停——复牌那天要还的，一分都不会少。", null);
    }

    /**
     * 政策底兑现（附录 A.0/A.1 收官日）：全体跳空高开 +1.5%~+3.5%、科技优先——
     * 科技板块取区间上半（+2.2%~+3.5%），其余取下半（+1.5%~+2.2%），不封板。
     */
    private void applyPolicyBottomOpen(long userId, QuoteBoard board, int newDay, Random rng) {
        for (Quote quote : board.getQuotes().values()) {
            if (quote.isHalted() || StockDefs.isEtf(quote.getStockId())
                    || quote.getSealed() != SealState.NONE) {
                continue;
            }
            boolean tech = TECH_SECTORS.contains(SECTOR_BY_STOCK_ID.get(quote.getStockId()));
            double gap = tech
                    ? 0.022 + 0.013 * rng.nextDouble()
                    : 0.015 + 0.007 * rng.nextDouble();
            applyGapAndPersist(userId, quote, gap, rng);
        }
        notifyPublisher.system(userId, newDay, "政策底兑现",
                "政策底终于落地：全市场跳空高开、科技优先——三年一局，就以这一根阳线收官。", null);
    }

    /** 剧本日通知（SYSTEM/NOTIFY）。 */
    private void notice(long userId, int day, String title, String content) {
        notifyPublisher.system(userId, day, title, content, null);
    }

    /** 剧本日通知（带个股）。 */
    private void notice(long userId, int day, String title, String content, long stockId) {
        notifyPublisher.system(userId, day, title, content, stockId);
    }

    /** 熔断日开盘补强（spec §4.4 上午开盘指数即重挫）：除 circuitBreakerDay 标记外，
     *  对每只非停牌且未封板的股票再落地开盘跳空 −(0.06+0.02·u)（rng 盐 "circuit"+day
     *  每股一个 double，覆盖原隔夜跳空落地的价格，clamp 到跌停价）并回写 stock_state。
     *  指数不在此处更新——由 openDay 尾部的 {@link #recalculateOpeningIndex} 统一重算，
     *  避免跳空均值 −7% 恰为熔断阈值的口径被双计。 */
    private void applyCircuitBreakerOpen(long userId, QuoteBoard board, int newDay, long worldSeed) {
        Random rng = WorldRandom.of(worldSeed, "circuit" + newDay);
        for (Quote quote : board.getQuotes().values()) {
            if (quote.isHalted() || quote.getSealed() != SealState.NONE
                    || StockDefs.isEtf(quote.getStockId())) {
                continue;
            }
            double gap = -(0.06 + 0.02 * rng.nextDouble());
            sealMachine.applyOpenGap(quote, gap, rng);
            userStockStateMapper.update(null, new UpdateWrapper<UserStockState>()
                    .eq("user_id", userId)
                    .eq("stock_id", quote.getStockId())
                    .set("open_price", BigDecimal.valueOf(quote.getOpen()))
                    .set("high_price", BigDecimal.valueOf(quote.getHigh()))
                    .set("low_price", BigDecimal.valueOf(quote.getLow()))
                    .set("current_price", BigDecimal.valueOf(quote.getCurrent())));
        }
    }

    /** 统一重算开盘指数：昨收 × (1 + 未停牌股等权平均开盘收益)，开盘收益 =
     *  (开盘价 − prevClose)/prevClose（钉板股用钉板价、停牌股剔除），复用
     *  IndexCalculator。纯计算、不消费随机数，不破坏同 seed 同结果确定性——
     *  隔夜跳空/复牌补跌/剧本钉板/熔断补强等所有开盘期价格变动都在此一次性入指数。 */
    void recalculateOpeningIndex(QuoteBoard board) {
        Map<Long, Double> openReturns = new HashMap<>();
        for (Quote quote : board.getQuotes().values()) {
            if (quote.isHalted()) {
                continue;
            }
            double prevClose = quote.getPrevClose();
            openReturns.put(quote.getStockId(),
                    prevClose > 0 ? (quote.getCurrent() - prevClose) / prevClose : 0.0);
        }
        List<StockDef> active = board.getQuotes().values().stream()
                .filter(q -> !q.isHalted() && !StockDefs.isEtf(q.getStockId()))
                .map(q -> StockDefs.byId(q.getStockId()))
                .toList();
        board.setIndexValue(indexCalculator.nextIndex(board.getPrevIndex(), active, openReturns));
    }

    /**
     * 停牌潮（spec §4.4）：把连板妖股在股灾这天集体冻住——躲过当日跌停，{@code haltDays}
     * 天后由既有"复牌补跌"接管（−5%~−10%，15% 概率"妖股出关"）。停牌时价不动（HaltService
     * 语义）。必须发通知：玩家次日点这几只票会买不到，得知道是停牌而不是坏了。
     */
    private void haltHotSwarm(long userId, QuoteBoard board, JsonNode params, int newDay) {
        List<Long> stockIds = new ArrayList<>();
        for (JsonNode id : params.get("stockIds")) {
            stockIds.add(id.asLong());
        }
        int haltDays = params.get("haltDays").asInt();
        for (Long stockId : stockIds) {
            haltService.haltForDays(userId, board, stockId, newDay, haltDays);
        }
        String names = stockIds.stream().map(id -> StockDefs.byId(id).name()).collect(Collectors.joining("、"));
        notifyPublisher.alert(userId, newDay, "停牌潮：" + stockIds.size() + " 只连板股集体停牌",
                names + " 今日起停牌 " + haltDays + " 天，躲过了今天的千股跌停——复牌那天要还的，一分都不会少。", null);
    }

    /** 千股涨停/跌停：非停牌股洗牌后取前 round(24×sealRatio) 只钉板；ETF 不钉板（它跟指数走）。 */
    private void sealAllDirection(long userId, QuoteBoard board, double sealRatio,
                                  SealState direction, Random rng) {
        List<Long> candidates = new ArrayList<>();
        for (Quote quote : board.getQuotes().values()) {
            if (!quote.isHalted() && !StockDefs.isEtf(quote.getStockId())) {
                candidates.add(quote.getStockId());
            }
        }
        Collections.shuffle(candidates, rng);
        // 配额按"股票全集（含停牌）"算：ETF 不是股票、不参与千股涨跌停，也不能把分母撑大
        long stockCount = board.getQuotes().values().stream()
                .filter(q -> !StockDefs.isEtf(q.getStockId())).count();
        int target = (int) Math.round(stockCount * sealRatio);
        int sealedCount = 0;
        for (Long stockId : candidates) {
            if (sealedCount >= target) {
                break;
            }
            forceSealStock(userId, board, stockId, direction);
            sealedCount++;
        }
    }

    /**
     * 黑7月崩盘：科技板块先全部钉跌停；科技之外再按 {@code sealRatio × CRASH_BROAD_FACTOR}
     * 洗牌扩大跌停面，还原"基本全崩、科技最惨"的现实走势。银行/煤炭/白酒不钉板：
     * 它们只靠纪元的相对系数跌得更少，不会出现逆势涨停那种假戏。
     */
    private void sealCrashSectors(long userId, QuoteBoard board, double sealRatio, Random rng) {
        List<Long> broad = new ArrayList<>();
        for (Quote quote : board.getQuotes().values()) {
            // ETF 不在板块映射里（get 返回 null，而 Set.of.contains(null) 会 NPE），先跳过
            if (StockDefs.isEtf(quote.getStockId()) || quote.isHalted()) {
                continue;
            }
            String sector = SECTOR_BY_STOCK_ID.get(quote.getStockId());
            if (CRASH_DOWN_SECTORS.contains(sector)) {
                forceSealStock(userId, board, quote.getStockId(), SealState.DOWN);
            } else if (!CRASH_DEFENSIVE_SECTORS.contains(sector)) {
                broad.add(quote.getStockId());
            }
        }
        Collections.shuffle(broad, rng);
        int target = (int) Math.round(broad.size() * sealRatio * CRASH_BROAD_FACTOR);
        for (int i = 0; i < target && i < broad.size(); i++) {
            forceSealStock(userId, board, broad.get(i), SealState.DOWN);
        }
    }

    /**
     * 十月收官崩：收官日全体非 ETF、非停牌股温和低开 −(gapMin..gapMax)（rng salt "autumn"+day），
     * 不封板；再入一条市场级负冲击当盘中余震。幅度只有七月的三分之一左右——
     * 玩家看到的是"跌着收尾"，而不是第二个黑7月。
     */
    private void applyAutumnCrashOpen(long userId, QuoteBoard board, JsonNode params,
                                      int newDay, long worldSeed) {
        double gapMin = params.path("gapMin").asDouble(0.015);
        double gapMax = params.path("gapMax").asDouble(0.035);
        Random rng = WorldRandom.of(worldSeed, "autumn" + newDay);
        for (Quote quote : board.getQuotes().values()) {
            if (quote.isHalted() || StockDefs.isEtf(quote.getStockId())) {
                continue;
            }
            double gap = -(gapMin + (gapMax - gapMin) * rng.nextDouble());
            sealMachine.applyOpenGap(quote, gap, rng);
            userStockStateMapper.update(null, new UpdateWrapper<UserStockState>()
                    .eq("user_id", userId)
                    .eq("stock_id", quote.getStockId())
                    .set("open_price", BigDecimal.valueOf(quote.getOpen()))
                    .set("high_price", BigDecimal.valueOf(quote.getHigh()))
                    .set("low_price", BigDecimal.valueOf(quote.getLow()))
                    .set("current_price", BigDecimal.valueOf(quote.getCurrent())));
        }
        board.getShocks().enqueue(new PriceShock(0L, true,
                -(0.008 + 0.012 * rng.nextDouble()), 1, PriceShock.Decay.ONCE));
    }

    /**
     * 开盘钉板（一字板）：sealed=direction，<b>open=high=low=current</b> 全部贴到对应涨跌停价，
     * sealTicksLeft=TOTAL_TICKS（封至收盘），四个价格一起回写 stock_state。停牌股冻结跳过。
     *
     * <p><b>为什么今开也必须跟着贴</b>（2026-12-06 修日K失真）：这个方法只在开盘管线的剧本钉板
     * 阶段被调用（千股涨停/千股跌停/券商集体涨停/制裁闪崩/黑7月/算力过剩），语义就是
     * "从集合竞价起全天封死"。原先只改 current_price，今开还停在隔夜跳空算出来的价位上，
     * 落库的日K就成了 open≈昨收、close=涨停 的<b>大阳线</b>——现实里那一天是一根跳空的横线
     * （一字板），既没有实体也没有下影。日K与分时都从 stock_state 取数，所以四个价必须同时写。
     *
     * <p>盘中才封住的板不走这里（{@link SealMachine#apply} 保留真实今开）——那才该画成
     * 带实体的阳线；午间消息把板砸开由 {@code applyAfternoonGap} 负责，它明确不动今开，
     * 于是"一字开盘、午后炸板"仍能画出上影线。
     */
    private void forceSealStock(long userId, QuoteBoard board, long stockId, SealState direction) {
        Quote quote = board.quote(stockId);
        if (quote.isHalted()) {
            return;
        }
        double pinned = direction == SealState.UP ? quote.limitUpPrice() : quote.limitDownPrice();
        quote.setSealed(direction);
        quote.setOpen(pinned);
        quote.setHigh(pinned);
        quote.setLow(pinned);
        quote.setCurrent(pinned);
        quote.setSealTicksLeft(GameConstants.TOTAL_TICKS);
        userStockStateMapper.update(null, new UpdateWrapper<UserStockState>()
                .eq("user_id", userId)
                .eq("stock_id", stockId)
                .set("open_price", BigDecimal.valueOf(quote.getOpen()))
                .set("high_price", BigDecimal.valueOf(quote.getHigh()))
                .set("low_price", BigDecimal.valueOf(quote.getLow()))
                .set("current_price", BigDecimal.valueOf(quote.getCurrent())));
    }
}
