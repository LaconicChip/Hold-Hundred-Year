package com.holdhundredyear.game.constants;

import com.holdhundredyear.event.EventSkeleton;
import com.holdhundredyear.event.EventSkeleton.ImpactPattern;
import com.holdhundredyear.event.EventSkeleton.Scope;
import com.holdhundredyear.event.EventSkeleton.Source;
import com.holdhundredyear.event.EventSkeleton.TargetSelector;
import com.holdhundredyear.event.EventSkeleton.Variant;
import com.holdhundredyear.game.content.EventCopy;
import com.holdhundredyear.game.model.enums.EraCode;

import java.util.List;
import java.util.Set;

/**
 * 事件骨架池（Phase 8.1，spec §7.3）：184 条骨架分四组——
 * fund- 个股公告/报道、policy- 宏观与板块政策、rumor- 持股偏置的传闻/内幕，
 * 以及 2026-11-14 新增的 bull-/macro- 牛市前夜与全局大事件（8 + 6 条）。
 * 当前 scope 分布：STOCK 105 / SECTOR 54 / MARKET 25。
 * 个股骨架用 ANY_STOCK 或 HOLDING_BIASED；SECTOR/MARKET 骨架 target 填 ANY_STOCK（流程不使用）。
 *
 * <p>bull- 前缀的 8 条只在 BROKER_DANCE（部分兼 LEVERAGE_BULL/SECOND_DIP/AI_CLUSTER）出现；
 * 每局第 1 天的第一次事件掷骰由 {@code EventFactory} 强制从该前缀里抽一条，
 * 保证牛市启动先有一条像样的重大利好。
 *
 * <p>本文件只写"结构"：作用域、来源、纪元、权重、目标选择器、冲击模式、幅度区间。
 * 标题与正文（以及证实/辟谣的追报文案）全部在 <code>resources/content/event-copy.txt</code>
 * 里按骨架编号取，改措辞不再动 Java，见 {@link EventCopy}。
 *
 * <p>真伪概率按来源带状取基准：AUTHORITY=1.0、MEDIA=0.80、RUMOR=0.45、INSIDER=0.70；
 * tickRange 由模式推导：SLOW_DRIFT [10,31]、BUY_RUMOR [10,21]、其余 [1,1]——
 * 均由 {@code sk} 工厂统一下发，避免逐条手写走样。
 */
public final class EventSkeletons {

    public static final List<EventSkeleton> ALL = List.of(
            // ================= 池① fund- ：35 条个股事件 =================
            // ---- AUTHORITY×20（truthProb=1.0，无 followup）----
            sk("fund-earnings-preinc-good", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.08),
            sk("fund-earnings-preinc-bad", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("fund-turnaround", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.05, 0.12),
            sk("fund-facechange", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("fund-holder-reduce", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.08, -0.03),
            sk("fund-holder-buy", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.05, 0.12),
            sk("fund-high-transfer", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.03, 0.08),
            sk("fund-lockup-release", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.08, -0.03),
            sk("fund-private-placement", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.08),
            sk("fund-esop", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.05, 0.12),
            sk("fund-investigate", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.CHAIN, -0.09, -0.05),
            sk("fund-goodwill-impairment", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("fund-audit-bad", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.08, -0.03),
            sk("fund-big-order", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.08),
            sk("fund-dividend", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.08),
            sk("fund-st-hat", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("fund-st-unhat", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.05, 0.12),
            sk("fund-contract-terminated", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.CHAIN, -0.09, -0.05),
            sk("fund-lawsuit", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.08, -0.03),
            sk("fund-pledge-crisis", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.CHAIN, -0.09, -0.05),
            // ---- MEDIA×15（truthProb=0.80，每条 2~3 条中立 followup）----
            sk("fund-price-up", Scope.STOCK, Source.MEDIA,
                    3, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.05, 0.12),
            sk("fund-price-down", Scope.STOCK, Source.MEDIA,
                    3, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, -0.12, -0.05),
            sk("fund-chip-tapeout", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.03, 0.08),
            sk("fund-chip-fail", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.08, -0.03),
            sk("fund-drug-clinical", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.03, 0.08),
            sk("fund-entity-list", Scope.STOCK, Source.MEDIA,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.CHAIN, -0.09, -0.05),
            sk("fund-hotspot-reply", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.03, 0.08),
            sk("fund-rename-tech", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.03, 0.08),
            sk("fund-dragon-list", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.08),
            sk("fund-index-include", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.08),
            sk("fund-broker-cover", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.05, 0.12),
            sk("fund-cross-acquire", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.03, 0.08),
            sk("fund-safety-accident", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.08, -0.03),
            sk("fund-epa-penalty", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("fund-exec-resign", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.08, -0.03),
            // ================= 池② policy- ：20 条宏观与板块政策 =================
            // ---- MARKET×6（AUTHORITY，无 followup，target=ANY_STOCK 流程不使用）----
            sk("policy-rrr-cut", Scope.MARKET, Source.AUTHORITY,
                    3, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.02, 0.05),
            sk("policy-stamp-tax-cut", Scope.MARKET, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.02, 0.05),
            sk("policy-ipo-tighten", Scope.MARKET, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, 0.02, 0.05),
            sk("policy-national-team", Scope.MARKET, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.02, 0.06),
            sk("policy-fed-hike", Scope.MARKET, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.06, -0.02),
            sk("policy-us-crash", Scope.MARKET, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.05, -0.02),
            // ---- SECTOR×14（AUTHORITY，无 followup；板块变体 sector 精确匹配 StockDefs.ALL_SECTORS）----
            sk("policy-crackdown", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.07, -0.03),
            sk("policy-drug-tender", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.07, -0.03),
            sk("policy-carbon-subsidy", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.04, 0.10),
            sk("policy-property-ease", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.07),
            sk("policy-pig-up", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.04, 0.10),
            sk("policy-lithium-price-war", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.07, -0.03),
            sk("policy-liquor-price-up", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.04, 0.10),
            sk("policy-crackdown-chip", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.TRADE_WAR),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.07, -0.03),
            sk("policy-ai-windfall", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.AI_CLUSTER),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.04, 0.10),
            sk("policy-new-energy-windfall", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.NING_GROUP),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.04, 0.10),
            sk("policy-lowalt-windfall", Scope.SECTOR, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.07),
            sk("policy-robot-windfall", Scope.SECTOR, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.07),
            sk("policy-sector-rectify", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.07, -0.03),
            sk("policy-trade-tariff", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.TRADE_WAR),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.CHAIN, -0.09, -0.04),
            // ---- 历史名场面补充×17（spec §4.4/§7.3：真实事件化用，按板块/大盘归档）----
            sk("policy-soe-valuation", Scope.SECTOR, Source.AUTHORITY,
                    Set.of(EraCode.AI_CLUSTER, EraCode.SECOND_DIP_POLICY_BOTTOM),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.04, 0.09),
            sk("policy-double-reduction", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.NING_GROUP),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.12, -0.06),
            sk("policy-plasticizer-liquor", Scope.SECTOR, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.09, -0.04),
            sk("policy-scallop-migration", Scope.SECTOR, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.10, -0.05),
            sk("policy-chip-shortage", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.NING_GROUP),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.05, 0.12),
            sk("policy-polysilicon-squeeze", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.AI_CLUSTER),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.06, 0.12),
            sk("policy-guzi-ip-boom", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.SECOND_DIP_POLICY_BOTTOM),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.05, 0.10),
            sk("policy-rare-earth-control", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.TRADE_WAR),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.04, 0.09),
            sk("policy-insurance-rate-cut", Scope.SECTOR, Source.AUTHORITY,
                    Set.of(EraCode.AI_CLUSTER, EraCode.SECOND_DIP_POLICY_BOTTOM),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.07, -0.03),
            sk("policy-appliance-trade-in", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.SECOND_DIP_POLICY_BOTTOM),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.07),
            sk("policy-express-price-war", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.NING_GROUP),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, -0.10, -0.04),
            sk("policy-air-route-halt", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.PRETTY_FIFTY),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.11, -0.05),
            sk("policy-ship-order-full", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.SECOND_DIP_POLICY_BOTTOM),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.04, 0.10),
            sk("policy-compute-voucher", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.AI_CLUSTER),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.05, 0.12),
            sk("policy-satellite-network", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.NING_GROUP),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.05, 0.10),
            sk("policy-broker-merger", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.SECOND_DIP_POLICY_BOTTOM),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.05, 0.10),
            // 大盘：化用 2024 年 9 月末的政策组合拳（与 §4.4 千股涨停日同一条叙事线）
            sk("policy-bazooka-924", Scope.MARKET, Source.AUTHORITY,
                    Set.of(EraCode.AI_CLUSTER, EraCode.SECOND_DIP_POLICY_BOTTOM),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.06),
            // ================= 池③ rumor- ：20 条持股偏置传闻/内幕 =================
            // ---- RUMOR×15（truthProb=0.45，全部 HOLDING_BIASED）----
            sk("rumor-restructure", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.05, 0.12),
            sk("rumor-backdoor", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.05, 0.12),
            sk("rumor-chief-leak", Scope.STOCK, Source.RUMOR,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.NEWS_FLIP, 0.06, 0.10),
            sk("rumor-bigv-call", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.SPIKE_FADE, 0.04, 0.09),
            sk("rumor-teacher-hitting", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.SPIKE_FADE, 0.05, 0.10),
            sk("rumor-private-placement", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.05, 0.12),
            sk("rumor-halt-check", Scope.STOCK, Source.RUMOR,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.NEWS_FLIP, 0.06, 0.10),
            sk("rumor-buyback", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.04, 0.09),
            sk("rumor-big-contract", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.05, 0.12),
            sk("rumor-exec-resign", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.OVERSHOOT_REVERT, -0.10, -0.04),
            sk("rumor-cross-acquire", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.SPIKE_FADE, 0.04, 0.09),
            sk("rumor-tech-breakthrough", Scope.STOCK, Source.RUMOR,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.NEWS_FLIP, 0.06, 0.10),
            sk("rumor-policy-leak", Scope.SECTOR, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.05, 0.10),
            sk("rumor-main-force", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.04, 0.09),
            sk("rumor-triple-limit", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.SPIKE_FADE, 0.05, 0.10),
            // ---- INSIDER×5（truthProb=0.70，全部 HOLDING_BIASED）----
            sk("rumor-insider-order", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.06, 0.12),
            sk("rumor-insider-restructure", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.06, 0.12),
            sk("rumor-insider-earnings", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.NEWS_FLIP, 0.06, 0.10),
            sk("rumor-insider-investigation", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.NEWS_FLIP, 0.08, 0.12),
            sk("rumor-insider-halt", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.06, 0.12),

            // ================= 增补池（2026-10-16）：把"翻来覆去就那几条"补厚 =================
            // 玩家反馈事件太少、人机感太重。这里补的是**盘面真会发生**的事：举牌、重组、
            // 中标、降价战、审计非标、实控人被留置、供给侧、国产替代、做空报告……
            // 板块专属措辞走 sector: 变体（只有 SECTOR 骨架能用），纪元限定的用 eras 圈住。
            // ---- 个股公告（AUTHORITY，无追报）----
            sk("fund-buyout-stake", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.05, 0.11),
            sk("fund-restructure-plan", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.04, 0.09),
            sk("fund-order-bigwin", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.07),
            sk("fund-product-pricecut", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("fund-audit-qualified", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.CHAIN, -0.09, -0.05),
            sk("fund-controller-detained", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.CHAIN, -0.10, -0.06),
            sk("fund-capex-gigaproject", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.024, 0.054),
            sk("fund-buyback-fade", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.07, -0.03),
            // ---- 宏观与板块政策 ----
            sk("policy-subsidy-industry", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.024, 0.06),
            sk("policy-export-curb", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.09, -0.04),
            sk("policy-standard-new", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.03, 0.07),
            sk("policy-env-stopprod", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("policy-rate-cut", Scope.MARKET, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.06),
            sk("policy-stimulus-package", Scope.MARKET, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.024, 0.048),
            sk("policy-supply-reform", Scope.SECTOR, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.024, 0.06),
            sk("policy-local-replace-chip", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.TRADE_WAR),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.03, 0.072),
            // ---- 传闻 / 内幕 / 报道 ----
            sk("rumor-state-stake", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.036, 0.072),
            sk("rumor-index-add", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.024, 0.048),
            sk("rumor-hot-product", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.SPIKE_FADE, 0.05, 0.11),
            sk("rumor-sector-pricehike", Scope.SECTOR, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.SLOW_DRIFT, 0.024, 0.054),
            sk("rumor-tender-offer", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.NEWS_FLIP, 0.07, 0.12),
            sk("rumor-short-report", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.INSTANT, -0.09, -0.04),
            sk("fund-north-stake", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.BUY_RUMOR, 0.024, 0.054),
            sk("fund-staff-holding", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.BUY_RUMOR, 0.03, 0.06),

            // ================= 第二批增补（2026-10-16）：116 → 160 =================
            // 上一批补的是"事件类型"，这一批补的是**同一类型里的不同剧情**：分红可以慷慨也可以
            // 突然停发，出海可以拿单也可以被取消，涨价可以自己喊也可以被行业自律托着。
            // 玩家说"人机感重"，根子在事件翻来覆去就那几种剧情，不在文案字数。
            // ---- 个股公告（AUTHORITY，无追报）----
            sk("fund-dividend-special", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.07),
            sk("fund-dividend-suspend", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.07, -0.03),
            sk("fund-incentive-lapse", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.06, -0.02),
            sk("fund-buyback-progress", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.012, 0.03),
            sk("fund-tender-lost", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.07, -0.03),
            sk("fund-capex-cut", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.06, -0.02),
            sk("fund-overseas-win", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.024, 0.06),
            sk("fund-overseas-block", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.09, -0.04),
            sk("fund-license-new", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.03, 0.08),
            sk("fund-license-lost", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.CHAIN, -0.10, -0.05),
            sk("fund-price-hike-announce", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.024, 0.06),
            sk("fund-supply-shortage", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("fund-ar-bloat", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("fund-cash-flow-good", Scope.STOCK, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.018, 0.048),
            // ---- 个股报道（MEDIA，有证实/辟谣追报）----
            sk("fund-media-praise", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.BUY_RUMOR, 0.024, 0.06),
            sk("fund-media-doubt", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            // ---- 宏观与板块政策（SECTOR 用 sector: 变体点名行业）----
            // MEDIA 而非 AUTHORITY：反内卷会议在现实中就是"小作文先行、官方后确认"，
            // 而且它的文案带了证实/辟谣追报，AUTHORITY 骨架是不允许有追报的。
            sk("policy-anti-involution", Scope.SECTOR, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.024, 0.06),
            sk("policy-price-floor", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.03, 0.07),
            sk("policy-consumer-voucher", Scope.MARKET, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.02, 0.05),
            sk("policy-housing-relax", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.03, 0.072),
            sk("policy-medical-procure", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.024, 0.06),
            sk("policy-military-budget", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.TRADE_WAR, EraCode.SECOND_DIP_POLICY_BOTTOM),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.024, 0.054),
            sk("policy-grain-support", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.06),
            sk("policy-tariff-truce", Scope.MARKET, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.04, 0.08),
            sk("policy-tariff-sudden", Scope.MARKET, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.09, -0.04),
            sk("policy-rail-invest", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.018, 0.042),
            sk("policy-datacenter-energy", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, -0.06, -0.02),
            sk("policy-export-rebate-cut", Scope.SECTOR, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("policy-insurance-equity", Scope.MARKET, Source.AUTHORITY,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.018, 0.036),
            sk("policy-ai-action", Scope.MARKET, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.024, 0.048),
            // ---- 传闻 / 内幕 ----
            sk("rumor-merger-soe", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.036, 0.072),
            sk("rumor-foreign-buy", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.NEWS_FLIP, 0.07, 0.12),
            sk("rumor-price-cartel", Scope.SECTOR, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.SLOW_DRIFT, 0.024, 0.054),
            sk("rumor-order-leak", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.03, 0.06),
            sk("rumor-tech-ban", Scope.STOCK, Source.RUMOR,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.INSTANT, -0.09, -0.04),
            sk("rumor-exec-relative-buy", Scope.STOCK, Source.INSIDER,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.024, 0.054),
            sk("rumor-halt-restructure", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.BUY_RUMOR, 0.042, 0.078),
            sk("rumor-industry-bailout", Scope.SECTOR, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.SLOW_DRIFT, 0.018, 0.048),
            sk("rumor-short-squeeze", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.SPIKE_FADE, 0.05, 0.11),
            sk("rumor-index-exclude", Scope.STOCK, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("rumor-policy-tighten", Scope.SECTOR, Source.RUMOR,
                    2, TargetSelector.HOLDING_BIASED, ImpactPattern.INSTANT, -0.08, -0.03),
            sk("rumor-state-rescue", Scope.STOCK, Source.INSIDER,
                    1, TargetSelector.HOLDING_BIASED, ImpactPattern.OVERSHOOT_REVERT, 0.05, 0.10),
            sk("rumor-ipo-restart", Scope.MARKET, Source.MEDIA,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.018, 0.036),
            sk("rumor-rating-cut", Scope.STOCK, Source.MEDIA,
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.07, -0.03),

            // ================= 第三批增补（2026-11-14）：牛市前夜、个股与全局大事件 =================
            // 牛市前夜 8 条只在 BROKER_DANCE（部分兼 LEVERAGE_BULL/SECOND_DIP/AI_CLUSTER）出现；
            // 第 1 天第一次事件掷骰由 EventFactory 强制从 bull- 前缀里抽一条，
            // 其余时候它们仍按权重参与正常抽取。
            sk("bull-capital-market-reform", Scope.MARKET, Source.AUTHORITY, Set.of(EraCode.BROKER_DANCE),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.02, 0.04),
            sk("bull-pension-inflow", Scope.MARKET, Source.AUTHORITY,
                    Set.of(EraCode.BROKER_DANCE, EraCode.LEVERAGE_BULL),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.018, 0.035),
            sk("bull-hk-connect-expand", Scope.MARKET, Source.AUTHORITY, Set.of(EraCode.BROKER_DANCE),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.015, 0.035),
            sk("bull-broker-merger-wave", Scope.SECTOR, Source.AUTHORITY, Set.of(EraCode.BROKER_DANCE),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.04, 0.09),
            sk("bull-local-debt-swap", Scope.MARKET, Source.AUTHORITY,
                    Set.of(EraCode.BROKER_DANCE, EraCode.SECOND_DIP),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.015, 0.035),
            sk("bull-consumption-boost", Scope.MARKET, Source.AUTHORITY,
                    Set.of(EraCode.BROKER_DANCE, EraCode.SECOND_DIP_POLICY_BOTTOM),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.015, 0.035),
            sk("bull-tech-fund-iii", Scope.SECTOR, Source.AUTHORITY,
                    Set.of(EraCode.BROKER_DANCE, EraCode.LEVERAGE_BULL, EraCode.AI_CLUSTER),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.03, 0.08),
            sk("bull-margin-record", Scope.MARKET, Source.MEDIA,
                    Set.of(EraCode.BROKER_DANCE, EraCode.LEVERAGE_BULL),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.BUY_RUMOR, 0.015, 0.035),

            // 个股：7 条正向 + 3 条风险，避免整批都往同一个方向推；每条权重 1，不抢老骨架的戏
            sk("fund-buyback-cancel", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.07),
            sk("fund-shareholder-return", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.02, 0.05),
            sk("fund-capacity-delay", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.07, -0.03),
            sk("fund-product-certification", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.03, 0.08),
            sk("fund-major-customer-win", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.03, 0.07),
            sk("fund-split-withdraw", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.07, -0.03),
            sk("fund-debt-restructure", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.04, 0.10),
            sk("fund-pledge-renew", Scope.STOCK, Source.AUTHORITY,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.06, -0.02),
            sk("fund-order-backlog", Scope.STOCK, Source.MEDIA,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SLOW_DRIFT, 0.02, 0.05),
            sk("fund-short-squeeze", Scope.STOCK, Source.MEDIA,
                    1, TargetSelector.ANY_STOCK, ImpactPattern.SPIKE_FADE, 0.03, 0.08),

            // 全局：按纪元落到该发生的时候，避免在牛市里砸科技、在股灾里放降息
            sk("macro-fed-cut", Scope.MARKET, Source.AUTHORITY,
                    Set.of(EraCode.BROKER_DANCE, EraCode.SECOND_DIP, EraCode.PRETTY_FIFTY,
                            EraCode.NING_GROUP, EraCode.AI_CLUSTER, EraCode.SECOND_DIP_POLICY_BOTTOM),
                    1, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.015, 0.035),
            sk("macro-rmb-depreciation", Scope.MARKET, Source.AUTHORITY,
                    Set.of(EraCode.CRASH, EraCode.TRADE_WAR, EraCode.SUMMER_CRASH),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.05, -0.02),
            sk("macro-oil-spike", Scope.SECTOR, Source.AUTHORITY,
                    Set.of(EraCode.TRADE_WAR, EraCode.SUMMER_CRASH, EraCode.SECOND_DIP_POLICY_BOTTOM),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, 0.04, 0.09),
            sk("macro-geopolitical-conflict", Scope.MARKET, Source.AUTHORITY,
                    Set.of(EraCode.CRASH, EraCode.TRADE_WAR, EraCode.SUMMER_CRASH),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.08, -0.04),
            sk("macro-global-tech-selloff", Scope.SECTOR, Source.AUTHORITY,
                    Set.of(EraCode.CRASH, EraCode.TRADE_WAR, EraCode.SUMMER_CRASH),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.INSTANT, -0.10, -0.05),
            sk("macro-delisting-rules", Scope.MARKET, Source.AUTHORITY,
                    Set.of(EraCode.TRADE_WAR, EraCode.SECOND_DIP_POLICY_BOTTOM),
                    2, TargetSelector.ANY_STOCK, ImpactPattern.OVERSHOOT_REVERT, -0.06, -0.03)
    );

    private EventSkeletons() {
    }

    /** 骨架工厂：文案按编号从 event-copy.txt 取；truthProb 与 tickRange 由来源/模式推导。 */
    private static EventSkeleton sk(String code, Scope scope, Source source, double weight,
                                    TargetSelector target, ImpactPattern pattern,
                                    double lo, double hi) {
        return sk(code, scope, source, Set.of(), weight, target, pattern, lo, hi);
    }

    /** 骨架工厂（带纪元）：eras 非空限定可用纪元。 */
    private static EventSkeleton sk(String code, Scope scope, Source source, Set<EraCode> eras, double weight,
                                    TargetSelector target, ImpactPattern pattern,
                                    double lo, double hi) {
        EventCopy.Pools copy = EventCopy.of(code);
        double truthProb = switch (source) {
            case AUTHORITY -> 1.0;
            case MEDIA -> 0.80;
            case RUMOR -> 0.45;
            case INSIDER -> 0.70;
            default -> throw new IllegalArgumentException("unsupported source in skeletons: " + source);
        };
        int[] ticks = switch (pattern) {
            case SLOW_DRIFT -> new int[]{10, 31};
            case BUY_RUMOR -> new int[]{10, 21};
            default -> new int[]{1, 1};
        };
        List<Variant> variants = copy.items().stream()
                .map((item) -> new Variant(item.sector(), item.title(), item.text()))
                .toList();
        return new EventSkeleton(code, scope, source, eras, weight, target, pattern,
                new double[]{lo, hi}, ticks, truthProb, variants, copy.followups());
    }
}
