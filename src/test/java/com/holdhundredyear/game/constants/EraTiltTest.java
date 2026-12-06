package com.holdhundredyear.game.constants;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 纪元结构性倾斜与"纪元点名板块"的仲裁关系（2026-12-06）。
 *
 * <p>回归背景：二八分化与机构抱团按 β 划大盘/小票，纪元主题按板块点名。券商 β=1.45，
 * 于是"券商起舞"这个纪元一边把券商列为领涨板块（+0.0008~0.0018），一边吃二八分化的
 * −0.25%/天（≈ −0.000347/跳），净效应把主角压成负数——玩家读到的就是"主题股不跟纪元"。
 * 规则：倾斜与本源（纪元系数）反向时丢掉倾斜，同向保留（拥挤度与反噬本就是冲着 TMT 来的）。
 */
class EraTiltTest {

    /** 二八分化的小票惩罚，每跳口径（-0.25% / 7.2）。 */
    private static final double SMALL_PENALTY = -0.25 / 100.0 / EraDefs.DAILY_TO_ARCHIVE;
    /** 二八分化的大盘奖励，每跳口径。 */
    private static final double BIG_BONUS = 0.25 / 100.0 / EraDefs.DAILY_TO_ARCHIVE;

    private static StockDefs.StockDef bySector(String sector) {
        return StockDefs.ALL.stream().filter((d) -> d.sector().equals(sector)).findFirst().orElseThrow();
    }

    @Test
    void eraOneBrokersAreHighBetaButTheEraNamesThemAsLeaders() {
        // 前提：券商确实是高 β（否则这条回归根本不成立）
        StockDefs.StockDef broker = bySector("券商");
        assertTrue(broker.beta() >= EraTilt.SMALL_BETA_MIN,
                "broker beta must sit in the 小票 band for this rule to matter: " + broker.beta());
        assertTrue(rawTiltOfEra(1, broker, 0.5) < 0, "raw tilt penalises high-beta brokers");
    }

    @Test
    void namedSectorWithOppositeSignLosesTheTilt() {
        StockDefs.StockDef broker = bySector("券商");
        Map<String, Double> coefs = new LinkedHashMap<>();
        coefs.put("券商", 0.0012);
        assertEquals(0.0, EraTilt.extraDrift(1, 0.5, broker, 0.6, coefs), 0.0,
                "era 1 names brokers as leaders: the beta penalty must not cancel the era theme");
    }

    @Test
    void namedSectorWithSameSignKeepsTheTilt() {
        StockDefs.StockDef chip = bySector("半导体");
        Map<String, Double> coefs = new LinkedHashMap<>();
        coefs.put("半导体", -0.0004);
        assertEquals(SMALL_PENALTY, EraTilt.extraDrift(1, 0.5, chip, 0.6, coefs), 1e-12,
                "era 1 also names semis as laggards: same direction, tilt stays");
    }

    @Test
    void unnamedSectorsStillFollowTheBetaSplit() {
        StockDefs.StockDef liquor = bySector("白酒");
        assertTrue(liquor.beta() < EraTilt.BIG_BETA_MAX, "liquor sits in the 大盘 band: " + liquor.beta());
        Map<String, Double> coefs = new LinkedHashMap<>();
        coefs.put("券商", 0.0012);
        assertEquals(BIG_BONUS, EraTilt.extraDrift(1, 0.5, liquor, 0.6, coefs), 1e-12,
                "low-beta stocks outside the named set keep the 二八分化 bonus");
    }

    @Test
    void crowdingAndBacklashSurviveBecauseTheyAgreeWithTheEra() {
        StockDefs.StockDef tmt = bySector("算力");
        Map<String, Double> positive = new LinkedHashMap<>();
        positive.put("算力", 0.0016);
        assertNotEquals(0.0, EraTilt.extraDrift(9, 1.0, tmt, 0.8, positive),
                "era 9 crowding is meant to make TMT even hotter: same direction must survive");
        Map<String, Double> negative = new LinkedHashMap<>();
        negative.put("算力", -0.0020);
        assertNotEquals(0.0, EraTilt.extraDrift(10, 0.5, tmt, 0.8, negative),
                "era 10 backlash targets TMT too: same direction must survive");
    }

    @Test
    void clusterEraDoesNotFightItsOwnNamedSectors() {
        StockDefs.StockDef highBeta = bySector("半导体");
        Map<String, Double> coefs = new LinkedHashMap<>();
        coefs.put("半导体", 0.0010);
        assertEquals(0.0, EraTilt.extraDrift(6, 0.8, highBeta, 0.5, coefs), 0.0,
                "if an era nominates a high-beta sector as its leader, 抱团 must not subtract from it");
    }

    @Test
    void nullCoefsFallBackToTheRawTilt() {
        StockDefs.StockDef broker = bySector("券商");
        assertEquals(SMALL_PENALTY, EraTilt.extraDrift(1, 0.5, broker, 0.6, null), 1e-12,
                "老数据/单段回退没有系数时保持旧行为");
        assertEquals(SMALL_PENALTY, EraTilt.extraDrift(1, 0.5, broker, 0.6, Map.of()), 1e-12,
                "空系数表等同没有点名");
    }

    private static double rawTiltOfEra(int eraIndex, StockDefs.StockDef def, double progress) {
        return EraTilt.rawTilt(eraIndex, progress, def, 0.6);
    }
}
