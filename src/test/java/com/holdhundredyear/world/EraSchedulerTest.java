package com.holdhundredyear.world;

import com.holdhundredyear.game.constants.EraDefs;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.model.enums.EraCode;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.world.EraScheduler.EraInstance;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EraSchedulerTest {

    private static final long SEED = 42L;

    private final EraScheduler scheduler = new EraScheduler();

    @Test
    void rollsAllElevenErasWithConsecutiveIndices() {
        List<EraInstance> eras = scheduler.roll(SEED);
        assertEquals(11, eras.size());
        for (int i = 0; i < 11; i++) {
            assertEquals(i + 1, eras.get(i).eraIndex(), "eraIndex at position " + i);
            assertEquals(EraCode.values()[i], eras.get(i).code(), "eraCode at position " + i);
        }
    }

    @Test
    void eraDisplayNamesMatchSpecExactly() {
        String[] expectedNames = {"牛市启动", "杠杆疯牛", "股灾降临", "二次探底", "熔断开局",
                "价值重估", "贸易战熊市", "赛道轮动", "天量成交", "抱团瓦解", "二次探底·政策底"};
        EraCode[] codes = EraCode.values();
        assertEquals(expectedNames.length, codes.length);
        for (int i = 0; i < codes.length; i++) {
            assertEquals(expectedNames[i], codes[i].getName(), "display name of " + codes[i]);
        }
    }

    /** 旧存档里的 era_code 还是 2026-12 改名前的枚举名，EraCode.of 必须认得。 */
    @Test
    void legacyEraCodeNamesStillResolve() {
        assertEquals(EraCode.BROKER_DANCE, EraCode.of("BULL_START"));
        assertEquals(EraCode.LEVERAGE_BULL, EraCode.of("EUPHORIA"));
        assertEquals(EraCode.SECOND_DIP, EraCode.of("POST_CRASH"));
        assertEquals(EraCode.PRETTY_FIFTY, EraCode.of("BLUE_CHIP"));
        assertEquals(EraCode.NING_GROUP, EraCode.of("NEW_ENERGY"));
        assertEquals(EraCode.AI_CLUSTER, EraCode.of("AI_BULL"));
        assertEquals(EraCode.SUMMER_CRASH, EraCode.of("BLACK_JULY"));
        assertEquals(EraCode.SECOND_DIP_POLICY_BOTTOM, EraCode.of("REBALANCE"));
        assertEquals(EraCode.CRASH, EraCode.of("CRASH"));
        assertThrows(IllegalArgumentException.class, () -> EraCode.of("NOT_AN_ERA"));
    }

    @Test
    void boundariesNeitherOverlapNorLeaveGaps() {
        for (long seed = 1; seed <= 1000; seed++) {
            List<EraInstance> eras = scheduler.roll(seed);
            assertEquals(1, eras.get(0).startDay(), "seed " + seed + " first era must start at day 1");
            assertEquals(GameMode.STANDARD.totalDays(), eras.get(10).endDay(),
                "seed " + seed + " last era must end on the final trading day");
            for (int i = 0; i < 10; i++) {
                assertEquals(eras.get(i).endDay() + 1, eras.get(i + 1).startDay(),
                        "seed " + seed + " gap/overlap between era " + (i + 1) + " and " + (i + 2));
            }
        }
    }

    /**
     * 纪元 3（股灾降临）要装下"≥2 天千股跌停 → 救市 → 次日千股涨停"，任何模式下都不得短于 4 天：
     * 快速模式把年长砍到 12 天，若放任抖动压成 2~3 天，股灾会演成一日游、涨停还会漏到下一个纪元。
     */
    @Test
    void eraThreeKeepsRoomForTheCrashChain() {
        for (GameMode mode : GameMode.values()) {
            for (long seed = 1; seed <= 1000; seed++) {
                EraInstance era3 = scheduler.roll(seed, mode).get(2);
                int len = era3.endDay() - era3.startDay() + 1;
                assertTrue(len >= 4, "mode " + mode + " seed " + seed + " era3 length " + len + " < 4");
            }
        }
    }

    @Test
    void everyEraLastsAtLeastThreeDaysAndStaysWithinItsYear() {
        // 纪元 1-4 属年1、5-7 属年2、8-11 属年3；年长由 GameMode.STANDARD.getDaysPerYear() 决定
        int[] eraYear = {0, 0, 0, 0, 1, 1, 1, 2, 2, 2, 2};
        int dyp = GameMode.STANDARD.getDaysPerYear();
        for (long seed = 1; seed <= 1000; seed++) {
            List<EraInstance> eras = scheduler.roll(seed);
            for (int i = 0; i < 11; i++) {
                EraInstance era = eras.get(i);
                int len = era.endDay() - era.startDay() + 1;
                assertTrue(len >= 3, "seed " + seed + " era " + (i + 1) + " length " + len + " < 3");
                assertTrue(era.startDay() >= dyp * eraYear[i] + 1 && era.endDay() <= dyp * (eraYear[i] + 1),
                        "seed " + seed + " era " + (i + 1) + " crosses year " + (eraYear[i] + 1) + ": ["
                                + era.startDay() + "," + era.endDay() + "]");
            }
        }
    }

    @Test
    void circuitBreakerEraOpensYearTwoWithLengthThreeToFive() {
        for (long seed = 1; seed <= 1000; seed++) {
            EraInstance era5 = scheduler.roll(seed).get(4);
            assertEquals(EraCode.CIRCUIT_BREAKER, era5.code());
            assertEquals(GameMode.STANDARD.getDaysPerYear() + 1, era5.startDay(),
                    "seed " + seed + " era 5 must open year 2");
            int len = era5.endDay() - era5.startDay() + 1;
            assertTrue(len >= 3 && len <= 5, "seed " + seed + " era 5 length " + len);
        }
    }

    @Test
    void quickModeStillCoversAllElevenErasInsideThirtySixDays() {
        for (long seed = 1; seed <= 1000; seed++) {
            List<EraInstance> eras = scheduler.roll(seed, GameMode.QUICK);
            assertEquals(11, eras.size(), "seed " + seed + " quick mode must keep all 11 eras");
            assertEquals(1, eras.get(0).startDay(), "seed " + seed + " first era starts day 1");
            assertEquals(GameMode.QUICK.totalDays(), eras.get(10).endDay(),
                    "seed " + seed + " last era must end on the quick-mode final day");
            for (int i = 0; i < 11; i++) {
                EraInstance era = eras.get(i);
                int len = era.endDay() - era.startDay() + 1;
                assertTrue(len >= GameMode.QUICK.getMinEraLen(),
                        "seed " + seed + " quick era " + (i + 1) + " length " + len
                                + " < " + GameMode.QUICK.getMinEraLen());
                assertTrue(era.startDay() >= 1 && era.endDay() <= 36,
                        "seed " + seed + " quick era " + (i + 1) + " outside 1..36");
                if (i < 10) {
                    assertEquals(era.endDay() + 1, eras.get(i + 1).startDay(),
                            "seed " + seed + " gap/overlap between quick era " + (i + 1) + " and " + (i + 2));
                }
            }
        }
    }

    /**
     * 快速模式年 3 四段的长度下限（2026-12-06）：2 / 3 / 4 / 3，正好等于一年 12 天。
     * 配额对应名场面：纪元 9 三拍（天量成交 / 存储超级周期 / 百元股大爆发）要 3 天，
     * 纪元 10 要"崩 2 天 + 暴力反弹 + 月末反弹"共 4 天，纪元 11 要"再崩 + ETF 托市 + 政策底收官"
     * 共 3 天（快速模式再崩只排 1 次，见 ScriptDayScheduler.OCTOBER_CRASH_QUICK）。
     * 代价：年 3 的纪元边界不再抖动（抖动仍留在年 1、年 2 与剧本日落点上）。
     *
     * <p>按档案下限 2 天排会挤掉两拍名场面：纪元 10 的"暴力反弹"窗口是
     * {@code [最后崩盘日+1, 纪元末日-1]}，2 天时恒为空；纪元 11 要在 2 天里同时塞
     * "十月再崩 + ETF 托市 + 收官政策底"，实测 {@code ETF_SUPPORT} 整类消失。
     * 短局要"更完整"，这两段就不能真的只有两天。
     */
    @Test
    void quickModeKeepsRoomForTheClosingSetPieces() {
        for (long seed = 1; seed <= 1000; seed++) {
            List<EraInstance> eras = scheduler.roll(seed, GameMode.QUICK);
            EraInstance era9 = eras.get(8);
            EraInstance era10 = eras.get(9);
            EraInstance era11 = eras.get(10);
            int len9 = era9.endDay() - era9.startDay() + 1;
            int len10 = era10.endDay() - era10.startDay() + 1;
            int len11 = era11.endDay() - era11.startDay() + 1;
            assertTrue(len9 >= 3, "seed " + seed + " quick era 9 length " + len9
                    + " cannot hold its three set pieces (百元股大爆发 first to be dropped)");
            assertTrue(len10 >= 4, "seed " + seed + " quick era 10 length " + len10
                    + " leaves no room for crash days plus the violent rebound");
            assertTrue(len11 >= 3, "seed " + seed + " quick era 11 length " + len11
                    + " leaves no room for the crash, the ETF rescue and the closing bottom");
            assertEquals(36, era11.endDay(), "seed " + seed + " era 11 must end on the final day");
            // 四段配额 2+3+4+3 = 12 正好一年，边界固定但次序不能乱
            assertTrue(era9.startDay() >= 25 && era10.startDay() >= 27 && era11.startDay() >= 31,
                    "seed " + seed + " quick year 3 mis-ordered: era9@" + era9.startDay()
                            + " era10@" + era10.startDay() + " era11@" + era11.startDay());
        }
    }

    @Test
    void hundredSeedsYieldMostlyDistinctSchedules() {
        Set<List<EraInstance>> distinct = LongStream.rangeClosed(1, 100)
                .mapToObj(scheduler::roll)
                .collect(Collectors.toSet());
        assertTrue(distinct.size() >= 90,
                "only " + distinct.size() + " distinct schedules out of 100 seeds");
    }

    @Test
    void paramsJsonValuesStayWithinDeclaredRanges() {
        JsonMapper mapper = JsonMapper.builder().build();
        for (long seed : new long[]{SEED, 7L, 20240101L}) {
            List<EraInstance> eras = scheduler.roll(seed);
            for (int i = 0; i < 11; i++) {
                EraInstance era = eras.get(i);
                EraDefs.EraDef def = EraDefs.ALL.get(i);

                JsonNode params = mapper.readTree(era.paramsJson());
                assertTrue(params.has("muMkt"), "seed " + seed + " era " + (i + 1) + " paramsJson misses muMkt");
                assertTrue(params.has("sectorCoefs"), "seed " + seed + " era " + (i + 1) + " paramsJson misses sectorCoefs");
                assertTrue(params.has("segments"), "seed " + seed + " era " + (i + 1) + " paramsJson misses segments");

                // 档案里的 mu/sector 是相对强度，落地统一乘标定系数（见 GameConstants），
                // 所以这里断言的是"缩放后的区间"，别改回原值：那等于把标定偷偷取消。
                double muScale = GameConstants.ERA_DRIFT_SCALE;
                double sectorScale = GameConstants.ERA_DRIFT_SCALE * GameConstants.SECTOR_COEF_SCALE;

                JsonNode segments = params.get("segments");
                assertEquals(def.segments().size(), segments.size(),
                        "seed " + seed + " era " + (i + 1) + " segment count mismatch");
                double shareSum = 0.0;
                for (int s = 0; s < segments.size(); s++) {
                    JsonNode segment = segments.get(s);
                    EraDefs.SegmentDef segDef = def.segments().get(s);
                    shareSum += segment.get("share").asDouble();
                    double mu = segment.get("muMkt").asDouble();
                    assertTrue(mu >= segDef.muMin() * muScale && mu <= segDef.muMax() * muScale,
                            "seed " + seed + " era " + (i + 1) + " segment " + s + " mu " + mu
                                    + " outside [" + segDef.muMin() * muScale + "," + segDef.muMax() * muScale + "]");
                    JsonNode coefs = segment.get("sectorCoefs");
                    Set<String> actualKeys = new HashSet<>();
                    for (Map.Entry<String, JsonNode> e : coefs.properties()) {
                        actualKeys.add(e.getKey());
                    }
                    assertEquals(segDef.sectorRanges().keySet(), actualKeys,
                            "seed " + seed + " era " + (i + 1) + " segment " + s + " sectorCoefs keys mismatch");
                    for (Map.Entry<String, EraDefs.SectorRange> e : segDef.sectorRanges().entrySet()) {
                        double coef = coefs.get(e.getKey()).asDouble();
                        assertTrue(coef >= e.getValue().min() * sectorScale
                                        && coef <= e.getValue().max() * sectorScale,
                                "seed " + seed + " era " + (i + 1) + " segment " + s + " sector " + e.getKey()
                                        + " coef " + coef + " outside [" + e.getValue().min() * sectorScale
                                        + "," + e.getValue().max() * sectorScale + "]");
                    }
                }
                assertEquals(1.0, shareSum, 1e-9,
                        "seed " + seed + " era " + (i + 1) + " segment shares must sum to 1");

                // muMkt/sectorCoefs 保留首段（params_json 兼容旧读法）
                assertEquals(segments.get(0).get("muMkt").asDouble(), params.get("muMkt").asDouble(), 1e-12,
                        "seed " + seed + " era " + (i + 1) + " muMkt must be the first segment");
            }
        }
    }

    /**
     * 分段 μ：每一段都要真的被某几天用上（占比掷出来不能是 0），
     * 且按相对位置选段的结果在纪元内单调不回头。
     */
    @Test
    void segmentsCoverTheEraAndSelectionIsMonotonic() {
        for (long seed = 1; seed <= 200; seed++) {
            for (EraInstance era : scheduler.roll(seed)) {
                List<EraScheduler.Segment> segments = era.segmentsOrFallback();
                assertTrue(segments.size() >= 1, "seed " + seed + " era " + era.eraIndex() + " has no segment");
                assertTrue(segments.size() <= 3, "seed " + seed + " era " + era.eraIndex() + " has too many segments");
                for (EraScheduler.Segment segment : segments) {
                    assertTrue(segment.share() > 0.0, "seed " + seed + " era " + era.eraIndex() + " zero share");
                }
                int lastIndex = 0;
                for (int day = era.startDay(); day <= era.endDay(); day++) {
                    int index = era.segmentIndexFor(day);
                    assertTrue(index >= lastIndex, "seed " + seed + " era " + era.eraIndex()
                            + " segment order must not go backwards at day " + day);
                    lastIndex = index;
                }
                assertEquals(0, era.segmentIndexFor(era.startDay()),
                        "seed " + seed + " era " + era.eraIndex() + " must start in its first segment");
            }
        }
    }

    /**
     * 纪元 11（二次探底·政策底）标准模式至少 4 天：要装下"9 月磨底 / 10 月再崩 ×2 / 11 月政策底"
     * 三段，末段还压着收官日。附录 A.1 要求 EraSchedulerTest 断言这一条。
     */
    @Test
    void eraElevenKeepsAtLeastFourDaysInStandardMode() {
        for (long seed = 1; seed <= 1000; seed++) {
            EraInstance era11 = scheduler.roll(seed, GameMode.STANDARD).get(10);
            int len = era11.endDay() - era11.startDay() + 1;
            assertTrue(len >= 4, "seed " + seed + " standard era 11 length " + len + " < 4");
            assertEquals(GameMode.STANDARD.totalDays(), era11.endDay(),
                    "seed " + seed + " era 11 must close the run");
        }
    }

    @Test
    void sameSeedRollsExactSameSchedule() {
        for (long seed : new long[]{SEED, 7L, 999L}) {
            List<EraInstance> first = scheduler.roll(seed);
            List<EraInstance> second = scheduler.roll(seed);
            assertEquals(first, second, "seed " + seed + " must roll identical schedules");
            for (int i = 0; i < 11; i++) {
                assertEquals(first.get(i).paramsJson(), second.get(i).paramsJson(),
                        "seed " + seed + " era " + (i + 1) + " paramsJson must be reproducible");
            }
        }
    }

    @Test
    void rolledSectorKeysAllBelongToStockDefs() {
        Set<String> knownSectors = StockDefs.ALL.stream()
                .map(StockDefs.StockDef::sector)
                .collect(Collectors.toSet());
        assertEquals(21, knownSectors.size());
        for (long seed = 1; seed <= 50; seed++) {
            for (EraInstance era : scheduler.roll(seed)) {
                for (EraScheduler.Segment segment : era.segmentsOrFallback()) {
                    for (String sector : segment.sectorCoefs().keySet()) {
                        assertTrue(knownSectors.contains(sector), "unknown sector key: " + sector);
                    }
                }
            }
        }
    }

    /** 贸易战熊市（纪元 7）板块系数一律非正：2018 年 28 个行业全跌，农业只在反制清单当天脉冲。 */
    @Test
    void tradeWarEraGivesNoSectorAPositiveCoefficient() {
        for (long seed = 1; seed <= 200; seed++) {
            EraInstance era7 = scheduler.roll(seed).get(6);
            assertEquals(EraCode.TRADE_WAR, era7.code());
            for (EraScheduler.Segment segment : era7.segmentsOrFallback()) {
                for (Map.Entry<String, Double> coef : segment.sectorCoefs().entrySet()) {
                    assertTrue(coef.getValue() <= 0.0, "seed " + seed + " trade-war sector " + coef.getKey()
                            + " got a positive coefficient " + coef.getValue());
                }
            }
        }
    }

    /**
     * 结构感保留：牛市纪元（1/2/6/8/9）的市场 μ 一律为正（整体偏牛），且结构牛（纪元 6/8/9）的
     * μ 上限低于纯牛市（纪元 1/2）——赛道涨幅仍主要来自板块系数，指数只是小涨。
     * （2026-12-04 起纪元 6/8/9 的 μ 已为保持整体偏牛而抬高，不再是真实口径的 +0.05%~+0.25%。）
     *
     * <p>断言写在<b>档案区间</b>上（不是本局掷出的值）：掷出的值是区间内的随机点，
     * 两个区间的样本点完全可能交叉，用它比大小会随机红。
     */
    @Test
    void bullErasStayPositiveAndStructuralOnesStayBelowThePureBulls() {
        double pureBullCap = 0.0;
        for (int index : new int[]{0, 1}) {
            for (EraDefs.SegmentDef segment : EraDefs.ALL.get(index).segments()) {
                assertTrue(segment.muMin() > 0.0, "era " + (index + 1) + " market mu must stay positive");
                pureBullCap = Math.max(pureBullCap, segment.muMax());
            }
        }
        for (int index : new int[]{5, 7, 8}) {
            for (EraDefs.SegmentDef segment : EraDefs.ALL.get(index).segments()) {
                assertTrue(segment.muMin() > 0.0 && segment.muMax() < pureBullCap,
                        "era " + (index + 1) + " market mu [" + segment.muMin() + ","
                                + segment.muMax() + "] must stay positive but below the pure bull eras "
                                + pureBullCap);
            }
        }
    }
}
