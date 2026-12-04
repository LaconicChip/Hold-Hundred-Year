package com.holdhundredyear.game.model.enums;

import lombok.Getter;

/**
 * 剧本日类型（spec §4.4 历史名场面、§6.5 打新）。声明顺序即 user_script_day 排期展示顺序。
 * 新股申购是机制不是名场面，留在倒数第二位；十月收官崩只落在最后一天，排在末尾。
 */
@Getter
public enum ScriptType {

    LIMIT_UP_ALL("千股涨停"),
    LIMIT_DOWN_ALL("千股跌停"),
    RESCUE("救市日"),
    CIRCUIT_BREAKER("熔断日"),
    SANCTION("制裁闪崩"),
    CRASH_WEEK("黑7月崩盘"),
    HOT_STREAK("妖股连板"),
    HALT_SWARM("停牌潮"),
    HUN_DAO("一字断魂刀"),
    IPO("新股申购"),
    AUTUMN_CRASH("十月收官崩");

    private final String name;

    ScriptType(String name) {
        this.name = name;
    }
}
