package com.holdhundredyear.game.content;


import com.holdhundredyear.game.content.ContentCatalog;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 股吧弹幕文案池（spec §7.3）：9 个全局类别池 + 21 个板块池。
 *
 * <p>文案本体在 <code>resources/content/danmu.txt</code>，这里只是一层带类型的读取入口——
 * 加段子、改措辞改那个文本文件即可，不必动 Java。板块名必须与 {@link com.holdhundredyear.game.constants.StockDefs} 的
 * sector 字段一一对应（由 DanmuTextsTest/StockPersonasTest 校验）。
 *
 * <p>三级混抽（个股专属 → 板块 → 全局）在 {@code DanmuService}；个股专属池见
 * {@link StockPersonas}。全部文案纯中文、无 emoji。
 */
public final class DanmuTexts {

    private static final String FILE = "danmu";
    private static final String SECTOR_PREFIX = "SECTOR:";
    private static final String ERA_TONE_PREFIX = "ERA_TONE:";

    /** 指数大跌（日内跌幅 ≤ -2%）。 */
    public static final List<String> INDEX_DROP = ContentCatalog.require(FILE, "INDEX_DROP");
    /** 指数大涨（日内涨幅 ≥ +2%）。 */
    public static final List<String> INDEX_RISE = ContentCatalog.require(FILE, "INDEX_RISE");
    /** 涨停封板（sealed=UP）。 */
    public static final List<String> LIMIT_UP = ContentCatalog.require(FILE, "LIMIT_UP");
    /** 跌停封板（sealed=DOWN）。 */
    public static final List<String> LIMIT_DOWN = ContentCatalog.require(FILE, "LIMIT_DOWN");
    /** 急拉（|涨跌幅| > 5% 且为正）。 */
    public static final List<String> RALLY = ContentCatalog.require(FILE, "RALLY");
    /** 跳水（|涨跌幅| > 5% 且为负）。 */
    public static final List<String> DIVE = ContentCatalog.require(FILE, "DIVE");
    /** 次级急拉（3%~5%）。 */
    public static final List<String> RALLY_MINOR = ContentCatalog.require(FILE, "RALLY_MINOR");
    /** 次级跳水（3%~5%）。 */
    public static final List<String> DIVE_MINOR = ContentCatalog.require(FILE, "DIVE_MINOR");
    /** 横盘冷门（全部活跃股 |涨跌幅| < 1%）。 */
    public static final List<String> FLAT = ContentCatalog.require(FILE, "FLAT");
    /**
     * 日常闲聊（2026-10-20 新增，250+ 条）：不与涨跌挂钩的碎碎念。
     *
     * <p>这是"每时每刻都有人在聊"的那部分：玩家打开任意一只票的股吧，看到的绝大多数帖子
     * 应该是这种话（这票明天怎么看、主力在干嘛、我是不是该割了），而不是清一色的涨跌播报。
     */
    public static final List<String> CHATTER = ContentCatalog.require(FILE, "CHATTER");

    /** 利好事件落地时的跟读（{title} 槽位填事件标题，2026-10-25）。 */
    public static final List<String> EVENT_GOOD = ContentCatalog.require(FILE, "EVENT_GOOD");
    /** 利空事件落地时的跟读（{title} 槽位填事件标题，2026-10-25）。 */
    public static final List<String> EVENT_BAD = ContentCatalog.require(FILE, "EVENT_BAD");

    // ------------------------------------------------------------------
    // 情绪池（2026-12-05，spec 附录 A.4）：由 DanmuService 的情绪状态机按该票
    // 近期涨跌累积出的情绪抽。六个状态各一个池，闲聊时按情绪加权混抽。
    // ------------------------------------------------------------------

    /** 恐慌：连跌 / 跌停 / 大跳水之后。 */
    public static final List<String> EMO_PANIC = ContentCatalog.require(FILE, "EMO_PANIC");
    /** 贪婪：连涨 / 涨停 / 急拉之后。 */
    public static final List<String> EMO_GREED = ContentCatalog.require(FILE, "EMO_GREED");
    /** 愤怒：亏钱之后的骂街。 */
    public static final List<String> EMO_ANGER = ContentCatalog.require(FILE, "EMO_ANGER");
    /** 自嘲 / 反讽：韭菜自黑。 */
    public static final List<String> EMO_IRONY = ContentCatalog.require(FILE, "EMO_IRONY");
    /** 喊单 / 立贴为证。 */
    public static final List<String> EMO_CALL = ContentCatalog.require(FILE, "EMO_CALL");
    /** 归因外盘：美股、汇率、北向。 */
    public static final List<String> EMO_EXTERNAL = ContentCatalog.require(FILE, "EMO_EXTERNAL");

    // ------------------------------------------------------------------
    // 场景池：由其他服务主动调 pushScene 触发（不是随机流碰巧聊到）
    // ------------------------------------------------------------------

    /** 连板（limitUpStreak ≥ 2）：旺旺队。 */
    public static final List<String> SCENE_STREAK = ContentCatalog.require(FILE, "SCENE_STREAK");
    /** 强平 / 爆仓：天台梗。 */
    public static final List<String> SCENE_BLOWUP = ContentCatalog.require(FILE, "SCENE_BLOWUP");
    /** 打新中签 / 上市。 */
    public static final List<String> SCENE_IPO = ContentCatalog.require(FILE, "SCENE_IPO");
    /** NPC 喊单后跟单。 */
    public static final List<String> SCENE_NPC_FOLLOW = ContentCatalog.require(FILE, "SCENE_NPC_FOLLOW");
    /** NPC 喊单后反向操作。 */
    public static final List<String> SCENE_NPC_REVERSE = ContentCatalog.require(FILE, "SCENE_NPC_REVERSE");
    /** 主力剧本启动：传闻。 */
    public static final List<String> SCENE_SCRIPT = ContentCatalog.require(FILE, "SCENE_SCRIPT");

    // ------------------------------------------------------------------
    // 时段池：按 tick 位置混入闲聊（早盘 / 盘中 / 尾盘）
    // ------------------------------------------------------------------

    /** 早盘（tick < 15）。 */
    public static final List<String> TIME_OPEN = ContentCatalog.require(FILE, "TIME_OPEN");
    /** 盘中（15 ≤ tick < 75）。 */
    public static final List<String> TIME_MID = ContentCatalog.require(FILE, "TIME_MID");
    /** 尾盘（tick ≥ 75）。 */
    public static final List<String> TIME_CLOSE = ContentCatalog.require(FILE, "TIME_CLOSE");

    /** 纪元基调池：eraIndex（1~11）-> 该纪元的股吧口吻。 */
    public static final Map<Integer, List<String>> ERA_TONE = eraTone();

    /** 全局类别池：类别名 -> 弹幕池，就是上面这些常量的汇总视图（供计数与遍历）。 */
    static final Map<String, List<String>> GLOBAL_POOLS = globalPools();

    /** 板块池：key 为板块名（与 StockDefs.sector 同集合），value 为该板块的股吧口吻短评。 */
    public static final Map<String, List<String>> SECTOR_FLAVOR = sectorFlavor();

    /** 全部全局类别的文案合计（供测试统计总量）。 */
    public static int totalCount() {
        int total = 0;
        for (List<String> pool : GLOBAL_POOLS.values()) {
            total += pool.size();
        }
        return total;
    }

    private DanmuTexts() {
    }

    /** 按板块取池子，未知板块回退全局横盘池（绝不返回空，调用方直接抽）。 */
    public static List<String> sectorPool(String sector) {
        List<String> pool = SECTOR_FLAVOR.get(sector);
        return pool != null && !pool.isEmpty() ? pool : FLAT;
    }

    private static Map<String, List<String>> globalPools() {
        Map<String, List<String>> byCategory = new LinkedHashMap<>();
        byCategory.put("INDEX_DROP", INDEX_DROP);
        byCategory.put("INDEX_RISE", INDEX_RISE);
        byCategory.put("LIMIT_UP", LIMIT_UP);
        byCategory.put("LIMIT_DOWN", LIMIT_DOWN);
        byCategory.put("RALLY", RALLY);
        byCategory.put("DIVE", DIVE);
        byCategory.put("RALLY_MINOR", RALLY_MINOR);
        byCategory.put("DIVE_MINOR", DIVE_MINOR);
        byCategory.put("FLAT", FLAT);
        byCategory.put("CHATTER", CHATTER);
        byCategory.put("EVENT_GOOD", EVENT_GOOD);
        byCategory.put("EVENT_BAD", EVENT_BAD);
        byCategory.put("EMO_PANIC", EMO_PANIC);
        byCategory.put("EMO_GREED", EMO_GREED);
        byCategory.put("EMO_ANGER", EMO_ANGER);
        byCategory.put("EMO_IRONY", EMO_IRONY);
        byCategory.put("EMO_CALL", EMO_CALL);
        byCategory.put("EMO_EXTERNAL", EMO_EXTERNAL);
        byCategory.put("SCENE_STREAK", SCENE_STREAK);
        byCategory.put("SCENE_BLOWUP", SCENE_BLOWUP);
        byCategory.put("SCENE_IPO", SCENE_IPO);
        byCategory.put("SCENE_NPC_FOLLOW", SCENE_NPC_FOLLOW);
        byCategory.put("SCENE_NPC_REVERSE", SCENE_NPC_REVERSE);
        byCategory.put("SCENE_SCRIPT", SCENE_SCRIPT);
        byCategory.put("TIME_OPEN", TIME_OPEN);
        byCategory.put("TIME_MID", TIME_MID);
        byCategory.put("TIME_CLOSE", TIME_CLOSE);
        return Map.copyOf(byCategory);
    }

    /** 纪元基调：读 danmu.txt 里所有 @ERA_TONE:<序号> 分组（序号必须落在 1~11）。 */
    private static Map<Integer, List<String>> eraTone() {
        Map<Integer, List<String>> byEra = new LinkedHashMap<>();
        for (String key : ContentCatalog.sectionsWithPrefix(FILE, ERA_TONE_PREFIX)) {
            byEra.put(Integer.parseInt(key.substring(ERA_TONE_PREFIX.length())),
                    ContentCatalog.require(FILE, key));
        }
        return Map.copyOf(byEra);
    }

    /** 纪元基调池；纪元序号不在表里时回退闲聊池（绝不返回空）。 */
    public static List<String> eraTonePool(int eraIndex) {
        List<String> pool = ERA_TONE.get(eraIndex);
        return pool != null && !pool.isEmpty() ? pool : CHATTER;
    }

    /** 情绪池按名字取；未知情绪回退闲聊池。 */
    public static List<String> emotionPool(String mood) {
        List<String> pool = GLOBAL_POOLS.get(mood);
        return pool != null && !pool.isEmpty() ? pool : CHATTER;
    }

    /** 场景池按名字取（SCENE_STREAK 等）；未知场景返回 null，由调用方决定是否跳过。 */
    public static List<String> scenePool(String scene) {
        List<String> pool = GLOBAL_POOLS.get(scene);
        return pool != null && !pool.isEmpty() ? pool : null;
    }

    private static Map<String, List<String>> sectorFlavor() {
        Map<String, List<String>> bySector = new LinkedHashMap<>();
        for (String key : ContentCatalog.sectionsWithPrefix(FILE, SECTOR_PREFIX)) {
            bySector.put(key.substring(SECTOR_PREFIX.length()), ContentCatalog.require(FILE, key));
        }
        return Map.copyOf(bySector);
    }
}
