package com.holdhundredyear.game.model.enums;

import lombok.Getter;

/**
 * 剧本日类型（spec §4.4 历史名场面、§6.5 打新、附录 A.1 各纪元专属剧本日）。
 * 声明顺序即 user_script_day 排期展示顺序。
 *
 * <p><b>新枚举一律追加在末尾</b>（2026-12 纪元重设计）：ordinal 决定同日多剧本的处理顺序，
 * 插在中间会把老存档的同日展示顺序与随机消费顺序全部挪位。
 *
 * <p>{@link #AUTUMN_CRASH} 是 2026-12 之前的收官日（温和低开），现已停用——收官日改成
 * {@link #POLICY_BOTTOM}（政策底兑现，跳空高开）。枚举留着是为了老存档里已有的行仍能解析，
 * 新排期不再产生它。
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
    AUTUMN_CRASH("十月收官崩"),
    // ---- 以下为 2026-12 纪元重设计新增（附录 A.1），追加在末尾 ----
    BROKER_LIMIT_UP("券商集体涨停"),
    MARGIN_MILESTONE("两融破两万亿"),
    MASS_HALT("千股停牌"),
    CRASH_2("股灾2.0"),
    BABY_BOTTOM("婴儿底反弹"),
    CIRCUIT_SUSPENDED("熔断机制暂停"),
    MSCI_INCLUSION("MSCI纳入"),
    SMALL_CAP_FLASH("小票闪崩"),
    TARIFF_LANDED("关税落地"),
    RETALIATION_LIST("反制清单"),
    NING_KING_LIMIT_UP("宁王涨停"),
    CORE_ASSET_CRASH("核心资产崩盘"),
    LITHIUM_BOOM("盐湖提锂"),
    HUGE_VOLUME("天量成交"),
    STORAGE_SUPER_CYCLE("存储超级周期"),
    HUNDRED_YUAN_BOOM("百元股大爆发"),
    COMPUTE_OVERSUPPLY("算力过剩"),
    VIOLENT_REBOUND("暴力反弹"),
    MONTH_END_REBOUND("月末反弹"),
    OCTOBER_CRASH("十月再崩"),
    ETF_SUPPORT("ETF托市"),
    POLICY_BOTTOM("政策底兑现");

    private final String name;

    ScriptType(String name) {
        this.name = name;
    }
}
