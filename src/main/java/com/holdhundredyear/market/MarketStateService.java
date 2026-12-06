package com.holdhundredyear.market;

import com.holdhundredyear.common.BizException;
import com.holdhundredyear.common.ErrorCode;
import com.holdhundredyear.event.EventFactory;
import com.holdhundredyear.event.HaltService;
import com.holdhundredyear.event.NotifyPublisher;
import com.holdhundredyear.game.content.EraNarratives;
import com.holdhundredyear.game.model.enums.EraCode;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.game.model.enums.MarketState;
import com.holdhundredyear.game.model.enums.ScriptType;
import com.holdhundredyear.game.model.enums.VolRegime;
import com.holdhundredyear.market.engine.SealMachine;
import com.holdhundredyear.market.entity.UserEra;
import com.holdhundredyear.market.entity.UserGameState;
import com.holdhundredyear.market.entity.UserScriptDay;
import com.holdhundredyear.market.entity.UserStockState;
import com.holdhundredyear.market.mapper.UserEraMapper;
import com.holdhundredyear.market.mapper.UserGameStateMapper;
import com.holdhundredyear.market.mapper.UserScriptDayMapper;
import com.holdhundredyear.market.mapper.UserStockStateMapper;
import com.holdhundredyear.market.quote.Quote;
import com.holdhundredyear.market.quote.QuoteBoard;
import com.holdhundredyear.trade.IpoService;
import com.holdhundredyear.world.EraScheduler;
import com.holdhundredyear.world.WorldRandom;
import com.holdhundredyear.world.WorldSeeder;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 交易日状态机与开盘管线（spec §3）：startDay 是唯一的日入口——
 * NOT_STARTED 开启第 1 日；CLOSED 开启下一交易日（current_day+1、隔夜跳空落地、
 * 纪元切换消息、波动体制掷点）；盘中态幂等返回；午休/结算/终态拒绝。
 * 开盘走 evict-then-reload：缓存板从最新 stock_state 行重建，陈旧分时/冲击自然清空。
 *
 * <p>盘中还提供日内状态转换（toLunchBreak/resumeAfternoon，由 WorldTickService 在
 * 半场边界自动调用）与盘中恢复兜底（rederiveDayContext，restore 后重算当日上下文）。
 *
 * <p>开盘还依次完成（spec §4.3/§4.4）：当日上下文写入（纪元/体制/熔断标记）、
 * 停牌复牌补跌、反向意外日掷点、剧本日强制行为（千股涨停/跌停钉板、救市全市场冲击、
 * 制裁闪崩钉跌停、黑7月按板块钉板；熔断日开盘补强 −6%~−8% 跳空；IPO 开盘无行为）。
 * 此外在 setCurrentEra 之后、状态落库前调用 {@link IpoService#onDayOpen} 处理打新时序
 * （申购通知/中签缴款/上市结算，盐独立于行情）。
 * 全部随机性经 WorldRandom.of(worldSeed, salt)，盐与消费顺序固定（同 seed 同日必得同结果）：
 * <ul>
 *   <li>"gap"+day：隔夜跳空（每股按 stockId 升序经 SealMachine，一字板时消费封板时长 int）；</li>
 *   <li>"resume"+day：复牌补跌（每股按 stockId 升序：路径 double → 补跌幅度 u double? →
 *       妖股一字板时长 int?）；</li>
 *   <li>"reverse"+day：反向意外日（单个 double，p&lt;0.08）；</li>
 *   <li>"script"+day：千股涨停/跌停选股（每条 LIMIT_*_ALL 行一次 Collections.shuffle，
 *       剧本日行按 ScriptType 声明顺序处理）；</li>
 *   <li>"rescue"+day：救市冲击幅度（单个 double）；</li>
 *   <li>"circuit"+day：熔断日开盘补强跳空（每股按声明序一个 double）；</li>
 *   <li>"volregime"+day：体制掷点（单个 double）。</li>
 * </ul>
 */
@Service
public class MarketStateService {

    private final UserGameStateMapper userGameStateMapper;
    private final UserStockStateMapper userStockStateMapper;
    private final NotifyPublisher notifyPublisher;
    private final UserEraMapper userEraMapper;
    private final UserScriptDayMapper userScriptDayMapper;
    private final QuoteBoardRegistry quoteBoardRegistry;
    private final HaltService haltService;
    private final IpoService ipoService;
    private final EventFactory eventFactory;
    private final SealMachine sealMachine = new SealMachine();
    private final DayOpenApplier dayOpenApplier;
    private final WorldSeeder worldSeeder;
    private final TransactionTemplate transactionTemplate;

    public MarketStateService(UserGameStateMapper userGameStateMapper,
                              UserStockStateMapper userStockStateMapper,
                              NotifyPublisher notifyPublisher,
                              UserEraMapper userEraMapper,
                              UserScriptDayMapper userScriptDayMapper,
                              QuoteBoardRegistry quoteBoardRegistry,
                              HaltService haltService,
                              IpoService ipoService,
                              EventFactory eventFactory,
                              DayOpenApplier dayOpenApplier,
                              WorldSeeder worldSeeder,
                              PlatformTransactionManager transactionManager) {
        this.userGameStateMapper = userGameStateMapper;
        this.userStockStateMapper = userStockStateMapper;
        this.notifyPublisher = notifyPublisher;
        this.userEraMapper = userEraMapper;
        this.userScriptDayMapper = userScriptDayMapper;
        this.quoteBoardRegistry = quoteBoardRegistry;
        this.haltService = haltService;
        this.ipoService = ipoService;
        this.eventFactory = eventFactory;
        this.dayOpenApplier = dayOpenApplier;
        this.worldSeeder = worldSeeder;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * 开盘（或进入下一交易日）。返回开盘后的行情板。
     * MORNING_OPEN/AFTERNOON_OPEN：幂等返回当前板；LUNCH_BREAK/SETTLING：NOT_TRADING_TIME；
     * BANKRUPT/FINISHED：FINISHED_STATE；无 game_state：NOT_FOUND。
     *
     * <p>并发协议（P5）：全程持有用户世界锁（registry 层，跨 evict 存活），事务经
     * TransactionTemplate 在锁内开启并提交——后到线程拿到锁时读到的必是已提交状态，
     * 杜绝并发双开（重复跳空/纪元消息）。
     */
    public QuoteBoard startDay(long userId) {
        return startDay(userId, null);
    }

    /**
     * 开盘（或进入下一交易日），可在未开盘时顺带改模式。
     *
     * <p><b>为什么允许就地改模式</b>（2026-12-05）：原先换模式要新建一份存档，于是一局要建两个档、
     * 留一个荒废。未开盘的存档零成交零消息，改 {@code game_mode} 不会动到任何账目，
     * 就不该逼玩家再建一个。已开盘的存档改模式会连纪元排期一起变，所以只在 NOT_STARTED 生效。
     *
     * <p><b>但"没有账目副作用"不等于"没有副作用"</b>（2026-12-06 补）：{@code user_era} 与
     * {@code user_script_day} 都是按年长掷出来的，改模式必须同事务调
     * {@link WorldSeeder#reseedSchedule(long, long, GameMode)} 一起重排——只写 {@code game_mode}
     * 会留下"模式是快速、排期是标准"的档，36 天走不完 11 个纪元，而且引擎（按模式重掷）与
     * 展示/剧本（读落库）会用两套纪元，纪元主题股随之失准。
     *
     * @param mode 目标模式（STANDARD / QUICK），null 或与当前相同时不改动
     */
    public QuoteBoard startDay(long userId, String mode) {
        quoteBoardRegistry.worldLock(userId).lock();
        try {
            return transactionTemplate.execute(status -> doStartDay(userId, mode));
        } finally {
            quoteBoardRegistry.worldLock(userId).unlock();
        }
    }

    /** startDay 事务体（世界锁内开启，提交先于锁释放）。 */
    private QuoteBoard doStartDay(long userId, String mode) {
        UserGameState gameState = requireGameState(userId);
        MarketState state = MarketState.valueOf(gameState.getMarketState());
        if (state == MarketState.NOT_STARTED && mode != null && !mode.isBlank()) {
            GameMode target = GameMode.of(mode);
            if (target != GameMode.of(gameState.getGameMode())) {
                gameState.setGameMode(target.name());
                userGameStateMapper.updateById(gameState);
                // 纪元排期与剧本日都是按年长派生的，改了 game_mode 必须同事务重排这两张表。
                // 漏掉这一步的后果（2026-12-06 实测到）：快速档带着 1–72 天的标准排期在第 36 天
                // 收官，后半段纪元与落在 37 天以后的剧本日永远不发生；而引擎算漂移走
                // eraInstanceForDay(seed, day, mode)（快速日历），展示与剧本读落库排期——
                // 两套纪元并存，玩家看到的就是"通知写着股灾、盘面在走牛市"。
                worldSeeder.reseedSchedule(userId, gameState.getWorldSeed(), target);
            }
        }
        switch (state) {
            case NOT_STARTED:
                return openDay(userId, gameState, gameState.getCurrentDay());
            case CLOSED:
                return openDay(userId, gameState, gameState.getCurrentDay() + 1);
            case MORNING_OPEN:
            case AFTERNOON_OPEN:
                return quoteBoardRegistry.getOrLoad(userId);
            case LUNCH_BREAK:
            case SETTLING:
                throw new BizException(ErrorCode.NOT_TRADING_TIME);
            case BANKRUPT:
            case FINISHED:
            default:
                throw new BizException(ErrorCode.FINISHED_STATE);
        }
    }

    /** 上午收盘：MORNING_OPEN → LUNCH_BREAK 持久化（tickOne 走满 45 跳自动调用），
     *  同时抽 0~2 条午间消息（spec §7.4），冲击记成下午开盘跳空。其他源状态抛 MARKET_CLOSED。 */
    @Transactional(rollbackFor = Exception.class)
    public void toLunchBreak(long userId) {
        UserGameState gameState = requireGameState(userId);
        eventFactory.publishLunchNews(userId, gameState, quoteBoardRegistry.getOrLoad(userId));
        transitionState(userId, MarketState.MORNING_OPEN, MarketState.LUNCH_BREAK);
    }

    /** 下午开盘：LUNCH_BREAK → AFTERNOON_OPEN，先把午间消息的跳空落地（spec §7.4），
     *  再转状态。其他源状态抛 MARKET_CLOSED。 */
    @Transactional(rollbackFor = Exception.class)
    public void resumeAfternoon(long userId) {
        UserGameState gameState = requireGameState(userId);
        QuoteBoard board = quoteBoardRegistry.getOrLoad(userId);
        Map<Long, Double> gaps = board.takeAfternoonGaps();
        if (!gaps.isEmpty()) {
            Random rng = WorldRandom.of(gameState.getWorldSeed(), "afternoongap" + gameState.getCurrentDay());
            for (Map.Entry<Long, Double> entry : gaps.entrySet()) {
                Quote quote = board.quote(entry.getKey());
                if (!quote.isHalted()) {
                    sealMachine.applyAfternoonGap(quote, entry.getValue(), rng);
                }
            }
        }
        transitionState(userId, MarketState.LUNCH_BREAK, MarketState.AFTERNOON_OPEN);
    }

    /** 收盘进入结算态（spec §3：45 跳收盘 AFTERNOON_OPEN → SETTLING，熔断提前收盘
     *  MORNING_OPEN → SETTLING）；源状态不符抛 MARKET_CLOSED。结算体（settle）随后
     *  在同一世界锁事务内落位终态。 */
    @Transactional(rollbackFor = Exception.class)
    public void toSettling(long userId, MarketState expected) {
        transitionState(userId, expected, MarketState.SETTLING);
    }

    /** 状态机转换落库：源状态不匹配抛 MARKET_CLOSED。 */
    private void transitionState(long userId, MarketState expected, MarketState target) {
        UserGameState gameState = requireGameState(userId);
        if (MarketState.valueOf(gameState.getMarketState()) != expected) {
            throw new BizException(ErrorCode.MARKET_CLOSED);
        }
        gameState.setMarketState(target.name());
        userGameStateMapper.updateById(gameState);
    }

    /** 盘中恢复兜底（P9 重启恢复）：全部当日上下文确定性重算，不依赖 DB 已写值——
     *  currentEra=eraInstanceForDay、volRegime=盐 "volregime"+day 重掷、reverseDay=
     *  盐 "reverse"+day 重掷、circuitBreakerDay=当日 script 含 CIRCUIT_BREAKER。
     *  调用方持有世界锁（restore 后 currentEra==null 即触发）。 */
    public void rederiveDayContext(long userId, QuoteBoard board) {
        UserGameState gameState = requireGameState(userId);
        long worldSeed = gameState.getWorldSeed();
        int day = gameState.getCurrentDay();
        board.setCurrentEra(eraInstanceForDay(worldSeed, day, GameMode.of(gameState.getGameMode())));
        board.setVolRegime(rollVolRegime(worldSeed, day));
        board.setReverseDay(WorldRandom.of(worldSeed, "reverse" + day).nextDouble() < 0.08);
        board.setCircuitBreakerDay(scriptDaysFor(userId, day).stream()
                .anyMatch(scriptDay -> ScriptType.CIRCUIT_BREAKER.name().equals(scriptDay.getScriptType())));
    }

    /**
     * 暂停 / 恢复本账户世界的实时推进（重要消息模态弹窗期间用，spec §12.1）。
     *
     * <p>只动内存标记：不开事务、不改价格与任何库内状态；快进（skip）与结算不看这个标记，
     * 所以玩家仍然可以随时"跳过当日"。幂等，重复调用无副作用。
     */
    public void setPaused(long userId, boolean paused) {
        ReentrantLock lock = quoteBoardRegistry.worldLock(userId);
        lock.lock();
        try {
            quoteBoardRegistry.getOrLoad(userId).setPaused(paused);
        } finally {
            lock.unlock();
        }
    }

    /** 开启第 newDay 个交易日：跳空落地（非首日，先于一切）→ 清板重载 → 当日上下文
     *  （纪元/体制/熔断标记）→ 停牌复牌补跌 → 反向意外日掷点 → 剧本日强制行为
     *  （钉板覆盖跳空落地的价格）→ 纪元消息 → 状态落库。 */
    private QuoteBoard openDay(long userId, UserGameState gameState, int newDay) {
        int prevDay = newDay - 1;
        long worldSeed = gameState.getWorldSeed();

        quoteBoardRegistry.evict(userId);
        QuoteBoard board = quoteBoardRegistry.getOrLoad(userId);

        // 当日指数基准 = 昨收指数（结算后 index_value 不再变动；首日即基期 1000）。
        // restore 读到的 prev_index 可能是上一日的，这里统一纠正并随后落库，
        // 使盘中重启后的熔断阈值基数仍是当日昨收（spec §10 单列两用的根治）。
        double dayBaseline = gameState.getIndexValue();
        board.setPrevIndex(dayBaseline);

        VolRegime regime = rollVolRegime(worldSeed, newDay);
        List<UserScriptDay> scriptDays = scriptDaysFor(userId, newDay);

        // 世界锁协议（P5）：开盘与调度/快进/交易互斥，锁内完成行情板写入。
        board.getLock().lock();
        try {
            if (prevDay > 0) {
                dayOpenApplier.applyOvernightGaps(userId, board, newDay, worldSeed);
            }
            board.getShocks().clear();
            board.setTickIndex(0);

            board.setCurrentEra(eraInstanceForDay(worldSeed, newDay, GameMode.of(gameState.getGameMode())));
            board.setVolRegime(regime);
            board.setCircuitBreakerDay(scriptDays.stream()
                    .anyMatch(day -> ScriptType.CIRCUIT_BREAKER.name().equals(day.getScriptType())));

            dayOpenApplier.resumeHaltedStocks(userId, board, newDay, worldSeed);
            board.setReverseDay(WorldRandom.of(worldSeed, "reverse" + newDay).nextDouble() < 0.08);
            dayOpenApplier.applyScriptDayBehaviors(userId, board, scriptDays, newDay, worldSeed);
            ipoService.onDayOpen(userId, gameState, board, newDay);
            // 所有开盘期价格变动（隔夜跳空→复牌补跌→剧本钉板→熔断补强）落地后，
            // 统一重算一次开盘指数（spec §4.2：指数按未停牌股票的平均涨跌幅更新）
            dayOpenApplier.recalculateOpeningIndex(board);
        } finally {
            board.getLock().unlock();
        }

        detectEraSwitchAndNotify(userId, newDay, prevDay);

        gameState.setCurrentDay(newDay);
        gameState.setMarketState(MarketState.MORNING_OPEN.name());
        gameState.setTickIndex(0);
        gameState.setVolRegime(regime.name());
        gameState.setPrevIndex(dayBaseline);
        userGameStateMapper.updateById(gameState);
        return board;
    }


    /** 查询 day 的剧本日行，按 ScriptType 声明顺序排序（与 ScriptDayScheduler 输出序一致），
     *  保证同日多剧本时随机消费顺序确定。 */
    private List<UserScriptDay> scriptDaysFor(long userId, int day) {
        List<UserScriptDay> rows = userScriptDayMapper.selectList(
                new LambdaQueryWrapper<UserScriptDay>()
                        .eq(UserScriptDay::getUserId, userId)
                        .eq(UserScriptDay::getGameDay, day));
        rows.sort(Comparator.comparingInt(row -> ScriptType.valueOf(row.getScriptType()).ordinal()));
        return rows;
    }

    /**
     * day 所属纪元：EraScheduler 按 worldSeed + 本局模式重掷，与 WorldSeeder 播种的
     * user_era 行同 seed 同模式同结果，11 个纪元恰好铺满 1..本局 totalDays。
     *
     * <p>模式必须传进来：纪元带着 muMkt 与板块系数，是行情漂移的唯一来源，也决定事件工厂
     * 挑哪些骨架、NPC 有没有"黑7月"反应、打新开板按几连板定价。漏传（走无模式的重载）就等于
     * 让快速模式的账户按标准日历漂移——通知写着"股灾降临"，盘面却在走牛市的漂移。
     */
    private EraScheduler.EraInstance eraInstanceForDay(long worldSeed, int day, GameMode mode) {
        for (EraScheduler.EraInstance era : new EraScheduler().roll(worldSeed, mode)) {
            if (era.startDay() <= day && day <= era.endDay()) {
                return era;
            }
        }
        return null;
    }

    /** 纪元切换检测：newDay 所在纪元 != prevDay 所在纪元（prevDay=0 视为无纪元，首日常开）时
     *  推送一条 SYSTEM/NOTIFY 消息，正文取 {@link EraNarratives#narrative(EraCode)} 的纪元叙事。 */
    private void detectEraSwitchAndNotify(long userId, int newDay, int prevDay) {
        UserEra current = eraForDay(userId, newDay);
        if (current == null) {
            return;
        }
        UserEra previous = prevDay > 0 ? eraForDay(userId, prevDay) : null;
        if (previous != null && previous.getEraIndex().equals(current.getEraIndex())) {
            return;
        }
        // 老存档的 era_code 还是 2026-12 改名前的旧枚举名，走 EraCode.of 做兼容
        EraCode code = EraCode.of(current.getEraCode());
        notifyPublisher.system(userId, newDay, "纪元切换：" + code.getName(), EraNarratives.narrative(code));
    }

    /** 查询 day 所属纪元（user_era 行 start_day <= day <= end_day）。 */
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

    /** 波动体制掷点（spec §4.3 三档）：WorldRandom.of(seed, "volregime"+day)，
     *  p<0.2 → CALM、p<0.8 → NORMAL、否则 WILD；同 seed 同日结果确定。 */
    private VolRegime rollVolRegime(long worldSeed, int currentDay) {
        Random rng = WorldRandom.of(worldSeed, "volregime" + currentDay);
        double p = rng.nextDouble();
        if (p < 0.2) {
            return VolRegime.CALM;
        }
        if (p < 0.8) {
            return VolRegime.NORMAL;
        }
        return VolRegime.WILD;
    }

    /** 取 game_state，无则抛 NOT_FOUND：本类与同包调度/快进共用的状态读取入口。 */
    UserGameState requireGameState(long userId) {
        UserGameState gameState = userGameStateMapper.selectOne(
                new LambdaQueryWrapper<UserGameState>().eq(UserGameState::getUserId, userId));
        if (gameState == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return gameState;
    }
}
