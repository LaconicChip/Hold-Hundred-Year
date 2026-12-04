package com.holdhundredyear.event;

import com.holdhundredyear.game.constants.EventSkeletons;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.constants.StockDefs.StockDef;
import com.holdhundredyear.game.content.SectorFlavor;
import com.holdhundredyear.game.model.enums.EraCode;
import com.holdhundredyear.market.entity.UserPosition;
import com.holdhundredyear.market.mapper.UserPositionMapper;
import com.holdhundredyear.market.quote.QuoteBoard;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 事件骨架的筛选与抽取：候选池、权重轮盘、目标股、真伪钉点。
 *
 * <p>这里全是无状态的判定逻辑（除 {@link #holdings} 读一次持仓表），从
 * {@code EventFactory} 里原样搬出，公开签名与掷点顺序一字未改——同种子同结果不变。
 * 统计测试仍通过 {@code EventFactory} 的静态壳调用这些方法。
 */
@Component
class EventSelector {

    /** 事件来源白名单：仅这些来源可被随机掷出（FUN/NPC/SYSTEM 由剧本与系统逻辑使用）。 */
    static final Set<EventSkeleton.Source> ROLLABLE_SOURCES = EnumSet.of(
            EventSkeleton.Source.AUTHORITY, EventSkeleton.Source.MEDIA,
            EventSkeleton.Source.RUMOR, EventSkeleton.Source.INSIDER);

    /** 需 TRUTH_REVEAL 定时器的来源：消息先以 PENDING 落库，到期翻面并追 followup。 */
    static final Set<EventSkeleton.Source> PENDING_SOURCES = EnumSet.of(
            EventSkeleton.Source.MEDIA, EventSkeleton.Source.RUMOR, EventSkeleton.Source.INSIDER);

    /** 板块级消息改用板块专属文案的概率（其余保留事件骨架原文）。 */
    static final double SECTOR_FLAVOR_PROB = 0.55;

    private final UserPositionMapper userPositionMapper;

    EventSelector(UserPositionMapper userPositionMapper) {
        this.userPositionMapper = userPositionMapper;
    }

    /** 该 userId 全部持仓股（shares>0 的 stockId）。 */
    Set<Long> holdings(long userId) {
        return userPositionMapper.selectList(new LambdaQueryWrapper<UserPosition>()
                        .eq(UserPosition::getUserId, userId)
                        .gt(UserPosition::getShares, 0))
                .stream().map(UserPosition::getStockId).collect(Collectors.toUnmodifiableSet());
    }

    /** 可随机掷出的骨架池：来源白名单 + 内幕必须有持仓 + 纪元过滤。 */
    static List<EventSkeleton> rollablePool(EraCode era, Set<Long> holdings) {
        List<EventSkeleton> pool = new ArrayList<>();
        for (EventSkeleton skeleton : EventSkeletons.ALL) {
            if (!ROLLABLE_SOURCES.contains(skeleton.source())) {
                continue;
            }
            if (skeleton.source() == EventSkeleton.Source.INSIDER && holdings.isEmpty()) {
                continue;
            }
            if (!skeleton.eras().isEmpty() && (era == null || !skeleton.eras().contains(era))) {
                continue;
            }
            pool.add(skeleton);
        }
        return pool;
    }

    /** 牛市前夜骨架：bull- 前缀，供第 1 天第一次事件掷骰强制抽取。 */
    static List<EventSkeleton> bullPreludePool() {
        return EventSkeletons.ALL.stream()
                .filter(skeleton -> skeleton.code().startsWith("bull-"))
                .toList();
    }

    /** 第 1 天首掷的牛市前夜骨架：纪元固定为券商起舞（纪元 1），按骨架权重抽取。 */
    static EventSkeleton pickBullPrelude(Random rng) {
        List<EventSkeleton> pool = bullPreludePool();
        if (pool.isEmpty()) {
            throw new IllegalStateException("bull prelude pool is empty");
        }
        return pickSkeleton(pool, EnumSet.of(EraCode.BROKER_DANCE), rng);
    }

    /** 权重轮盘选骨架：先按纪元过滤（骨架 eras 为空=全纪元可用；allowed 为可用纪元集合）。 */
    static EventSkeleton pickSkeleton(List<EventSkeleton> pool, Set<EraCode> allowed, Random rng) {
        List<EventSkeleton> filtered = new ArrayList<>();
        for (EventSkeleton skeleton : pool) {
            if (skeleton.eras().isEmpty() || !Collections.disjoint(skeleton.eras(), allowed)) {
                filtered.add(skeleton);
            }
        }
        if (filtered.isEmpty()) {
            throw new IllegalArgumentException("event skeleton pool is empty after era filter");
        }
        double total = 0.0;
        for (EventSkeleton skeleton : filtered) {
            total += skeleton.weight();
        }
        double roll = rng.nextDouble() * total;
        for (EventSkeleton skeleton : filtered) {
            roll -= skeleton.weight();
            if (roll < 0) {
                return skeleton;
            }
        }
        return filtered.get(filtered.size() - 1);
    }

    /** 真伪钉点：AUTHORITY 恒真；其余以骨架 truthProb 掷点判断。 */
    static boolean rollTruth(EventSkeleton skeleton, Random rng) {
        if (skeleton.source() == EventSkeleton.Source.AUTHORITY) {
            return true;
        }
        return rng.nextDouble() < skeleton.truthProb();
    }

    /** 目标股轮盘：HOLDING_BIASED 时（持仓∩候选）权重 2、其余权重 1；ANY_STOCK 等权。
     *  variant 参数为签名兼容保留（后续板块路由扩展用），当前不参与。 */
    static long pickTargetStock(EventSkeleton skeleton, EventSkeleton.Variant variant,
                                List<StockDef> candidates, Set<Long> holdingStockIds, Random rng) {
        double total = 0.0;
        for (StockDef candidate : candidates) {
            total += weightOf(skeleton, candidate.id(), holdingStockIds);
        }
        double roll = rng.nextDouble() * total;
        for (StockDef candidate : candidates) {
            roll -= weightOf(skeleton, candidate.id(), holdingStockIds);
            if (roll < 0) {
                return candidate.id();
            }
        }
        return candidates.get(candidates.size() - 1).id();
    }

    /** 事件来源 → 板块文案类别；内幕等来源保留骨架原文（返回 null 即不替换）。 */
    static SectorFlavor.Channel sectorChannelOf(EventSkeleton.Source source) {
        return switch (source) {
            case AUTHORITY -> SectorFlavor.Channel.AUTHORITY;
            case MEDIA -> SectorFlavor.Channel.MEDIA;
            case RUMOR -> SectorFlavor.Channel.RUMOR;
            case FUN -> SectorFlavor.Channel.FUN;
            default -> null;
        };
    }

    /** 消息 truth_status：AUTHORITY 恒 CONFIRMED；MEDIA/RUMOR/INSIDER 先 PENDING；其余 null。 */
    static String truthStatusOf(EventSkeleton.Source source) {
        if (source == EventSkeleton.Source.AUTHORITY) {
            return "CONFIRMED";
        }
        return PENDING_SOURCES.contains(source) ? "PENDING" : null;
    }

    /** 该板块（sector=null 全板块）的非停牌候选股，停牌股不作冲击目标。 */
    static List<StockDef> candidatesFor(String sector, QuoteBoard board) {
        List<StockDef> candidates = new ArrayList<>();
        for (StockDef def : StockDefs.ALL) {
            if (sector != null && !def.sector().equals(sector)) {
                continue;
            }
            if (board.quote(def.id()).isHalted()) {
                continue;
            }
            candidates.add(def);
        }
        return candidates;
    }

    /** HOLDING_BIASED 时持仓权重 2、否则 1。 */
    private static double weightOf(EventSkeleton skeleton, long stockId, Set<Long> holdingStockIds) {
        return skeleton.target() == EventSkeleton.TargetSelector.HOLDING_BIASED
                && holdingStockIds.contains(stockId) ? 2.0 : 1.0;
    }
}
