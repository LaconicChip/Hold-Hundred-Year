package com.holdhundredyear.event;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 股吧情绪状态机（2026-12-05，spec 附录 A.4）：按「账户 × 股票」各自累积一个情绪值，
 * 决定这只票的闲聊从哪个情绪池抽。
 *
 * <p><b>为什么需要它</b>：旧版闲聊只有一池 380 条，涨跌之外全是"这票明天怎么看"这类
 * 万金油。真实的股吧里，连跌三天之后满屏是"别跌了心脏受不了"，连涨三天之后满屏是
 * "翻倍就走？不，我要三倍"——情绪是<em>有状态</em>的，不是每跳独立掷骰。
 *
 * <p><b>数值口径</b>：情绪值域 [-1, 1]，负 = 恐慌/愤怒，正 = 贪婪/喊单，0 = 平静。
 * 每跳按当日涨跌幅推动（{@link #PUSH_GAIN}），同时按 {@link #DECAY} 向 0 衰减——
 * 没有衰减的话一只票一旦涨停就永远停在贪婪态，第二天平开也还在喊"梭哈"，那是 bug 不是人。
 *
 * <p><b>不消费随机数</b>：这里只存数值，池名怎么选由 {@code DanmuService} 用弹幕自己的
 * rng 决定（{@code DanmuService.moodPoolOf}）。理由是同 seed 必须同结果——情绪一旦
 * 自己掷骰，就会把行情与弹幕的确定性搅在一起。
 *
 * <p>内存态、不落库：与 {@link DanmuThrottle} 一样，弹幕不进数据库，重启后从头累积也没坏处。
 */
@Component
class DanmuMood {

    /** 每跳衰减系数：0.92 ≈ 半衰期 8 跳，约等于"半小时行情"之后情绪回到中性。 */
    static final double DECAY = 0.92;
    /** 涨跌幅 → 情绪推动的增益：当日 ±5% 每跳推动 ±0.1。 */
    static final double PUSH_GAIN = 2.0;
    /** 单跳推动上限：避免一字板一跳就把情绪顶到极值。 */
    static final double PUSH_CAP = 0.25;

    /** 恐慌/愤怒阈值：≤ 这个值就落到恐慌侧。 */
    static final double PANIC_AT = -0.45;
    /** 贪婪/喊单阈值：≥ 这个值就落到贪婪侧。 */
    static final double GREED_AT = 0.45;
    /** 平静阈值：|mood| ≤ 这个值时走自嘲/归因外盘（无话找话说的那种）。 */
    static final double CALM_AT = 0.15;

    private final Map<Long, Map<Long, Double>> moods = new ConcurrentHashMap<>();

    /** 每跳更新一次：按当日涨跌幅推动情绪并衰减。 */
    void update(long userId, long stockId, double dayChangePct) {
        Map<Long, Double> byStock = moods.computeIfAbsent(userId, k -> new ConcurrentHashMap<>());
        double prev = byStock.getOrDefault(stockId, 0.0);
        double push = Math.max(-PUSH_CAP, Math.min(PUSH_CAP, dayChangePct * PUSH_GAIN));
        double next = Math.max(-1.0, Math.min(1.0, prev * DECAY + push));
        byStock.put(stockId, next);
    }

    /** 当前情绪值（没有记录时为 0）。 */
    double of(long userId, long stockId) {
        Map<Long, Double> byStock = moods.get(userId);
        return byStock == null ? 0.0 : byStock.getOrDefault(stockId, 0.0);
    }

    /** 删档时清掉该账户的情绪（与节流表一样跟着存档走）。 */
    void clear(long userId) {
        moods.remove(userId);
    }
}
