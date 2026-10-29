package com.holdhundredyear.event;

import com.holdhundredyear.event.PendingActionQueue.PendingAction;
import com.holdhundredyear.event.PendingActionQueue.PendingKind;
import com.holdhundredyear.game.constants.EventSkeletons;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.constants.StockDefs.StockDef;
import com.holdhundredyear.game.content.SectorFlavor;
import com.holdhundredyear.game.model.enums.EraCode;
import com.holdhundredyear.market.entity.GameEvent;
import com.holdhundredyear.market.entity.UserGameState;
import com.holdhundredyear.market.entity.UserMessage;
import com.holdhundredyear.market.entity.UserStockState;
import com.holdhundredyear.market.mapper.GameEventMapper;
import com.holdhundredyear.market.mapper.UserStockStateMapper;
import com.holdhundredyear.market.quote.QuoteBoard;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 午间 / 盘后消息（spec §7.4）：抽 0~2 条写库，冲击不入当跳，而是记成"下午开盘跳空"
 * 或"次日隔夜跳空"，分别由 {@code MarketStateService.resumeAfternoon} 与
 * {@code applyOvernightGaps} 落地。快进走同一入口，所以等价性不变。
 */
@Component
class GapNewsPublisher {

    /** 午间/盘后消息落成跳空时的缩放与上限：事件骨架的幅度是"盘中冲击"，直接当隔夜
     *  跳空会把有机贴板率顶出 12% 的验收闸门。0.5 倍 + 单票累计 ±6% 既保留"消息能跳空"
     *  的体感，又不让每天都变成一字板。 */
    private static final double NEWS_GAP_SCALE = 0.5;
    private static final double NEWS_GAP_MAX = 0.06;

    private final MessageService messageService;
    private final GameEventMapper gameEventMapper;
    private final UserStockStateMapper userStockStateMapper;
    private final EventSelector eventSelector;
    private final PendingActionQueue pendingQueue;

    GapNewsPublisher(MessageService messageService,
                     GameEventMapper gameEventMapper,
                     UserStockStateMapper userStockStateMapper,
                     EventSelector eventSelector,
                     PendingActionQueue pendingQueue) {
        this.messageService = messageService;
        this.gameEventMapper = gameEventMapper;
        this.userStockStateMapper = userStockStateMapper;
        this.eventSelector = eventSelector;
        this.pendingQueue = pendingQueue;
    }

    /** 午间消息：第一条随机消费决定 0~2 条，冲击记账为下午开盘跳空。 */
    int publishLunchNews(long userId, UserGameState gs, QuoteBoard board, Random rng) {
        return publish(userId, gs, board, rng, rng.nextInt(3), true);
    }

    /** 盘后消息：冲击写进 {@code user_stock_state.gap_pct}，次日开盘落地。 */
    int publishAfterHoursNews(long userId, UserGameState gs, QuoteBoard board, Random rng) {
        return publish(userId, gs, board, rng, rng.nextInt(3), false);
    }

    /** 午间/盘后消息共用的落库与 gap 记账；消息文案仍取 skeleton × variant（event-copy.txt）。 */
    private int publish(long userId, UserGameState gs, QuoteBoard board, Random rng,
                        int count, boolean lunch) {
        if (count <= 0) {
            return 0;
        }
        EraCode era = board.getCurrentEra() != null ? board.getCurrentEra().code() : null;
        Set<Long> holdings = eventSelector.holdings(userId);
        List<EventSkeleton> pool = EventSelector.rollablePool(era, holdings);
        if (pool.isEmpty()) {
            return 0;
        }
        Set<EraCode> allowed = era != null ? EnumSet.of(era) : EnumSet.noneOf(EraCode.class);
        long absTick = (long) gs.getCurrentDay() * GameConstants.TOTAL_TICKS + board.getTickIndex();
        Map<Long, Double> gaps = new LinkedHashMap<>();
        int delivered = 0;
        for (int i = 0; i < count; i++) {
            EventSkeleton skeleton = EventSelector.pickSkeleton(pool, allowed, rng);
            EventSkeleton.Variant variant = skeleton.variants().get(rng.nextInt(skeleton.variants().size()));
            boolean marketWide = skeleton.scope() == EventSkeleton.Scope.MARKET;
            List<StockDef> candidates = marketWide ? List.of() : EventSelector.candidatesFor(variant.sector(), board);
            if (skeleton.source() == EventSkeleton.Source.INSIDER) {
                if (rng.nextDouble() >= 0.70) {
                    continue;
                }
                candidates = candidates.stream().filter(c -> holdings.contains(c.id())).toList();
                if (candidates.isEmpty()) {
                    continue;
                }
            }
            Long targetStockId = null;
            if (skeleton.scope() == EventSkeleton.Scope.STOCK) {
                if (candidates.isEmpty()) {
                    continue;
                }
                targetStockId = EventSelector.pickTargetStock(skeleton, variant, candidates, holdings, rng);
            } else if (skeleton.scope() == EventSkeleton.Scope.SECTOR && candidates.isEmpty()) {
                continue;
            }

            double lo = skeleton.impactRange()[0];
            double hi = skeleton.impactRange()[1];
            double mag = lo + (hi - lo) * rng.nextDouble();
            String stockName = targetStockId != null ? StockDefs.byId(targetStockId).name() : null;
            String title = EventTextRenderer.fillSlots(variant.title(), stockName, rng);
            String content = EventTextRenderer.fillSlots(variant.text(), stockName, rng);

            // 板块级/全市场消息 55% 换成该板块（或大盘）专属文案，标题正文成对替换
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
                    }
                }
            }

            UserMessage message = new UserMessage();
            message.setUserId(userId);
            message.setSource(skeleton.source().name());
            message.setTruthStatus(EventSelector.truthStatusOf(skeleton.source()));
            message.setType("EVENT");
            message.setTitle(title);
            message.setContent(content);
            message.setStockId(targetStockId);
            if (targetStockId == null && skeleton.scope() == EventSkeleton.Scope.SECTOR) {
                message.setSector(variant.sector());
            }
            message.setIsRead(false);
            message.setGameDay(gs.getCurrentDay());
            message.setCreatedAt(LocalDateTime.now());
            messageService.publish(message);

            GameEvent event = new GameEvent();
            event.setUserId(userId);
            event.setStockId(targetStockId);
            event.setScope(skeleton.scope().name());
            event.setScriptType("NONE");
            event.setEventType(mag > 0 ? "GOOD" : "BAD");
            event.setImpactPattern(skeleton.pattern().name());
            event.setTitle(title);
            event.setContent(content);
            event.setImpactPct(mag);
            event.setGameDay(gs.getCurrentDay());
            event.setCreatedAt(LocalDateTime.now());
            gameEventMapper.insert(event);

            // 传闻/报道/内幕照常走三态：午间消息的追报在下午或次日到达
            if (EventSelector.PENDING_SOURCES.contains(skeleton.source()) && !skeleton.followupTexts().isEmpty()) {
                String followup = EventTextRenderer.fillSlots(skeleton.followupTexts()
                        .get(rng.nextInt(skeleton.followupTexts().size())), stockName, rng);
                boolean confirmed = EventSelector.rollTruth(skeleton, rng);
                pendingQueue.add(userId, new PendingAction(PendingKind.TRUTH_REVEAL,
                        absTick + rng.nextInt(30, 121), message.getId(), 0L, false, 0.0,
                        title, followup, confirmed ? "CONFIRMED" : "DENIED"));
            }

            double gapMag = mag * NEWS_GAP_SCALE;
            if (marketWide) {
                for (StockDef def : StockDefs.ALL) {
                    if (!board.quote(def.id()).isHalted()) {
                        gaps.merge(def.id(), gapMag * def.policyBeta(), Double::sum);
                    }
                }
            } else if (skeleton.scope() == EventSkeleton.Scope.SECTOR) {
                for (StockDef def : candidates) {
                    gaps.merge(def.id(), gapMag, Double::sum);
                }
            } else if (targetStockId != null) {
                gaps.merge(targetStockId, gapMag, Double::sum);
            }
            delivered++;
        }

        if (lunch) {
            gaps.forEach((stockId, gap) -> board.addAfternoonGap(stockId, clampGap(gap)));
        } else {
            for (Map.Entry<Long, Double> entry : gaps.entrySet()) {
                userStockStateMapper.update(null, new LambdaUpdateWrapper<UserStockState>()
                        .eq(UserStockState::getUserId, userId)
                        .eq(UserStockState::getStockId, entry.getKey())
                        .set(UserStockState::getGapPct, clampGap(entry.getValue())));
            }
        }
        return delivered;
    }

    private static double clampGap(double gap) {
        return Math.max(-NEWS_GAP_MAX, Math.min(NEWS_GAP_MAX, gap));
    }
}
