package com.holdhundredyear.event;

import com.holdhundredyear.event.DanmuService.DanmuLine;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 弹幕的发送节流与发言排期，按「账户 × 股票」各自成一道闸。
 *
 * <p><b>按票计</b>是 2026-10-20 改的：原来节流是整个账户一把锁（任意两条隔 3 跳），
 * 于是全市场一天只能出三十来条、24 只票一分每票 1~2 条——玩家反馈"弹幕太少了"。
 * 真实的股吧是每只票各自有人说话，各有各的节奏，所以冷却也要按票算。
 *
 * <p>排期不用"每跳掷骰"而用"下次发言跳号"：几何分布会成团（连着两三条），
 * 看上去就是一轮一轮的；指数间隔才像人。
 */
@Component
class DanmuThrottle {

    /** 同一类别两条之间的最少跳数（按票计）：封板能连钉 30 跳，不设冷却就是一屏"封死涨停"。 */
    static final int SAME_CATEGORY_COOLDOWN_TICKS = 2;
    /** 同一只票的两条之间的最少跳数：弹幕是背景氛围，不是机关枪。 */
    static final int MIN_GAP_TICKS = 1;
    /** 记住最近几条文案，重复的直接不推（同一句看两次，人机味就出来了）。 */
    static final int RECENT_TEXT_MEMORY = 8;

    /** per-user × per-stock 发送节流（内存态，跨日靠跳序回零自动复位；重启后从头计也没坏处）。 */
    private final Map<Long, Map<Long, Throttle>> throttles = new ConcurrentHashMap<>();

    /**
     * 冷却判定与记账（同一只票上同步，跨票互不影响）。
     * 包内可见是为了让节流规则能被直接单测——它关系到"刷屏"这个玩家投诉点，
     * 不能只靠"看起来少了一点"来验收。
     */
    boolean allow(long userId, int tick, DanmuLine line) {
        Throttle t = throttleOf(userId, line.stockId());
        synchronized (t) {
            if (tick < t.lastTick) {
                // 跨日：跳序回零，冷却表整体作废，并把"上一条"推到本跳之前刚好满足最小间隔。
                // 别用 Integer.MIN_VALUE 当"很久以前"：tick - MIN_VALUE 会溢出成负数，
                // 结果第二天开盘第一跳反而永远被挡（这条是单测抓出来的）。
                t.byCategory.clear();
                t.lastTick = tick - MIN_GAP_TICKS;
            }
            Integer lastOfCategory = t.byCategory.get(line.category());
            if (lastOfCategory != null && tick - lastOfCategory < SAME_CATEGORY_COOLDOWN_TICKS) {
                return false;
            }
            if (tick - t.lastTick < MIN_GAP_TICKS) {
                return false;
            }
            if (t.recent.contains(line.text())) {
                return false;
            }
            t.byCategory.put(line.category(), tick);
            t.lastTick = tick;
            t.recent.addLast(line.text());
            while (t.recent.size() > RECENT_TEXT_MEMORY) {
                t.recent.removeFirst();
            }
            return true;
        }
    }

    /**
     * 这只票这一跳该轮到他说话了没——按"下一次发言时刻"排期，间隔服从指数分布。
     *
     * <p>连着来与隔很久来都会出现，节奏才是活的；配合 {@link #allow} 的同类冷却，
     * 不会出现"隔两跳一条"的机关枪。
     */
    boolean dueForSpeech(long userId, long stockId, int tick, double p, Random rng) {
        Throttle t = throttleOf(userId, stockId);
        synchronized (t) {
            if (tick < t.lastTick) {
                // 跨日：跳序回零，一切重排
                t.nextSpeechTick = -1;
                t.byCategory.clear();
                t.lastTick = tick - MIN_GAP_TICKS;
            }
            if (t.nextSpeechTick < 0 || tick >= t.nextSpeechTick) {
                double mean = 1.0 / Math.max(0.05, p);
                // 间隔服从指数分布：1 跳、2 跳、5 跳、9 跳都会出现（不是固定节奏）
                int interval = (int) (-Math.log(1.0 - rng.nextDouble()) * mean);
                t.nextSpeechTick = tick + Math.max(1, interval);
                return true;
            }
            return false;
        }
    }

    /** 取（并初始化）某个用户在某只票上的节流/排期状态。 */
    private Throttle throttleOf(long userId, long stockId) {
        return throttles.computeIfAbsent(userId, key -> new ConcurrentHashMap<>())
                .computeIfAbsent(stockId, key -> new Throttle());
    }

    /** 单个用户的单只票的节流与排期状态。 */
    private static final class Throttle {
        private final Map<String, Integer> byCategory = new HashMap<>();
        private final Deque<String> recent = new ArrayDeque<>();
        private int lastTick = -MIN_GAP_TICKS;
        /** 下一次发言的跳号（-1 = 未排期）：按随机间隔排期，节奏才不会"一轮一轮"。 */
        private int nextSpeechTick = -1;
    }
}
