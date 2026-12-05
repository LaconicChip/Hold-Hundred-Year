package com.holdhundredyear.game.model.enums;

import lombok.Getter;

import java.util.Map;

/**
 * 全剧 11 个纪元（spec §4.3、附录 A.1），声明顺序即 eraIndex 顺序：ordinal + 1 == eraIndex。
 *
 * <p>这里只剩纪元的标识与显示名。纪元叙事文案（纪元切换通知的正文）在
 * <code>resources/content/era-narratives.txt</code>，读取入口是
 * {@link com.holdhundredyear.game.content.EraNarratives}。
 *
 * <p><b>2026-12-04 纪元重设计改名</b>：枚举常量按附录 A.1 换成真实历史口径
 * （BROKER_DANCE / LEVERAGE_BULL / CRASH / SECOND_DIP / CIRCUIT_BREAKER / PRETTY_FIFTY /
 * TRADE_WAR / NING_GROUP / AI_CLUSTER / SUMMER_CRASH / SECOND_DIP_POLICY_BOTTOM），
 * 分组名 @KEY 就是枚举名，era-narratives.txt 同步。
 * {@code user_era.era_code} 落的是枚举名，老存档里还是旧名字，所以读库一律走
 * {@link #of(String)}（含旧名映射），不要直接 {@code valueOf}。
 *
 * <p><b>2026-12-05 试过把显示名改成意象名（春汛/大潮/退潮…），已回滚</b>——用户要的是
 * 「像之前那样就挺好」，玄乎过头反而让玩家读不出这是什么行情。只改显示名、枚举常量一个没动。
 */
@Getter
public enum EraCode {

    // 显示名（2026-12-05 两轮调整后的定稿）：
    // <b>第一轮</b>：「券商起舞」「漂亮50」「宁组合」「AI抱团」是明牌——等于直接告诉玩家
    // 买券商/白马/新能源/科技就能赚。改成同样反映牛熊、但不点名板块的四字市场状态词。
    // <b>第二轮</b>：用户指出「成长接力」「抱团极致」这类自造词没有历史感，
    // 换成真实行情里当年的说法：赛道轮动（2021"赛道为王"）、天量成交（2020 两市成交破万亿成常态）、
    // 抱团瓦解（2021 年基金抱团瓦解的真实说法；原先叫"拥挤反噬"，用户反馈不好听）。
    // 定稿：牛市启动、杠杆疯牛、股灾降临、二次探底、熔断开局、价值重估、贸易战熊市、
    //      赛道轮动、天量成交、抱团瓦解、二次探底·政策底。
    // 试过更玄乎的意象名（春汛/大潮/退潮/滩涂/断流/独行/逆风/新芽/星火/燎原/余烬），
    // 用户反馈"太极乎了，读不出是什么行情"，已放弃。
    // 枚举常量名不变：user_era.era_code 落的是枚举名，老存档靠 EraCode.of 的旧名映射兜底。
    BROKER_DANCE("牛市启动"),
    LEVERAGE_BULL("杠杆疯牛"),
    CRASH("股灾降临"),
    SECOND_DIP("二次探底"),
    CIRCUIT_BREAKER("熔断开局"),
    PRETTY_FIFTY("价值重估"),
    TRADE_WAR("贸易战熊市"),
    NING_GROUP("赛道轮动"),
    AI_CLUSTER("天量成交"),
    SUMMER_CRASH("抱团瓦解"),
    SECOND_DIP_POLICY_BOTTOM("二次探底·政策底");

    /** 2026-12 改名前的旧枚举名 → 现名（老存档的 user_era.era_code 仍是旧名）。 */
    private static final Map<String, EraCode> LEGACY_NAMES = Map.of(
            "BULL_START", BROKER_DANCE,
            "EUPHORIA", LEVERAGE_BULL,
            "POST_CRASH", SECOND_DIP,
            "BLUE_CHIP", PRETTY_FIFTY,
            "NEW_ENERGY", NING_GROUP,
            "AI_BULL", AI_CLUSTER,
            "BLACK_JULY", SUMMER_CRASH,
            "REBALANCE", SECOND_DIP_POLICY_BOTTOM);

    private final String name;

    EraCode(String name) {
        this.name = name;
    }

    /**
     * 按库里的 era_code 字符串取纪元：先按现名解析，命中不了再查旧名映射
     * （2026-12 改名前建的存档仍是旧名）。两边都不认识才抛——那说明库里是脏数据，
     * 静默兜底成某个纪元只会让通知与盘面错位。
     */
    public static EraCode of(String code) {
        try {
            return valueOf(code);
        } catch (IllegalArgumentException e) {
            EraCode legacy = LEGACY_NAMES.get(code);
            if (legacy == null) {
                throw e;
            }
            return legacy;
        }
    }
}
