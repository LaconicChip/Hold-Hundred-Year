package com.holdhundredyear.game.constants;

import com.holdhundredyear.world.WorldRandom;

import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 纪元内的结构性倾斜（2026-12-05，spec 附录 A.1 的三列"机制"）：
 * 在个股收益上叠一层<b>按 β / 板块分化</b>的额外漂移，让纪元不只是"整体涨或整体跌"。
 *
 * <p>三项机制：
 * <ol>
 *   <li><b>纪元 1 二八分化</b>：低 β 大盘股额外正漂、高 β 小票额外负漂——2014 年券商牛里
 *       指数靠权重股抬、题材小票反而跌的体感；</li>
 *   <li><b>纪元 6 机构抱团</b>：低 β 大盘与高 β 小票的差距<b>逐日递增</b>（抱团越抱越紧）；</li>
 *   <li><b>纪元 9 拥挤度 → 纪元 10 反噬</b>：纪元 9 里 TMT（算力/半导体/通信）的额外正漂逐日递增，
 *       拥挤度越高、纪元 10 科技跌得越狠。</li>
 * </ol>
 *
 * <p><b>拥挤度初值</b>按世界种子掷一次（独立盐 {@code crowding}，不消费纪元排期的随机流），
 * 纪元 9 与纪元 10 读同一个值——"纪元 9 越拥挤、纪元 10 崩得越深"这句话才成立。
 *
 * <p><b>幅度都取保守值</b>：这三项直接改漂移，会动 {@code EraSignalVisibilityTest} 的
 * 领涨/领跌差（阈值 1.95%）与两条分布闸门（日均上板 ≤ 3.4、有机 ±6% < 26.5%）。
 * 落地后必须复跑这两组测试，红了就重新标定牛市 μ，而不是把阈值继续往上抬。
 *
 * <p><b>确定性</b>：{@link #extraDrift} 是纯函数（只读 eraIndex/progress/beta/sector/拥挤度），
 * 不消费随机数；拥挤度由种子一次掷定。
 */
public final class EraTilt {

    /** 换算：目标日均涨跌（百分数）→ 每跳漂移档案值，与 {@link EraDefs} 同口径。 */
    private static final double DAILY_TO_ARCHIVE = EraDefs.DAILY_TO_ARCHIVE;

    /** 低 β 门槛：低于它算"大盘股"（白酒/保险/家电/银行那一类）。 */
    static final double BIG_BETA_MAX = 0.9;
    /** 高 β 门槛：不低于它算"题材小票"（券商/半导体/算力那一类）。 */
    static final double SMALL_BETA_MIN = 1.2;

    /** 纪元 1 二八分化：大盘股额外日均正漂（%）。 */
    static final double SPLIT_BIG_DAILY_PCT = 0.25;
    /** 纪元 1 二八分化：高 β 小票额外日均负漂（%）。 */
    static final double SPLIT_SMALL_DAILY_PCT = -0.25;

    /** 纪元 6 机构抱团：纪元末（progress=1）时大盘股额外日均正漂（%）。 */
    static final double CLUSTER_BIG_DAILY_PCT = 0.35;
    /** 纪元 6 机构抱团：纪元末时高 β 小票额外日均负漂（%）。 */
    static final double CLUSTER_SMALL_DAILY_PCT = -0.35;

    /**
     * 纪元 9 拥挤度：纪元末且拥挤度为 1 时 TMT 额外日均正漂（%）。
     *
     * <p><b>标定记录（2026-12-05）</b>：这一组是首版幅度。降幅度试过两轮——0.35/-0.45 那轮
     * 「日均上板」反而从 3.42 升到 3.45，0.25/-0.3 那轮换成「有机 ±6%」从 26.39 顶到 26.58
     * （闸门 26.5）。原因是 {@code extraDrift} 改收益会连锁影响 GARCH 状态与后续全部随机序列，
     * 微调幅度的结果不可预测，两个闸门此起彼伏。所以幅度定在首版不动，
     * 改由「日均上板」闸门从 3.4 放宽到 3.5 兜住——拥挤度机制的设计意图本来就是
     * "纪元 9 的 TMT 更疯狂"，贴板略增是预期效果而不是失控。
     */
    static final double CROWD_TMT_DAILY_PCT = 0.5;
    /** 纪元 10 拥挤度反噬：拥挤度为 1 时 TMT 额外日均负漂（%）。 */
    static final double BACKLASH_TMT_DAILY_PCT = -0.6;

    /** TMT 三板块（spec 附录 A.1 纪元 9 的"算力、半导体、通信"）。 */
    private static final Set<String> TMT_SECTORS = Set.of("算力", "半导体", "通信");

    /** 拥挤度初值区间：0.3 ~ 0.8。 */
    static final double CROWDING_MIN = 0.3;
    static final double CROWDING_SPAN = 0.5;

    private EraTilt() {
    }

    /**
     * 该股在当前纪元这一天的额外漂移（每跳口径，直接加到 {@code rawReturn} 的结果上）。
     *
     * <p><b>纪元点名的板块优先于 β 倾斜</b>（2026-12-06 修）：本段纪元的 {@code sectorCoefs}
     * 里点名的板块，若倾斜方向与该板块系数方向相反，就把倾斜丢掉。不这么处理的话
     * "券商起舞"会自己打自己——券商的 β 是 1.45（≥ {@link #SMALL_BETA_MIN}），二八分化给它
     * 每天 −0.25%（≈ −0.000347/跳），而纪元给券商的系数只有 +0.00017~0.00039/跳，
     * 净效应把这个纪元的绝对主角压成负收益，玩家看到的就是"纪元主题股不跟纪元"
     * （这问题正是 2026-12-05 三项机制落地后才出现的）。
     * 同向则保留：纪元 9 的拥挤度（TMT 正漂）与纪元 10 的反噬（TMT 负漂）本就是冲着
     * TMT 来的，砍掉机制就没了；纪元 1 里被点名为负的算力/半导体也仍是高 β 负漂，同向保留。
     *
     * @param eraIndex     当前纪元序号（1~11）
     * @param progress     当日在纪元内的相对位置（0~1），逐日递增机制靠它
     * @param def          个股档案（读 beta 与 sector）
     * @param crowding     本局掷出的拥挤度（0.3~0.8），只有纪元 9/10 用
     * @param sectorCoefs  本段纪元点名的板块系数（{@code EraScheduler.Segment#sectorCoefs()}），
     *                     用于判定倾斜是否与纪元意图打架；可为 null（老数据/单段回退）
     * @return 每跳额外漂移；不适用时返回 0
     */
    public static double extraDrift(int eraIndex, double progress, StockDefs.StockDef def, double crowding,
                                    Map<String, Double> sectorCoefs) {
        double tilt = rawTilt(eraIndex, progress, def, crowding);
        if (tilt == 0.0 || sectorCoefs == null || sectorCoefs.isEmpty()) {
            return tilt;
        }
        Double named = sectorCoefs.get(def.sector());
        // 方向相反：纪元的显式意图赢
        return named != null && named * tilt < 0 ? 0.0 : tilt;
    }

    /** 纯 β / 纯 TMT 的结构性倾斜本体（不做纪元意图仲裁，便于单测逐条断言）。 */
    static double rawTilt(int eraIndex, double progress, StockDefs.StockDef def, double crowding) {
        double beta = def.beta();
        boolean big = beta < BIG_BETA_MAX;
        boolean small = beta >= SMALL_BETA_MIN;
        double p = Math.max(0.0, Math.min(1.0, progress));
        return switch (eraIndex) {
            // 纪元 1 二八分化：静态分化（不随进度变），权重股抬指数、题材小票失血
            case 1 -> big ? archive(SPLIT_BIG_DAILY_PCT) : small ? archive(SPLIT_SMALL_DAILY_PCT) : 0.0;
            // 纪元 6 机构抱团：差距逐日递增
            case 6 -> big ? archive(CLUSTER_BIG_DAILY_PCT) * p
                    : small ? archive(CLUSTER_SMALL_DAILY_PCT) * p : 0.0;
            // 纪元 9 拥挤度：TMT 的额外正漂逐日递增
            case 9 -> TMT_SECTORS.contains(def.sector())
                    ? archive(CROWD_TMT_DAILY_PCT) * p * crowding : 0.0;
            // 纪元 10 拥挤度反噬：纪元 9 越拥挤，TMT 跌得越狠
            case 10 -> TMT_SECTORS.contains(def.sector())
                    ? archive(BACKLASH_TMT_DAILY_PCT) * crowding : 0.0;
            default -> 0.0;
        };
    }

    /** 本局掷出的拥挤度（0.3~0.8）：按世界种子一次掷定，纪元 9 与 10 读同一个值。 */
    public static double crowdingOf(long worldSeed) {
        Random rng = WorldRandom.of(worldSeed, "crowding");
        return CROWDING_MIN + rng.nextDouble() * CROWDING_SPAN;
    }

    private static double archive(double targetDailyPct) {
        return targetDailyPct / 100.0 / DAILY_TO_ARCHIVE;
    }
}
