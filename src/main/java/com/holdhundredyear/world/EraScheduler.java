package com.holdhundredyear.world;

import com.holdhundredyear.game.constants.EraDefs;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.game.model.enums.EraCode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 纪元掷骰器：给定 seed 生成全剧（{@code GameMode#totalDays()} 天）的 11 个纪元
 * 时间表与强度参数（纯函数、无状态）。分界点写在"36 交易日/年"的基准日历里，
 * 掷点时按本局 {@code GameMode.getDaysPerYear()} 等比映射——加一档节奏就是 GameMode 加一行，
 * 不再往 GameConstants 里塞"当前节奏"常量（那些已于 2026-09-29 删除）。
 *
 * <p>随机数消费顺序固定（同种子必得同结果）：
 * <ol>
 *   <li>年分界点：年1 b1,b2,b3 → 年2 len5,b → 年3 c1,c2,c3；</li>
 *   <li>按纪元 1..11 依次、纪元内按段 1..n 依次：每段先掷占比（1 个 double）→ μ（1 个 double）
 *       → 各板块系数（按 EraDefs 声明顺序，每个 1 个 double）。</li>
 * </ol>
 * 占比掷完按各段之和归一（单段纪元恒为 1.0），所以同种子同结果不依赖纪元长度。
 *
 * <p><b>分段 μ（附录 A.2）</b>：{@link EraInstance#segments()} 携带本局掷出的各段，
 * {@link EraInstance#segmentFor(int)} 按当日在纪元内的相对位置选段；
 * {@code muMkt}/{@code sectorCoefs} 保留首段（params_json 兼容旧读法），
 * 没有 segments 的旧实例（手工构造/老数据）回退成"整段用 muMkt"。
 */
public class EraScheduler {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 基准日历（EraDefs 纪元表所用）的一年天数与其三年起点。 */
    private static final int BASE_YEAR_DAYS = 36;
    private static final int BASE_YEAR2_START = 37;
    private static final int BASE_YEAR3_START = 73;

    /**
     * 纪元 3（股灾降临）的专属长度下限 = 4 天：股灾戏码要排"≥2 天千股跌停 → 救市 → 次日千股涨停"，
     * 少一天就会出两种难看结果：要么涨停漏到下一个纪元的第一格（玩家在"二次探底"开局看到千股涨停），
     * 要么只剩一天跌停、股灾演成一日游。快速模式年长减半到 12 天，这条下限尤其要守住
     * （年1 四段 2+2+4+2 = 10 ≤ 12，抖动仍有 2 天余量）。
     */
    private static final int CRASH_CHAIN_MIN_ERA_LEN = 4;

    /**
     * 纪元 11（二次探底·政策底）的长度下限：它要装下"9 月磨底 / 10 月再崩 ×2 /
     * 11 月政策底"三段，末段还压着收官日；压到 3 天就只剩一次再崩，政策底成了空中楼阁。
     * 标准模式 4 天；快速模式见 {@link #QUICK_POLICY_BOTTOM_MIN_ERA_LEN}（同样是 4 天，
     * 2~3 天时"十月再崩 + ETF 托市 + 收官政策底"抢不到格子，实测整类丢掉 ETF_SUPPORT）。
     */
    private static final int POLICY_BOTTOM_MIN_ERA_LEN = 4;

    /**
     * 快速模式下纪元 11 的下限 = 3 天。
     *
     * <p>2 天装不下收尾戏（"十月再崩 + ETF 托市 + 收官政策底"抢格子，实测 {@code ETF_SUPPORT}
     * 整类消失）。3 天配"<b>快速模式十月再崩只排 1 次</b>"（见
     * {@code ScriptDayScheduler.OCTOBER_CRASH_QUICK}）刚好排满：再崩 1 天 + ETF 托市 1 天 +
     * 政策底收官 1 天。
     *
     * <p>为什么不是 4 天：年 3 只有 12 天，四段要同时供纪元 8（2 天）、纪元 9（3 天，
     * 天量成交/存储超级周期/百元股大爆发三拍）、纪元 10（4 天，崩 2 天 + 暴力反弹 + 月末反弹）、
     * 纪元 11。给纪元 11 留 4 天就只剩 3 天给纪元 9，实测换来换去——
     * {@code HUNDRED_YUAN_BOOM} 从 10 次掉到 0 次，等于用一拍换两拍。
     */
    private static final int QUICK_POLICY_BOTTOM_MIN_ERA_LEN = 3;

    /**
     * 快速模式下纪元 9（天量成交）的下限 = 3 天：它有三拍名场面（天量成交 / 存储超级周期 /
     * 百元股大爆发），2 天必然挤掉最后一拍。
     */
    private static final int QUICK_HOT_ERA_MIN_ERA_LEN = 3;

    /**
     * 快速模式下纪元 10（抱团瓦解 / 黑7月）的下限 = 4 天。
     *
     * <p>2 天时崩盘与反弹抢不到格子（见 {@code ScriptDayScheduler} 的窗口预留：末两格留给
     * 暴力反弹 + 月末反弹），3 天时预留完只剩 1 格、崩盘周就变成"崩一天"。4 天才是
     * "崩 2 天 → 暴力反弹 → 月末反弹"这条短局戏的最小尺寸。
     */
    private static final int QUICK_CRASH_ERA_MIN_ERA_LEN = 4;

    /** 本局掷出的一段：占比（已归一）+ 该段市场 μ + 该段板块系数。 */
    public record Segment(double share, double muMkt, Map<String, Double> sectorCoefs) {
    }

    public record EraInstance(int eraIndex, EraCode code, int startDay, int endDay,
                              double muMkt, Map<String, Double> sectorCoefs, List<Segment> segments) {

        /** 兼容旧构造（无 segments）：整段沿用 muMkt/sectorCoefs。 */
        public EraInstance(int eraIndex, EraCode code, int startDay, int endDay,
                           double muMkt, Map<String, Double> sectorCoefs) {
            this(eraIndex, code, startDay, endDay, muMkt, sectorCoefs, List.of());
        }

        /** 本局各段；没有 segments（旧存档/手工构造）时回退成单段，μ 与板块系数取 muMkt/sectorCoefs。 */
        public List<Segment> segmentsOrFallback() {
            return segments.isEmpty() ? List.of(new Segment(1.0, muMkt, sectorCoefs)) : segments;
        }

        /**
         * day 落在哪一段：按该日在纪元内的相对位置（0 ≤ pos &lt; 1）与各段占比（已归一）比较，
         * 落在边界上归后一段。day 越界时夹到纪元内（不抛，恢复路径不该因为日期脏数据炸掉）。
         */
        public Segment segmentFor(int day) {
            List<Segment> all = segmentsOrFallback();
            if (all.size() == 1) {
                return all.get(0);
            }
            int len = Math.max(1, endDay - startDay + 1);
            int clamped = Math.min(Math.max(day, startDay), endDay);
            double pos = (clamped - startDay) / (double) len;
            double cumulative = 0.0;
            for (int i = 0; i < all.size(); i++) {
                cumulative += all.get(i).share();
                if (pos < cumulative || i == all.size() - 1) {
                    return all.get(i);
                }
            }
            return all.get(all.size() - 1);
        }

        /** day 落在第几段（0 起；单段恒为 0）。 */
        public int segmentIndexFor(int day) {
            List<Segment> all = segmentsOrFallback();
            Segment target = segmentFor(day);
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i) == target) {
                    return i;
                }
            }
            return 0;
        }

        /**
         * 第 index 段覆盖的交易日区间 {@code [lo, hi]}（含）；该段在本局一天都没占上时返回 null。
         * 逐日按 {@link #segmentIndexFor(int)} 归类，与引擎选段口径完全一致
         * （剧本日要落在"10 月再崩"那一段，不能自己再算一遍边界）。
         */
        public int[] segmentDayRange(int index) {
            int lo = Integer.MAX_VALUE;
            int hi = Integer.MIN_VALUE;
            for (int day = startDay; day <= endDay; day++) {
                if (segmentIndexFor(day) == index) {
                    lo = Math.min(lo, day);
                    hi = Math.max(hi, day);
                }
            }
            return lo == Integer.MAX_VALUE ? null : new int[]{lo, hi};
        }

        /**
         * params_json：保留 muMkt/sectorCoefs（首段），新增 segments 数组（每段 share/muMkt/sectorCoefs）。
         * 旧读法只看前两个键，所以老工具与老存档不受影响。
         */
        public String paramsJson() {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("muMkt", muMkt);
            params.put("sectorCoefs", sectorCoefs);
            List<Map<String, Object>> segs = new ArrayList<>();
            for (Segment segment : segmentsOrFallback()) {
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("share", segment.share());
                one.put("muMkt", segment.muMkt());
                one.put("sectorCoefs", segment.sectorCoefs());
                segs.add(one);
            }
            params.put("segments", segs);
            return MAPPER.writeValueAsString(params);
        }
    }

    public List<EraInstance> roll(long seed) {
        return roll(seed, GameMode.STANDARD);
    }

    /** 按本局模式掷纪元排期：快速模式年长减半，11 个纪元仍按序全覆盖。 */
    public List<EraInstance> roll(long seed, GameMode mode) {
        Random r = WorldRandom.of(seed, "era");

        GameMode gameMode = mode == null ? GameMode.STANDARD : mode;
        int dyp = gameMode.getDaysPerYear();
        int year1Start = 1, year1End = dyp;
        int year2Start = dyp + 1, year2End = dyp * 2;
        int year3Start = dyp * 2 + 1, year3End = gameMode.totalDays();

        // 年1 分界基准 11/21/29，抖动 ±3/±2/±2（掷点形状不变，只把结果日等比映射）
        int minEraLen = gameMode.getMinEraLen();
        // 每段的长度下限：年1 第三段（纪元3）要装下三天连戏，单独抬高
        int[] y1Min = {minEraLen, minEraLen, CRASH_CHAIN_MIN_ERA_LEN, minEraLen};
        int[] y2Min = {minEraLen, minEraLen, minEraLen};
        // 年3 的第 3、4 段（纪元 10 崩盘周、纪元 11 政策底）要装下自己的连戏，
        // 快速模式一年只有 12 天，按档案下限 2 天会把"暴力反弹 / ETF 托市"两拍直接挤没
        int era9Min = gameMode == GameMode.STANDARD ? minEraLen : QUICK_HOT_ERA_MIN_ERA_LEN;
        int era10Min = gameMode == GameMode.STANDARD ? minEraLen : QUICK_CRASH_ERA_MIN_ERA_LEN;
        int era11Min = gameMode == GameMode.STANDARD
                ? POLICY_BOTTOM_MIN_ERA_LEN : QUICK_POLICY_BOTTOM_MIN_ERA_LEN;
        // 快速模式年 3 = 2+3+4+3 = 12，正好一年；四段各自的名场面配额都保住
        int[] y3Min = {minEraLen, era9Min, era10Min, era11Min};
        int[] y1 = clampBoundaries(year1Start, year1End, y1Min,
                scale(11 + r.nextInt(7) - 3, gameMode),
                scale(21 + r.nextInt(5) - 2, gameMode),
                scale(29 + r.nextInt(5) - 2, gameMode));
        // 年2：熔断纪元长度 3~5 天（不随年长缩放，它本就是"几天"）；蓝筹/贸易战分界基准 56 抖动 ±3
        int len5 = 3 + r.nextInt(3);
        int[] y2 = clampBoundaries(year2Start, year2End, y2Min,
                year2Start + len5,
                scale(56 + r.nextInt(7) - 3, gameMode));
        // 年3 分界基准 84/95/102（2026-12 纪元重设计：原 84/96/104，给纪元 11 腾长度），抖动 ±2/±2/±1
        int[] y3 = clampBoundaries(year3Start, year3End, y3Min,
                scale(84 + r.nextInt(5) - 2, gameMode),
                scale(95 + r.nextInt(5) - 2, gameMode),
                scale(102 + r.nextInt(3) - 1, gameMode));

        int[][] spans = {
                {year1Start, y1[0] - 1},
                {y1[0], y1[1] - 1},
                {y1[1], y1[2] - 1},
                {y1[2], year1End},
                {year2Start, y2[0] - 1},
                {y2[0], y2[1] - 1},
                {y2[1], year2End},
                {year3Start, y3[0] - 1},
                {y3[0], y3[1] - 1},
                {y3[1], y3[2] - 1},
                {y3[2], year3End}};

        List<EraInstance> eras = new ArrayList<>(11);
        for (int i = 0; i < spans.length; i++) {
            EraDefs.EraDef def = EraDefs.ALL.get(i);
            List<Segment> segments = rollSegments(r, def);
            // muMkt/sectorCoefs 保留首段：params_json 的旧读法与 EventFactory/NpcService 的纪元级判断都认它
            Segment first = segments.get(0);
            eras.add(new EraInstance(def.eraIndex(), def.code(), spans[i][0], spans[i][1],
                    first.muMkt(), first.sectorCoefs(), segments));
        }
        return eras;
    }

    /**
     * 按段掷骰：每段固定消费 1（占比）+ 1（μ）+ 板块个数（系数）个 double，
     * 顺序按 EraDefs 声明；占比掷完按总和归一，单段纪元恒为 1.0。
     */
    private static List<Segment> rollSegments(Random r, EraDefs.EraDef def) {
        List<EraDefs.SegmentDef> defs = def.segments();
        double[] shares = new double[defs.size()];
        double[] mus = new double[defs.size()];
        List<Map<String, Double>> coefs = new ArrayList<>(defs.size());
        double shareSum = 0.0;
        for (int s = 0; s < defs.size(); s++) {
            EraDefs.SegmentDef segDef = defs.get(s);
            shares[s] = uniform(r, segDef.shareMin(), segDef.shareMax());
            shareSum += shares[s];
            // EraDefs 的 mu/板块区间是"相对强度"档案，落到每跳漂移前统一乘标定系数
            //（GameConstants.ERA_DRIFT_SCALE）：既要让主线压得住 5% 的日噪声，
            // 又不能回到"最热板块单日 +27%、天天贴板"的旧档。
            mus[s] = uniform(r, segDef.muMin(), segDef.muMax()) * GameConstants.ERA_DRIFT_SCALE;
            Map<String, Double> sectorCoefs = new LinkedHashMap<>();
            for (Map.Entry<String, EraDefs.SectorRange> e : segDef.sectorRanges().entrySet()) {
                // 板块系数只负责相对强弱：额外乘 SECTOR_COEF_SCALE（1.35），保留"领涨/领跌"
                // 的可见度；指数方向交给 muMkt，不再用 driftOffset 做等权中性化。
                sectorCoefs.put(e.getKey(), uniform(r, e.getValue().min(), e.getValue().max())
                        * GameConstants.ERA_DRIFT_SCALE * GameConstants.SECTOR_COEF_SCALE);
            }
            coefs.add(sectorCoefs);
        }
        List<Segment> segments = new ArrayList<>(defs.size());
        for (int s = 0; s < defs.size(); s++) {
            segments.add(new Segment(shareSum > 0 ? shares[s] / shareSum : 1.0 / defs.size(),
                    mus[s], coefs.get(s)));
        }
        return List.copyOf(segments);
    }

    /**
     * 把基准日历（{@value #BASE_YEAR_DAYS} 交易日/年）里的某一天，等比映射到当前年长
     * 日历中同一相对位置。抖动在映射前叠加，故随机数消费顺序与基准版本完全一致。
     */
    private static int scale(int baseDay, GameMode mode) {
        int dyp = mode.getDaysPerYear();
        int baseYearStart, yearStart;
        if (baseDay < BASE_YEAR2_START) {
            baseYearStart = 1;
            yearStart = 1;
        } else if (baseDay < BASE_YEAR3_START) {
            baseYearStart = BASE_YEAR2_START;
            yearStart = dyp + 1;
        } else {
            baseYearStart = BASE_YEAR3_START;
            yearStart = dyp * 2 + 1;
        }
        double fraction = (baseDay - baseYearStart) / (double) (BASE_YEAR_DAYS - 1);
        return yearStart + (int) Math.round(fraction * (dyp - 1));
    }

    /**
     * 安全网：按升序裁剪分界点。每段长度不得小于该段自己的下限（{@code minLens} 逐段给出，
     * 段数 = 分界点数 + 1，末段也算），并且每挪一个分界点都要给后面所有段留够总天数。
     * 在当前抖动幅度下多数情况是恒等变换，仅作防御——纪元3 的三天连戏下限与纪元 11 的
     * 政策底下限就靠它兜住。
     */
    private static int[] clampBoundaries(int yearStart, int yearEnd, int[] minLens, int... raw) {
        int[] boundaries = new int[raw.length];
        int prev = yearStart;
        for (int seg = 0; seg < raw.length; seg++) {
            int tail = 0;
            for (int j = seg + 1; j < minLens.length; j++) {
                tail += minLens[j];
            }
            int b = Math.min(Math.max(raw[seg], prev + minLens[seg]), yearEnd - tail + 1);
            boundaries[seg] = b;
            prev = b;
        }
        return boundaries;
    }

    private static double uniform(Random r, double min, double max) {
        return min + r.nextDouble() * (max - min);
    }
}
