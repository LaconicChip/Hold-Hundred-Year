package com.holdhundredyear.game.content;

import java.util.List;

/**
 * 收盘总结的玩梗评语池：按"当日超额收益"分四档（大幅跑赢 / 跑赢 / 跑输 / 大幅跑输）。
 *
 * <p>放在 {@code game.content} 而不是 service 里，与 {@code SharkLines} / {@code DanmuTexts}
 * 一致：文案归文案，逻辑归逻辑。这里用 Java 常量而不是 {@code resources/content/*.txt}，
 * 是因为它只有四组且与阈值强耦合——阈值改了要连文案档位一起看，放在一处比跨文件对更安全。
 */
public final class MarketComments {

    /** 玩梗评语：大幅跑赢（超额 >= 3 个百分点）。 */
    public static final List<String> BIG_WIN = List.of(
            "今天你就是营业部最靓的仔，老王都开始找你要代码了。",
            "跑赢大盘这么多，建议明天直接去财经频道坐镇。",
            "这收益率，张大妈买菜都要先问问你买什么票。",
            "账户红得发紫，晚上加个鸡腿不过分。",
            "别人恐高你起飞，今天你就是风口本身。");

    /** 玩梗评语：跑赢（0 <= 超额 < 3）。 */
    public static final List<String> WIN = List.of(
            "小赚一点，落袋为安，稳字当头。",
            "跑赢大盘，虽不高调，但足够体面。",
            "今天账户的绿色只属于大盘，不属于你。",
            "稳步向前，散户的自我修养就是慢慢变富。");

    /** 玩梗评语：跑输（-3 < 超额 < 0）。 */
    public static final List<String> LOSS = List.of(
            "小亏怡情，就当给市场交了学费。",
            "跑输大盘不多，权当看了场付费直播。",
            "绿了，但没全绿，下周还能抢救一下。",
            "股神也有走神的一天，先捂住别慌。");

    /** 玩梗评语：大幅跑输（超额 <= -3）。 */
    public static final List<String> BIG_LOSS = List.of(
            "今天这根大阴线，建议裱起来留作纪念。",
            "别人割肉你断腕，营业部今日最佳悲情主角。",
            "账户绿得像韭菜地，你本人就是那茬韭菜。",
            "关灯吃面，面里记得加个蛋，安抚一下自己。",
            "跌得这么有排面，隔壁老王都忍不住来安慰你两句。");

    private MarketComments() {
    }
}
