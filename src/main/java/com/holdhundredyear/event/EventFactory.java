package com.holdhundredyear.event;

import com.holdhundredyear.event.PendingActionQueue.PendingAction;
import com.holdhundredyear.event.PendingActionQueue.PendingKind;
import com.holdhundredyear.game.constants.EventSkeletons;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.constants.StockDefs.StockDef;
import com.holdhundredyear.game.content.SectorFlavor;
import com.holdhundredyear.game.content.StockPersonas;
import com.holdhundredyear.game.model.enums.EraCode;
import com.holdhundredyear.market.engine.PriceShock;
import com.holdhundredyear.market.entity.GameEvent;
import com.holdhundredyear.market.entity.UserGameState;
import com.holdhundredyear.market.entity.UserMessage;
import com.holdhundredyear.market.mapper.GameEventMapper;
import com.holdhundredyear.market.mapper.UserMessageMapper;
import com.holdhundredyear.market.quote.QuoteBoard;
import com.holdhundredyear.trade.CorporateActionService;
import com.holdhundredyear.world.EraScheduler;
import com.holdhundredyear.world.WorldRandom;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * 事件工厂（Phase 8.1，spec §8）：每日盘中掷骰事件的唯一入口——由
 * {@link com.holdhundredyear.market.WorldTickService#tickOne} 在每跳末尾调用
 * {@link #maybeRoll}。单盐确定性：rng = WorldRandom.of(worldSeed,
 * "event{day}.{tickIndex}")，全部掷骰集中在入队时，PendingAction 入队即预填
 * 文案/参数/真伪值，flush 时零掷骰。
 *
 * <p>本类只做编排与落库：选骨架/选目标在 {@link EventSelector}，槽位渲染在
 * {@link EventTextRenderer}，午间盘后消息在 {@link GapNewsPublisher}，到期待办在
 * {@link PendingActionQueue}。
 *
 * <p>calf 映射：七种冲击模式在入队时展开为 ShockQueue 的 PriceShock 与/或待到期
 * 定时器（TRUTH_REVEAL/REVEAL_SHOCK/REVERT_SHOCK/CHAIN_SHOCK）。TIMED 结构经
 * {@link #flushDueActions} 在每跳开头结算（到期翻面、追 followup 或入 shock）。
 *
 * <p>企业行动（Task 9.1）：掷出 fund-st-hat / fund-st-unhat / fund-turnaround /
 * fund-high-transfer / fund-dividend 这些 pool① 个股骨架时，在写库之后、入 shock 之前按
 * skeleton.code() 分派给 {@link CorporateActionService} 做真实的戴帽/摘帽/除权/分红
 * （事件氛围文案与 7 模式冲击照常保留，真实机制动作叠加其上）。
 *
 * <p>并发协议：正常读写都在 per-user 世界锁内串行（tickOne / 删档），
 * PendingActionQueue 内部用 ConcurrentHashMap 与 synchronizedList 仅为防御性兜底。
 * PendingAction 不持久化：重启即丢（spec 授权，followup 不了了之），删档时由
 * {@link com.holdhundredyear.market.GameEndService} 调 {@link #clearPending} 清理。
 */
@Service
public class EventFactory {

    /** 事件出现闸：掷骰通过率（8.5 主力剧本接管此落空分支，8.1 不处理）。 */
    private static final double EVENT_GATE = 0.65;

    /** 第 1 天第一次事件固定为牛市前夜；script_type 落库用于刷新/重启后的去重。 */
    static final String BULL_PRELUDE_SCRIPT_TYPE = "BULL_PRELUDE";

    /**
     * 逆纪元的全市场事件幅度折扣（2026-11-15 A 方案）。熊市里一条 +8% 的"政策利好"
     * 如果原样落地，会把 -2%/天的纪元漂移整个顶回去——玩家看到的就是"熊市天天涨"。
     * 顺纪元的事件给满，逆纪元的压到 0.3：利好照发，但在熊市里拉不动大盘。
     */
    static final double ERA_OPPOSITE_EVENT_SCALE = 0.30;

    /** 判定"纪元有明确方向"的每日 μ 阈值（0.3%/天）：灾后震荡/再平衡这种微漂移不缩放。 */
    static final double ERA_DIRECTION_THRESHOLD_PER_DAY = 0.003;

    /**
     * 全市场事件按纪元方向缩放：只作用于 MARKET 级（个股故事与板块轮动不动）。
     * 中性纪元（|μ| &lt; 0.3%/天）原样返回，保证灾后震荡/再平衡仍是"事件驱动"。
     * 方向取<b>当日所在段</b>的 μ（附录 A.2 分段 μ）：二次探底后半段是反弹，
     * 盛夏崩盘后半段是磨底，按整纪元首段判断会把利好当利空压掉。
     */
    static double eraAlignedMarketMagnitude(double mag, EraScheduler.EraInstance era, int day) {
        if (era == null) {
            return mag;
        }
        double dailyMu = era.segmentFor(day).muMkt() * GameConstants.TOTAL_TICKS;
        if (Math.abs(dailyMu) < ERA_DIRECTION_THRESHOLD_PER_DAY) {
            return mag;
        }
        return Math.signum(mag) == Math.signum(dailyMu) ? mag : mag * ERA_OPPOSITE_EVENT_SCALE;
    }

    private final UserMessageMapper userMessageMapper;
    private final MessageService messageService;
    private final GameEventMapper gameEventMapper;
    private final MainScriptService mainScriptService;
    private final CorporateActionService corporateActionService;
    private final DanmuService danmuService;
    private final EventSelector eventSelector;
    private final PendingActionQueue pendingQueue;
    private final GapNewsPublisher gapNewsPublisher;

    public EventFactory(UserMessageMapper userMessageMapper,
                        MessageService messageService,
                        GameEventMapper gameEventMapper,
                        MainScriptService mainScriptService,
                        CorporateActionService corporateActionService,
                        DanmuService danmuService,
                        EventSelector eventSelector,
                        PendingActionQueue pendingQueue,
                        GapNewsPublisher gapNewsPublisher) {
        this.userMessageMapper = userMessageMapper;
        this.messageService = messageService;
        this.gameEventMapper = gameEventMapper;
        this.mainScriptService = mainScriptService;
        this.corporateActionService = corporateActionService;
        this.danmuService = danmuService;
        this.eventSelector = eventSelector;
        this.pendingQueue = pendingQueue;
        this.gapNewsPublisher = gapNewsPublisher;
    }

    /**
     * 每跳事件掷骰入口（WorldTickService 在 setTickIndex 自增后调用，tickIndex 已+1）。
     * 流程：先结算到期待办 → 未到下次掷骰点直接返回 → 建 rng 并推进下次掷骰点
     * （顺序固定保证确定性）→ 事件出现闸 → 按纪元/来源/持仓过滤池 → 权重轮盘选骨架
     * → 掷变体/目标/幅度 → 填槽 → 写库（user_message + game_event）→ 按模式入
     * shock/定时器。
     */
    public void maybeRoll(long userId, UserGameState gs, QuoteBoard board) {
        long absTick = (long) gs.getCurrentDay() * GameConstants.TOTAL_TICKS + board.getTickIndex();
        flushDueActions(userId, gs, board, absTick);
        if (absTick < board.getNextRollAbsTick()) {
            return;
        }
        Random rng = WorldRandom.of(gs.getWorldSeed(),
                "event" + gs.getCurrentDay() + "." + board.getTickIndex());
        board.setNextRollAbsTick(absTick + rng.nextInt(10, 21));

        // 第 1 天第一次事件必出牛市前夜重大利好：走独立分支，不掷事件出现闸，
        // 也不交给主力剧本。game_event 留痕保证刷新/重启后不会二次触发。
        boolean bullPrelude = gs.getCurrentDay() == 1 && !bullPreludePlayed(userId);
        Set<Long> holdings = eventSelector.holdings(userId);
        EventSkeleton skeleton;
        if (bullPrelude) {
            skeleton = EventSelector.pickBullPrelude(rng);
        } else {
            if (rng.nextDouble() >= EVENT_GATE) {
                // 事件出现闸落空分支（35%）由 8.5 主力剧本接管（零剧本待命时入队一个新剧本）
                mainScriptService.maybeStart(userId, gs, board, rng);
                return;
            }

            EraCode era = board.getCurrentEra() != null ? board.getCurrentEra().code() : null;
            List<EventSkeleton> pool = EventSelector.rollablePool(era, holdings);
            if (pool.isEmpty()) {
                return;
            }
            Set<EraCode> allowed = era != null ? EnumSet.of(era) : EnumSet.noneOf(EraCode.class);
            skeleton = EventSelector.pickSkeleton(pool, allowed, rng);
        }

        EventSkeleton.Variant variant = skeleton.variants().get(rng.nextInt(skeleton.variants().size()));
        boolean marketWide = skeleton.scope() == EventSkeleton.Scope.MARKET;
        List<StockDef> candidates = marketWide ? List.of() : EventSelector.candidatesFor(variant.sector(), board);
        // 内幕消息（spec §7.2）：70% 送达，且只可能点名自己持仓的票——没持仓时根本不该收到
        if (skeleton.source() == EventSkeleton.Source.INSIDER) {
            if (rng.nextDouble() >= 0.70) {
                return;
            }
            candidates = candidates.stream().filter(c -> holdings.contains(c.id())).toList();
            if (candidates.isEmpty()) {
                return;
            }
        }
        Long targetStockId = null;
        if (skeleton.scope() == EventSkeleton.Scope.STOCK) {
            if (candidates.isEmpty()) {
                return;
            }
            targetStockId = EventSelector.pickTargetStock(skeleton, variant, candidates, holdings, rng);
        } else if (skeleton.scope() == EventSkeleton.Scope.SECTOR && candidates.isEmpty()) {
            return;
        }

        double lo = skeleton.impactRange()[0];
        double hi = skeleton.impactRange()[1];
        double mag = lo + (hi - lo) * rng.nextDouble();
        // 全市场消息跟着纪元方向走：熊市里的利好、牛市里的利空都只保留三成幅度。
        // 个股事件不缩放——每只票自己的故事仍然是随机、可押注的。
        if (marketWide) {
            mag = eraAlignedMarketMagnitude(mag, board.getCurrentEra(), gs.getCurrentDay());
        }

        String stockName = targetStockId != null ? StockDefs.byId(targetStockId).name() : null;
        String title = EventTextRenderer.fillSlots(variant.title(), stockName, rng);
        // STOCK 级事件 45% 改用该股专属事件文案：每只票有自己的新闻口径，
        // 而不是白酒和钢铁共用一套"业绩超预期"。掷骰固定在此处消费，顺序可复现。
        String textTemplate = variant.text();
        if (targetStockId != null && rng.nextDouble() < 0.45) {
            List<String> custom = StockPersonas.byId(targetStockId).news();
            textTemplate = custom.get(rng.nextInt(custom.size()));
        }
        String content = EventTextRenderer.fillSlots(textTemplate, stockName, rng);
        String followupContent = null;
        if (!skeleton.followupTexts().isEmpty()) {
            followupContent = EventTextRenderer.fillSlots(
                    skeleton.followupTexts().get(rng.nextInt(skeleton.followupTexts().size())),
                    stockName, rng);
        }

        // 板块级/全市场级消息：55% 改用该板块（或大盘）专属文案。标题与正文成对替换，
        // 传闻类同时换掉追报正文，保证"当初的谣"和"后来的辟谣"讲的是同一件事。
        if (targetStockId == null) {
            SectorFlavor.Channel channel = EventSelector.sectorChannelOf(skeleton.source());
            if (channel != null && rng.nextDouble() < EventSelector.SECTOR_FLAVOR_PROB) {
                String flavorSector = skeleton.scope() == EventSkeleton.Scope.SECTOR && variant.sector() != null
                        ? variant.sector() : SectorFlavor.MARKET;
                List<SectorFlavor.Entry> flavorPool = SectorFlavor.pool(flavorSector, channel);
                if (!flavorPool.isEmpty()) {
                    SectorFlavor.Entry entry = flavorPool.get(rng.nextInt(flavorPool.size()));
                    title = EventTextRenderer.fillSlots(entry.title(), stockName, rng);
                    content = EventTextRenderer.fillSlots(entry.text(), stockName, rng);
                    if (entry.reveal() != null && followupContent != null) {
                        followupContent = EventTextRenderer.fillSlots(entry.reveal(), stockName, rng);
                    }
                }
            }
        }

        // 模式相关掷骰（消费顺序固定，保证确定性）
        int driftTicks = 0;
        long revealDue = 0L;
        boolean confirmed = false;
        double revealPct = 0.0;
        long revertDue = 0L;
        double revertPct = 0.0;
        long chainDue1 = 0L;
        long chainDue2 = 0L;
        double chainPct1 = 0.0;
        double chainPct2 = 0.0;
        switch (skeleton.pattern()) {
            case SLOW_DRIFT -> driftTicks = rng.nextInt(skeleton.tickRange()[0], skeleton.tickRange()[1]);
            case BUY_RUMOR -> {
                driftTicks = rng.nextInt(skeleton.tickRange()[0], skeleton.tickRange()[1]);
                revealDue = absTick + rng.nextInt(90, 271);
                confirmed = EventSelector.rollTruth(skeleton, rng);
                revealPct = -mag * 0.8;
            }
            case OVERSHOOT_REVERT -> {
                revertDue = absTick + 90 + rng.nextInt(0, 21);
                revertPct = -mag * rng.nextDouble(0.3, 0.5);
            }
            case NEWS_FLIP -> {
                revealDue = absTick + rng.nextInt(90, 271);
                confirmed = EventSelector.rollTruth(skeleton, rng);
                double dir = confirmed ? Math.signum(mag) : -Math.signum(mag);
                if (rng.nextDouble() < 0.20) {
                    dir = -dir;
                }
                revealPct = dir * Math.abs(mag) * 0.4;
            }
            case CHAIN -> {
                chainPct1 = mag * rng.nextDouble(0.3, 0.5);
                chainDue1 = absTick + 90 + rng.nextInt(0, 45);
                chainPct2 = mag * rng.nextDouble(0.3, 0.5);
                chainDue2 = absTick + 180 + rng.nextInt(0, 45);
            }
            default -> { }
        }
        if (EventSelector.PENDING_SOURCES.contains(skeleton.source())
                && skeleton.pattern() != EventSkeleton.ImpactPattern.BUY_RUMOR
                && skeleton.pattern() != EventSkeleton.ImpactPattern.NEWS_FLIP) {
            revealDue = absTick + rng.nextInt(90, 271);
            confirmed = EventSelector.rollTruth(skeleton, rng);
        }

        // 写库：user_message + game_event（title/content 同消息）
        UserMessage message = new UserMessage();
        message.setUserId(userId);
        message.setSource(skeleton.source().name());
        message.setTruthStatus(EventSelector.truthStatusOf(skeleton.source()));
        message.setType("EVENT");
        message.setTitle(title);
        message.setContent(content);
        message.setStockId(targetStockId);
        // 板块级消息记下归属板块，个股页才能把"本板块的新闻"一起捞出来
        if (targetStockId == null && skeleton.scope() == EventSkeleton.Scope.SECTOR) {
            message.setSector(variant.sector());
        }
        message.setIsRead(false);
        message.setGameDay(gs.getCurrentDay());
        message.setCreatedAt(LocalDateTime.now());
        messageService.publish(message);

        // 股吧跟读（2026-10-25）：这条消息落地的那一跳，就有人接着它说话。
        // stockId=0 的事件挂在"大盘闲聊"上，每个股吧都看得见；点名个股的挂在它的股吧。
        danmuService.pushEventReaction(userId, targetStockId == null ? 0L : targetStockId,
                title, mag > 0, board.getTickIndex(), gs.getWorldSeed(), gs.getCurrentDay());

        GameEvent event = new GameEvent();
        event.setUserId(userId);
        event.setStockId(targetStockId);
        event.setScope(skeleton.scope().name());
        event.setScriptType(bullPrelude ? BULL_PRELUDE_SCRIPT_TYPE : "NONE");
        event.setEventType(mag > 0 ? "GOOD" : "BAD");
        event.setImpactPattern(skeleton.pattern().name());
        event.setTitle(title);
        event.setContent(content);
        event.setImpactPct(mag);
        event.setGameDay(gs.getCurrentDay());
        event.setCreatedAt(LocalDateTime.now());
        gameEventMapper.insert(event);

        // 企业行动接入（Task 9.1）：ST 戴帽/摘帽、10转10 除权、现金分红——对 target 股做真实
        // 世界行动（STOCK scope 才有 target；SECTOR/MARKET 骨架不命中，null 守卫跳过）。
        // 分红额在同一 rng 追加一次 nextDouble（0.5~2.0），计入本事件固定的随机消费顺序。
        // gameDay 与消息落库的 game_day 同口径（user_message.game_day schema 非空）
        int gameDay = gs.getCurrentDay();
        if (targetStockId != null) {
            switch (skeleton.code()) {
                case "fund-st-hat" -> corporateActionService.hat(userId, board, targetStockId, gameDay);
                case "fund-st-unhat", "fund-turnaround" ->
                        corporateActionService.unhat(userId, board, targetStockId, gameDay);
                case "fund-high-transfer" ->
                        corporateActionService.split10to10(userId, board, targetStockId, gameDay);
                case "fund-dividend" -> corporateActionService.cashDividend(userId, board, targetStockId,
                        0.5 + 1.5 * rng.nextDouble(), gameDay);
                default -> { }
            }
        }

        List<Long> shockTargets = marketWide ? List.of(0L)
                : skeleton.scope() == EventSkeleton.Scope.SECTOR
                        ? candidates.stream().map(StockDef::id).toList()
                        : List.of(targetStockId);
        // TRUTH_REVEAL 挂所有 PENDING 来源（MEDIA/RUMOR/INSIDER）事件，无论何种模式
        if (EventSelector.PENDING_SOURCES.contains(skeleton.source())) {
            pendingQueue.add(userId, new PendingAction(PendingKind.TRUTH_REVEAL, revealDue, message.getId(),
                    0L, false, 0.0, title, followupContent, confirmed ? "CONFIRMED" : "DENIED"));
        }
        switch (skeleton.pattern()) {
            case INSTANT -> enqueueShocks(board, shockTargets, marketWide, mag, 1, PriceShock.Decay.ONCE);
            case SPIKE_FADE -> {
                enqueueShocks(board, shockTargets, marketWide, mag, 3, PriceShock.Decay.LINEAR);
                enqueueShocks(board, shockTargets, marketWide, -mag, 9, PriceShock.Decay.EXP);
            }
            case SLOW_DRIFT -> enqueueShocks(board, shockTargets, marketWide, mag, driftTicks,
                    PriceShock.Decay.LINEAR);
            case BUY_RUMOR -> {
                enqueueShocks(board, shockTargets, marketWide, mag * 0.4, driftTicks, PriceShock.Decay.LINEAR);
                pendingQueue.addShock(userId, PendingKind.REVEAL_SHOCK, shockTargets, marketWide,
                        revealDue, revealPct);
            }
            case OVERSHOOT_REVERT -> {
                enqueueShocks(board, shockTargets, marketWide, mag, 1, PriceShock.Decay.ONCE);
                pendingQueue.addShock(userId, PendingKind.REVERT_SHOCK, shockTargets, marketWide,
                        revertDue, revertPct);
            }
            case NEWS_FLIP -> {
                enqueueShocks(board, shockTargets, marketWide, mag * 0.6, 1, PriceShock.Decay.ONCE);
                pendingQueue.addShock(userId, PendingKind.REVEAL_SHOCK, shockTargets, marketWide,
                        revealDue, revealPct);
            }
            case CHAIN -> {
                enqueueShocks(board, shockTargets, marketWide, mag, 1, PriceShock.Decay.ONCE);
                pendingQueue.addShock(userId, PendingKind.CHAIN_SHOCK, shockTargets, marketWide,
                        chainDue1, chainPct1);
                pendingQueue.addShock(userId, PendingKind.CHAIN_SHOCK, shockTargets, marketWide,
                        chainDue2, chainPct2);
            }
        }
    }

    /** 第 1 天是否已经出过牛市前夜事件：game_event 留痕，刷新/重启后仍能挡住重复触发。 */
    private boolean bullPreludePlayed(long userId) {
        return gameEventMapper.selectCount(new LambdaQueryWrapper<GameEvent>()
                .eq(GameEvent::getUserId, userId)
                .eq(GameEvent::getGameDay, 1)
                .eq(GameEvent::getScriptType, BULL_PRELUDE_SCRIPT_TYPE)) > 0;
    }

    /** 重开/登出时清除该 userId 所有待办（防 followup 指向被删除消息）。 */
    public void clearPending(long userId) {
        pendingQueue.clear(userId);
    }

    /**
     * 午间消息（spec §7.4）：午休期间抽 0~2 条，冲击不入当跳，而是记成下午开盘跳空，
     * 由 {@code MarketStateService.resumeAfternoon} 统一落地。快进走同一入口，所以等价性不变。
     */
    public int publishLunchNews(long userId, UserGameState gs, QuoteBoard board) {
        return publishLunchNews(userId, gs, board,
                WorldRandom.of(gs.getWorldSeed(), "lunch" + gs.getCurrentDay()));
    }

    /** 测试可注入随机流的重载：第一条 nextInt(3) 决定 0~2 条消息。 */
    int publishLunchNews(long userId, UserGameState gs, QuoteBoard board, Random rng) {
        return gapNewsPublisher.publishLunchNews(userId, gs, board, rng);
    }

    /**
     * 盘后消息（spec §7.4）：收盘结算时抽 0~2 条，冲击写进 {@code user_stock_state.gap_pct}，
     * 次日开盘由 {@code MarketStateService.applyOvernightGaps} 落地，形成隔夜跳空/一字板。
     */
    public int publishAfterHoursNews(long userId, UserGameState gs, QuoteBoard board) {
        return publishAfterHoursNews(userId, gs, board,
                WorldRandom.of(gs.getWorldSeed(), "afterhours" + gs.getCurrentDay()));
    }

    /** 测试可注入随机流的重载。 */
    int publishAfterHoursNews(long userId, UserGameState gs, QuoteBoard board, Random rng) {
        return gapNewsPublisher.publishAfterHoursNews(userId, gs, board, rng);
    }

    /** 每跳开头结算到期待办：TRUTH_REVEAL 翻面追报，冲击类入 shock 队列。 */
    private void flushDueActions(long userId, UserGameState gs, QuoteBoard board, long absTick) {
        for (PendingAction action : pendingQueue.drainDue(userId, absTick)) {
            if (action.kind() == PendingKind.TRUTH_REVEAL) {
                flushTruthReveal(userId, gs, action, board);
            } else {
                board.getShocks().enqueue(new PriceShock(action.stockId(), action.marketWide(),
                        action.pct(), 1, PriceShock.Decay.ONCE));
            }
        }
    }

    /** TRUTH_REVEAL 结算：原消息 truth_status 翻面 + 追一条 followup（source 同原消息，
     *  title 加【证实】/【辟谣】前缀，content 为入队时预选文案；掷骰为零）。 */
    private void flushTruthReveal(long userId, UserGameState gs, PendingAction action, QuoteBoard board) {
        userMessageMapper.update(null, new LambdaUpdateWrapper<UserMessage>()
                .eq(UserMessage::getId, action.messageId())
                .set(UserMessage::getTruthStatus, action.truthValue()));
        UserMessage original = userMessageMapper.selectById(action.messageId());
        if (original == null) {
            return;
        }
        UserMessage followup = new UserMessage();
        followup.setUserId(userId);
        followup.setSource(original.getSource());
        followup.setType("EVENT");
        followup.setTitle(("CONFIRMED".equals(action.truthValue()) ? "【证实】" : "【辟谣】") + action.title());
        followup.setContent(action.content());
        followup.setFollowupOf(action.messageId());
        followup.setIsRead(false);
        followup.setGameDay(gs.getCurrentDay());
        followup.setCreatedAt(LocalDateTime.now());
        messageService.publish(followup);
        // 证实/辟谣也要有人在股吧接一句：这条追报本身就是"剧情反转"的时刻
        danmuService.pushEventReaction(userId,
                original.getStockId() == null ? 0L : original.getStockId(),
                followup.getTitle(), "CONFIRMED".equals(action.truthValue()),
                board.getTickIndex(), gs.getWorldSeed(), gs.getCurrentDay());
    }

    /** 立即入 shock 队列：STOCK/SECTOR 每股一条，MARKET 一条 marketWide。 */
    private void enqueueShocks(QuoteBoard board, List<Long> stockIds, boolean marketWide,
                               double pct, int ticks, PriceShock.Decay decay) {
        for (Long stockId : stockIds) {
            board.getShocks().enqueue(new PriceShock(stockId, marketWide, pct, ticks, decay));
        }
    }

    // ---- 静态壳：保持既有调用方（MainScriptService 与统计测试）不变 ----

    static EventSkeleton pickSkeleton(List<EventSkeleton> pool, Set<EraCode> allowed, Random rng) {
        return EventSelector.pickSkeleton(pool, allowed, rng);
    }

    static boolean rollTruth(EventSkeleton skeleton, Random rng) {
        return EventSelector.rollTruth(skeleton, rng);
    }

    static long pickTargetStock(EventSkeleton skeleton, EventSkeleton.Variant variant,
                                List<StockDef> candidates, Set<Long> holdingStockIds, Random rng) {
        return EventSelector.pickTargetStock(skeleton, variant, candidates, holdingStockIds, rng);
    }

    static String fillSlots(String text, String stockName, Random rng) {
        return EventTextRenderer.fillSlots(text, stockName, rng);
    }

    static String rollAmount(Random rng) {
        return EventTextRenderer.rollAmount(rng);
    }

    static String rollUser(Random rng) {
        return EventTextRenderer.rollUser(rng);
    }
}
