package com.holdhundredyear.game.constants;

import com.holdhundredyear.game.model.enums.EraCode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 11 个纪元的基准时间表与强度区间（spec §4.3、附录 A.1/A.2）。
 *
 * <p>baseStartDay/baseEndDay 是"36 交易日/年、共 108 天"基准日历下的参考排期，仅供人读；
 * 实际排期由 EraScheduler 按本局 GameMode 的年长等比缩放，不读取这两个字段。
 *
 * <p><b>分段 μ（附录 A.2）</b>：真实历史没有恒定漂移阶段，所以每个纪元拆成 1~3 段，
 * 每段 = 占比区间 + μ 区间 + 该段的板块系数（可为空 = 这段不点名任何板块）。
 * EraScheduler 按段掷骰，WorldTickService 按当日在纪元内的相对位置选段。
 *
 * <p><b>μ 的写法是"目标日均 %"</b>，落到档案值要除以 {@link #DAILY_TO_ARCHIVE} = 7.2
 * （ERA_DRIFT_SCALE 0.16 × 90 跳 × 日内 OU 均值回归吃掉约一半）——所以档案里看到的
 * 0.0006 不是"每跳 0.06%"，而是"这一天指数大约涨 0.45%"。改 ERA_DRIFT_SCALE 或 OU_KAPPA
 * 都必须重跑十局导出重新标定。
 *
 * <p>sectorRanges 使用 LinkedHashMap，保证 EraScheduler 消费随机数的顺序确定。
 */
public final class EraDefs {

    /**
     * 目标日均涨跌（百分数，如 0.45 = +0.45%/天）→ 档案值的换算系数。
     * 7.2 = ERA_DRIFT_SCALE 0.16 × 90 跳 × OU 吃掉约一半（附录 A.1）。
     */
    public static final double DAILY_TO_ARCHIVE = 7.2;

    public record SectorRange(double min, double max) {
    }

    /**
     * 一段 μ 的定义：占比区间（掷骰后按各段之和归一）+ μ 区间 + 该段点名的板块系数。
     * 板块系数为空 Map 表示"这一段不点名任何板块"（个股只跟市场 μ 走）。
     */
    public record SegmentDef(double shareMin, double shareMax, double muMin, double muMax,
                             Map<String, SectorRange> sectorRanges) {
    }

    public record EraDef(int eraIndex, EraCode code, int baseStartDay, int baseEndDay,
                         List<SegmentDef> segments) {

        /** 首段 μ 下限（单段纪元即整段；多段纪元供旧读法与 params_json 首段兼容）。 */
        public double muMin() {
            return segments.get(0).muMin();
        }

        /** 首段 μ 上限。 */
        public double muMax() {
            return segments.get(0).muMax();
        }

        /** 首段板块系数（params_json 里的 sectorCoefs 就是它）。 */
        public Map<String, SectorRange> sectorRanges() {
            return segments.get(0).sectorRanges();
        }
    }

    public static final List<EraDef> ALL = List.of(
            // 1 券商起舞（2014.11–12）：二八分化——大盘股领涨，题材小票滞涨。
            // μ 为保持整体偏牛已从真实口径的 +0.45~+0.80 抬到 +1.10~+1.50（见附录 A.1 偏差说明）。
            // 2026-12-06 再降到 +0.95~+1.30：EraTilt 的"纪元点名板块优先于 β 倾斜"落地后，
            // 本纪元的五个高 β 板块（券商/传媒/算力/半导体/军工）全被点名为负或领涨，
            // 惩罚一律让位、只留下大盘股的正漂——倾斜从"均值中性"变成"整体加漂"，
            // 实测有机 ±6% 从 26.38% 顶到 26.89%（闸门 26.5）。按 §5 的规矩这是重标定 μ，
            // 不是把阈值往上抬。
            new EraDef(1, EraCode.BROKER_DANCE, 1, 10, List.of(
                    seg(1.0, 1.0, daily(0.95), daily(1.30), ranges(
                            entry("券商", 0.0008, 0.0018),
                            entry("保险", 0.0005, 0.0012),
                            entry("银行", 0.0004, 0.0010),
                            entry("传媒", -0.0006, -0.0002),
                            entry("算力", -0.0006, -0.0002),
                            entry("半导体", -0.0006, -0.0002),
                            entry("军工", -0.0005, -0.0002))))),
            // 2 杠杆疯牛（2015.1–6.12）：题材与成长齐飞，权重与红利滞涨。
            // μ 为保持整体偏牛已从真实口径的 +0.35~+0.60 抬到 +1.00~+1.40（见附录 A.1 偏差说明）。
            new EraDef(2, EraCode.LEVERAGE_BULL, 11, 20, List.of(
                    seg(1.0, 1.0, daily(1.00), daily(1.40), ranges(
                            entry("传媒", 0.0014, 0.0026),
                            entry("算力", 0.0014, 0.0026),
                            entry("通信", 0.0012, 0.0022),
                            entry("半导体", 0.0012, 0.0022),
                            entry("银行", -0.0006, -0.0003),
                            entry("煤炭", -0.0006, -0.0003),
                            entry("钢铁", -0.0006, -0.0003),
                            entry("白酒", -0.0006, -0.0003))))),
            // 3 股灾降临（2015.6.15–7.8）：主跌幅交给千股跌停剧本日，6 月疯涨的板块最惨。
            new EraDef(3, EraCode.CRASH, 21, 28, List.of(
                    seg(1.0, 1.0, daily(-1.4), daily(-1.0), ranges(
                            entry("传媒", -0.0025, -0.0015),
                            entry("算力", -0.0025, -0.0015),
                            entry("通信", -0.0020, -0.0010),
                            entry("半导体", -0.0020, -0.0010))))),
            // 4 二次探底（2015.8.18–12.31）：前 1/3 是股灾 2.0，后 2/3 国家队托底后的反弹。
            new EraDef(4, EraCode.SECOND_DIP, 29, 36, List.of(
                    seg(0.28, 0.38, daily(-0.9), daily(-0.6), ranges(
                            entry("券商", 0.0004, 0.0009),
                            entry("银行", -0.0004, -0.0001),
                            entry("白酒", -0.0004, -0.0001))),
                    seg(0.62, 0.72, daily(1.10), daily(1.50), ranges(
                            entry("券商", 0.0006, 0.0012),
                            entry("传媒", 0.0003, 0.0008),
                            entry("算力", 0.0002, 0.0006),
                            entry("银行", -0.0003, -0.0001),
                            entry("白酒", -0.0003, -0.0001))))),
            // 5 熔断开局（2016.1）：两次熔断，创业板（传媒/算力/半导体/通信）最深。
            new EraDef(5, EraCode.CIRCUIT_BREAKER, 37, 40, List.of(
                    seg(1.0, 1.0, daily(-1.6), daily(-1.2), ranges(
                            entry("传媒", -0.0020, -0.0012),
                            entry("算力", -0.0020, -0.0012),
                            entry("半导体", -0.0016, -0.0010),
                            entry("通信", -0.0016, -0.0010))))),
            // 6 漂亮50（2016.6–2017.12）：结构牛——涨幅主要靠白马板块系数。
            // μ 为保持整体偏牛已从真实口径的 +0.10~+0.25 抬到 +0.80~+1.20（仍低于纪元 1/2，赛道结构感保留）。
            new EraDef(6, EraCode.PRETTY_FIFTY, 41, 56, List.of(
                    seg(1.0, 1.0, daily(0.80), daily(1.20), ranges(
                            entry("白酒", 0.0008, 0.0016),
                            entry("家电", 0.0008, 0.0016),
                            entry("医药", 0.0006, 0.0014),
                            entry("保险", 0.0005, 0.0012),
                            entry("银行", 0.0004, 0.0010),
                            entry("传媒", -0.0010, -0.0005),
                            entry("算力", -0.0010, -0.0005),
                            entry("半导体", -0.0010, -0.0005),
                            entry("军工", -0.0008, -0.0004))))),
            // 7 贸易战熊市（2018.3–12）：28 个行业全跌，板块系数一律非正（没点名的板块系数为 0）。
            // 领跌按附录 A.1 的口径只点名有色（→钢铁/煤炭）/半导体/通信/军工；
            // 农业只在"反制清单"剧本日脉冲，这里不给正系数。
            new EraDef(7, EraCode.TRADE_WAR, 57, 72, List.of(
                    seg(1.0, 1.0, daily(-0.8), daily(-0.5), ranges(
                            entry("半导体", -0.0022, -0.0014),
                            entry("通信", -0.0022, -0.0014),
                            entry("军工", -0.0020, -0.0012),
                            entry("钢铁", -0.0018, -0.0010),
                            entry("煤炭", -0.0018, -0.0010))))),
            // 8 宁组合（2021 全年）：赛道轮动——全剧最需要分段的纪元，三段各换一批领涨。
            //（物流正系数无来源，已改成钢铁/煤炭。）μ 为保持整体偏牛已从真实口径的 +0.05~+0.20
            // 抬到 +0.80~+1.20（仍低于纪元 1/2，赛道结构感保留）。
            new EraDef(8, EraCode.NING_GROUP, 73, 84, List.of(
                    seg(0.30, 0.38, daily(0.80), daily(1.20), ranges(
                            entry("新能源", 0.0010, 0.0020),
                            entry("家电", -0.0006, -0.0002),
                            entry("券商", -0.0005, -0.0002),
                            entry("地产", -0.0006, -0.0002),
                            entry("白酒", -0.0006, -0.0002))),
                    seg(0.30, 0.38, daily(0.80), daily(1.20), ranges(
                            entry("钢铁", 0.0008, 0.0016),
                            entry("煤炭", 0.0008, 0.0016),
                            entry("新能源", 0.0004, 0.0010),
                            entry("家电", -0.0006, -0.0002),
                            entry("地产", -0.0006, -0.0002),
                            entry("白酒", -0.0005, -0.0002))),
                    seg(0.30, 0.38, daily(0.80), daily(1.20), ranges(
                            entry("新能源", 0.0010, 0.0020),
                            entry("钢铁", 0.0004, 0.0010),
                            entry("煤炭", 0.0004, 0.0010),
                            entry("券商", -0.0005, -0.0002),
                            entry("家电", -0.0006, -0.0002),
                            entry("白酒", -0.0006, -0.0002))))),
            // 9 AI抱团（2026.1–6）：结构牛——TMT 赛道系数仍是涨幅主力。
            // μ 为保持整体偏牛已从真实口径的 +0.05~+0.20 抬到 +0.85~+1.25（仍低于纪元 1/2）。
            // 拥挤度（TMT 额外正漂逐日递增）与纪元 10 的反噬已由 EraTilt 落地（2026-12-05），不在这里配。
            new EraDef(9, EraCode.AI_CLUSTER, 85, 95, List.of(
                    seg(1.0, 1.0, daily(0.85), daily(1.25), ranges(
                            entry("算力", 0.0019, 0.0034),
                            entry("半导体", 0.0014, 0.0024),
                            entry("通信", 0.0014, 0.0024),
                            entry("银行", -0.0006, -0.0002),
                            entry("煤炭", -0.0006, -0.0002),
                            entry("钢铁", -0.0006, -0.0002),
                            entry("白酒", -0.0006, -0.0002),
                            entry("农业", -0.0005, -0.0002))))),
            // 10 盛夏崩盘（2026.7–8）：前 60% 急跌、后 40% 阴跌磨底；红利只相对抗跌。
            // 拥挤度反噬（纪元 9 越拥挤、本纪元科技跌得越狠）已由 EraTilt 落地（2026-12-05）。
            new EraDef(10, EraCode.SUMMER_CRASH, 96, 102, List.of(
                    seg(0.55, 0.65, daily(-1.4), daily(-1.1), ranges(
                            entry("算力", -0.0026, -0.0018),
                            entry("半导体", -0.0026, -0.0018),
                            entry("通信", -0.0022, -0.0014),
                            entry("传媒", -0.0016, -0.0010),
                            entry("银行", 0.0002, 0.0006),
                            entry("煤炭", 0.0002, 0.0006),
                            entry("白酒", 0.0001, 0.0004))),
                    seg(0.35, 0.45, daily(-0.1), daily(0.2), ranges(
                            entry("算力", -0.0012, -0.0006),
                            entry("半导体", -0.0012, -0.0006),
                            entry("通信", -0.0010, -0.0005),
                            entry("银行", 0.0004, 0.0010),
                            entry("煤炭", 0.0004, 0.0010),
                            entry("白酒", 0.0003, 0.0008))))),
            // 11 二次探底·政策底（2026.9–11）：9 月磨底、10 月再崩、11 月政策底。
            new EraDef(11, EraCode.SECOND_DIP_POLICY_BOTTOM, 103, 108, List.of(
                    seg(0.28, 0.34, daily(-0.5), daily(-0.2), ranges(
                            entry("地产", 0.0006, 0.0014),
                            entry("银行", 0.0006, 0.0014),
                            entry("钢铁", -0.0006, -0.0002))),
                    seg(0.38, 0.46, daily(-1.8), daily(-1.4), ranges(
                            entry("银行", 0.0004, 0.0010),
                            entry("煤炭", 0.0004, 0.0010),
                            entry("算力", -0.0020, -0.0010),
                            entry("半导体", -0.0020, -0.0010),
                            entry("新能源", -0.0016, -0.0008))),
                    seg(0.20, 0.34, daily(0.8), daily(1.2), ranges(
                            entry("算力", 0.0010, 0.0020),
                            entry("半导体", 0.0010, 0.0020),
                            entry("通信", 0.0008, 0.0016))))));

    private EraDefs() {
    }

    /**
     * 该纪元的融资杠杆上限（融资负债 ≤ 净资产 × 该值，附录 A.1 专属机制）。
     *
     * <p>杠杆疯牛（2015 两融余额破 2 万亿）把保证金从 100% 降到 67%：玩家杠杆 1.0→1.5，
     * 赚得更快、股灾里也死得更快；二次探底·政策底（政策底兑现）把保证金降到 80%：杠杆 1.0→1.25。
     * 其余纪元一律 1.0（融资负债不超过净资产）。
     */
    public static double marginLeverageOf(EraCode code) {
        if (code == null) {
            return 1.0;
        }
        return switch (code) {
            case LEVERAGE_BULL -> 1.5;
            case SECOND_DIP_POLICY_BOTTOM -> 1.25;
            default -> 1.0;
        };
    }

    /** 目标日均涨跌（百分数）→ 档案值：÷ 7.2（见 {@link #DAILY_TO_ARCHIVE}）。 */
    private static double daily(double targetDailyPct) {
        return targetDailyPct / 100.0 / DAILY_TO_ARCHIVE;
    }

    private static SegmentDef seg(double shareMin, double shareMax, double muMin, double muMax,
                                  Map<String, SectorRange> sectorRanges) {
        return new SegmentDef(shareMin, shareMax, muMin, muMax, sectorRanges);
    }

    /** 按声明顺序构建 LinkedHashMap，固定掷强度时的随机数消费顺序。 */
    @SafeVarargs
    private static Map<String, SectorRange> ranges(Map.Entry<String, SectorRange>... entries) {
        Map<String, SectorRange> map = new LinkedHashMap<>();
        for (Map.Entry<String, SectorRange> entry : entries) {
            map.put(entry.getKey(), entry.getValue());
        }
        return Collections.unmodifiableMap(map);
    }

    private static Map.Entry<String, SectorRange> entry(String sector, double min, double max) {
        return Map.entry(sector, new SectorRange(min, max));
    }
}
