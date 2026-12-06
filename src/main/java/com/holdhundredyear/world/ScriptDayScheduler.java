package com.holdhundredyear.world;

import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.game.model.enums.ScriptType;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 剧本日与 IPO 排期掷骰器（spec §4.4 历史名场面、§6.5 打新）。
 * 给定 seed 与 {@link EraScheduler} 产出的 11 个纪元区间，掷出全局剧本日列表（纯函数、无状态），
 * 输出按 gameDay 升序排列，同日按 {@link ScriptType} 声明顺序（ordinal）排列。
 *
 * <p>随机数全部来自 WorldRandom.of(seed, "script")，消费顺序固定（同 seed 必得同结果）：
 * <ol>
 *   <li>熔断日（无随机）：era5.startDay 与 +1，各 1 天；</li>
 *   <li>千股跌停（era3）：n = 2+nextInt(2) → 救市日 pickDay 于 era3 后半段
 *       [start+len/2, end-1] → 跌停候选池校验（无随机；era3 除去救市日及其次日不足 n 时，
 *       救市日回落为 era3.end-1 并重算）→ first = era3.start+nextInt(2)（与救市日/其次日撞车时
 *       防御性翻转为两天中的另一天，无随机）→ n-1 次 pickDay 于 [era3.start, era3.end]
 *       （避开 first 与救市日/救市次日）→ n 个跌停日按 gameDay 升序逐日掷
 *       sealRatio = 0.85+0.10*nextDouble；</li>
 *   <li>救市日（无随机，params 为空）；</li>
 *   <li>千股涨停：救市次日先掷 sealRatio（1 次 nextDouble）→ m = 1+nextInt(2) →
 *       m 次 pickDay 于 era2 → 按挑选顺序逐日掷 sealRatio；</li>
 *   <li>妖股三幕（纪元 3 崩盘前后）：独立 salt {@code "hotstreak"}，不消费下面那条流；
 *       崩盘首日前 3 天 HOT_STREAK（连板 2~3 只，取自高 β 池）→ 崩盘当日 HALT_SWARM
 *       （同一批票停牌 2~3 天）→ 救市日后 1~2 天 HUN_DAO（断魂刀砍向这批票里的 1~2 只）；</li>
 *   <li>制裁闪崩（era7）：s = 1+nextInt(2) → s 次 pickDay 于 era7 → 按挑选顺序掷
 *       targetStockId = 科技股池（半导体/算力/通信/传媒，按 StockDefs 声明顺序派生）中
 *       nextInt 取一；</li>
 *   <li>黑7月崩盘（era10）：c = 2+nextInt(2)（按窗口容量夹逼）→ c 次 pickDay 于窗口内
 *       （标准模式窗口 = 前半段 [era10.start, era10.start+(len+1)/2-1]，快速模式 =
 *       整个纪元，见 {@code GameMode#isCrashWindowFullEra()}）→ 按挑选顺序逐日掷 sealRatio；</li>
 *   <li>IPO：12 个候选名 Collections.shuffle 洗牌一次 → 逐年（年1/年2/年3）
 *       k = 2+nextInt(2) → k 次 pickDay 于年内（末段留出 IPO_LIFECYCLE_TAIL 天给 D+2/D+4）→ 按挑选顺序依次取名（不重复）并掷
 *       issuePrice = round2(5+25*nextDouble)；</li>
 *   <li>政策底兑现（无随机）：收官日固定一行，取代 2026-12 之前的十月收官崩；</li>
 *   <li>2026-12 纪元重设计新增的各纪元专属剧本日（附录 A.1）：按纪元 1→11 依次掷，
 *       见 {@link #rollEraSetPieces}。</li>
 * </ol>
 * <p>每类剧本日的请求数都在掷骰后按窗口容量夹逼（千股跌停还要额外扣掉救市日及其次日），
 * pickDay 命中已用日期时的重掷循环同样由该 Random 驱动、天然确定，池子见底直接抛
 * IllegalStateException——年长压到 12 交易日/年、短纪元只剩 2~3 天时，撒点既不会把注册
 * 线程卡死，也不会掷出纪元外的日期。
 *
 * <p>夹逼会丢掷骰结果的地方只剩一处，且是数学上装不下：快速模式纪元 3 恒为 4 天，
 * "2 天千股跌停 → 救市 → 次日千股涨停"正好排满整段，第 3 个跌停日没有格子（一年 12 天里
 * 再给纪元 3 加一天，就会有别的纪元跌破 GameMode.getMinEraLen()）。黑7月的窗口改成按
 * 档案铺满整个纪元，正是为了不再白白丢掉已经掷出来的崩盘日。
 */
public class ScriptDayScheduler {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 局内 IPO 名字池（12 个；总 IPO 数 6~9，故局内名字不重复）。 */
    private static final List<String> IPO_NAME_POOL = List.of(
            "雷霆安防", "银河芯动", "九霄云算", "聚宝盆金服", "盘古智驾", "凤凰光学",
            "鲸落生物", "长城数科", "天权航天", "锦鲤锂业", "貔貅支付", "玄武云储");

    /** 打新生命周期：申购日 → D+2 上市 → D+4 结算（IpoService），收官前要留这么多天。 */
    private static final int IPO_LIFECYCLE_TAIL = 4;

    /**
     * 快速模式"十月再崩"的次数上限（标准模式仍是 2 次）：年 3 只有 12 天，
     * 再崩排满 2 次就会把 ETF 托市 / 百元股大爆发挤出配额，见纪元 11 那段注释。
     */
    private static final int OCTOBER_CRASH_QUICK = 1;

    /**
     * 妖股池：高 β（≥1.2）的那几只——连板、停牌潮与断魂刀都从这里掷。
     * 按 StockDefs 派生，不硬编码 id（改档案不用回来改这里）。
     */
    private static final List<Long> HOT_STOCK_IDS = StockDefs.ALL.stream()
            .filter(s -> s.beta() >= 1.2)
            .map(StockDefs.StockDef::id)
            .toList();

    /** 股灾前连板几天（3 天正好凑成"三连板"的观感，第 4 幕由停牌接管）。 */
    private static final int HOT_STREAK_DAYS = 3;

    /** 制裁闪崩可命中的科技板块。 */
    private static final Set<String> TECH_SECTORS = Set.of("半导体", "算力", "通信", "传媒");

    /** 科技股目标池：按 StockDefs 声明顺序过滤板块派生，不硬编码 id。 */
    private static final List<Long> TECH_STOCK_IDS = StockDefs.ALL.stream()
            .filter(s -> TECH_SECTORS.contains(s.sector()))
            .map(StockDefs.StockDef::id)
            .toList();

    /** "宁王"（宁王涨停剧本日的目标）：新能源板块里声明顺序第一只（宁得时代），按档案派生。 */
    private static final long NING_KING_STOCK_ID = StockDefs.ALL.stream()
            .filter(s -> "新能源".equals(s.sector()))
            .map(StockDefs.StockDef::id)
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("no new-energy stock in StockDefs"));

    /** 单个剧本日：gameDay + 类型 + 参数。params 为不可变 Map，paramsJson 直接序列化该 Map。 */
    public record ScriptDayInstance(int gameDay, ScriptType type, Map<String, Object> params) {

        public String paramsJson() {
            return MAPPER.writeValueAsString(params);
        }
    }

    /** 按标准模式撒点（老调用方与测试沿用）。 */
    public List<ScriptDayInstance> roll(long seed, List<EraScheduler.EraInstance> eras) {
        return roll(seed, eras, GameMode.STANDARD);
    }

    /** 按本局模式撒点：三年区间与收官日都随年长变化，剧本日类型一个不减。 */
    public List<ScriptDayInstance> roll(long seed, List<EraScheduler.EraInstance> eras, GameMode mode) {
        Random r = WorldRandom.of(seed, "script");
        GameMode gameMode = mode == null ? GameMode.STANDARD : mode;
        List<ScriptDayInstance> out = new ArrayList<>();

        EraScheduler.EraInstance era2 = eras.get(1);
        EraScheduler.EraInstance era3 = eras.get(2);
        EraScheduler.EraInstance era5 = eras.get(4);
        EraScheduler.EraInstance era7 = eras.get(6);
        EraScheduler.EraInstance era10 = eras.get(9);

        // 1. 熔断日：纪元5 前 2 个交易日
        out.add(new ScriptDayInstance(era5.startDay(), ScriptType.CIRCUIT_BREAKER, Map.of()));
        out.add(new ScriptDayInstance(era5.startDay() + 1, ScriptType.CIRCUIT_BREAKER, Map.of()));

        // 2. 千股跌停（纪元3）：先定救市日，再掷跌停日，跌停日避开救市日及其次日
        int start3 = era3.startDay();
        int end3 = era3.endDay();
        int len3 = end3 - start3 + 1;
        int n = 2 + r.nextInt(2);
        n = Math.min(n, len3 - 1); // 防御：若未来纪元抖动放宽导致 len3 变小，避免 pickDay 候选耗尽
        // 救市日最多落在纪元3 的倒数第二天：千股涨停是"救市次日"，救市日压在最后一天就会把
        // 涨停甩到下一个纪元的第一格。EraScheduler 保证真实排期里 len3 >= 3（三天连戏下限），
        // 此时下界 start3+len3/2 <= end3-1；万一拿到的是更短的纪元（手工构造/未来改档），
        // 上界退回 end3 让链条溢出一天，也绝不因为窗口反序而抛。
        int rescueLo = start3 + len3 / 2;
        int rescueHi = Math.max(end3 - 1, rescueLo);
        int rescueDay = pickDay(r, rescueLo, rescueHi, new HashSet<>());
        if (len3 - blockedCount(rescueDay, start3, end3) < n) {
            rescueDay = rescueHi;
        }
        Set<Integer> blocked = new HashSet<>();
        blocked.add(rescueDay);
        blocked.add(rescueDay + 1);
        int first = start3 + r.nextInt(2);
        if (first == rescueDay || first == rescueDay + 1) {
            first = start3 + (1 - (first - start3));
        }
        blocked.add(first);
        List<Integer> downDays = new ArrayList<>();
        downDays.add(first);
        // 掷骰后按真实可用天数限量：跌停日数不能超过"纪元3 减去救市日及其次日与首日"的余量
        int downPickable = Math.min(n - 1, availableDays(start3, end3, blocked));
        for (int i = 0; i < downPickable; i++) {
            downDays.add(pickDay(r, start3, end3, blocked));
        }
        Collections.sort(downDays);
        for (int day : downDays) {
            out.add(new ScriptDayInstance(day, ScriptType.LIMIT_DOWN_ALL,
                    params("sealRatio", 0.85 + 0.10 * r.nextDouble())));
        }

        // 3. 救市日
        out.add(new ScriptDayInstance(rescueDay, ScriptType.RESCUE, Map.of()));

        // 4. 千股涨停：救市次日 + 纪元2 内 1~2 天
        out.add(new ScriptDayInstance(rescueDay + 1, ScriptType.LIMIT_UP_ALL,
                params("sealRatio", 0.85 + 0.10 * r.nextDouble())));
        int m = Math.min(1 + r.nextInt(2), era2.endDay() - era2.startDay() + 1);
        Set<Integer> upUsed = new HashSet<>();
        List<Integer> upDays = new ArrayList<>();
        for (int i = 0; i < m; i++) {
            upDays.add(pickDay(r, era2.startDay(), era2.endDay(), upUsed));
        }
        for (int day : upDays) {
            out.add(new ScriptDayInstance(day, ScriptType.LIMIT_UP_ALL,
                    params("sealRatio", 0.85 + 0.10 * r.nextDouble())));
        }

        // 4.5 妖股三幕（股灾前连板 → 股灾日集体停牌 → 救市后断魂刀）。掷骰走独立 salt
        //     "hotstreak"，不消费上面这条随机流：老种子的既有排期一字不变，新增名场面
        //     只往新世界加行，不会把 200 个种子的旧剧本全挪位。
        out.addAll(rollHotStreak(WorldRandom.of(seed, "hotstreak"), gameMode,
                downDays.get(0), rescueDay));

        // 5. 制裁闪崩（纪元7，目标为科技股池）
        int s = Math.min(1 + r.nextInt(2), era7.endDay() - era7.startDay() + 1);
        Set<Integer> sanctionUsed = new HashSet<>();
        List<Integer> sanctionDays = new ArrayList<>();
        for (int i = 0; i < s; i++) {
            sanctionDays.add(pickDay(r, era7.startDay(), era7.endDay(), sanctionUsed));
        }
        for (int day : sanctionDays) {
            out.add(new ScriptDayInstance(day, ScriptType.SANCTION,
                    params("targetStockId", TECH_STOCK_IDS.get(r.nextInt(TECH_STOCK_IDS.size())))));
        }

        // 6. 黑7月崩盘（纪元10）：标准模式崩前半段、后半段阴跌；快速模式整段都能崩，
        //    但**末两格要留给"暴力反弹 + 月末反弹"**（2026-12-06）：反弹窗口是
        //    [最后崩盘日+1, 纪元末日-1]，短局里崩盘日一旦铺到纪元末日，窗口恒为空，
        //    快速模式就永远演不出"崩完之后那两天暴力反弹"——玩家说的"少一拍"。
        int len10 = era10.endDay() - era10.startDay() + 1;
        int crashWindow = gameMode.isCrashWindowFullEra()
                ? Math.max(1, len10 - 2) : (len10 + 1) / 2;
        // 崩盘日只能落在窗口内：短纪元（快速模式实测只有 2~3 天）时按窗口容量夹逼
        int c = Math.min(2 + r.nextInt(2), crashWindow);
        Set<Integer> crashUsed = new HashSet<>();
        List<Integer> crashDays = new ArrayList<>();
        for (int i = 0; i < c; i++) {
            crashDays.add(pickDay(r, era10.startDay(), era10.startDay() + crashWindow - 1, crashUsed));
        }
        for (int day : crashDays) {
            out.add(new ScriptDayInstance(day, ScriptType.CRASH_WEEK,
                    params("sealRatio", 0.85 + 0.10 * r.nextDouble())));
        }

        // 7. IPO：每年 2~3 次，名字从洗牌后的池中顺序取
        List<String> names = new ArrayList<>(IPO_NAME_POOL);
        Collections.shuffle(names, r);
        int nameIdx = 0;
        int dyp = gameMode.getDaysPerYear();
        int[][] yearRanges = {{1, dyp}, {dyp + 1, dyp * 2}, {dyp * 2 + 1, gameMode.totalDays()}};
        for (int[] range : yearRanges) {
            // 申购日要留出 D+2 上市、D+4 结算的日子：收官前 IPO_LIFECYCLE_TAIL 天不再排新申购，
            // 否则玩家点完申购就终局，钱冻在一只既没上市也没结算的新股里（短局尤其容易撞上）
            int hi = Math.min(range[1], gameMode.totalDays() - IPO_LIFECYCLE_TAIL);
            int k = Math.min(2 + r.nextInt(2), hi - range[0] + 1);
            Set<Integer> ipoUsed = new HashSet<>();
            List<Integer> ipoDays = new ArrayList<>();
            for (int i = 0; i < k; i++) {
                ipoDays.add(pickDay(r, range[0], hi, ipoUsed));
            }
            for (int day : ipoDays) {
                double issuePrice = Math.round((5 + 25 * r.nextDouble()) * 100.0) / 100.0;
                out.add(new ScriptDayInstance(day, ScriptType.IPO,
                        params("ipoName", names.get(nameIdx++), "issuePrice", issuePrice)));
            }
        }

        // 8. 收官日：政策底兑现（附录 A.0/A.1）。最后一天固定一行、不消费随机数，取代原来的
        //    AUTUMN_CRASH（温和低开）——现实里 2024.9 的政策底是跳空高开，不是接着跌。
        out.add(new ScriptDayInstance(gameMode.totalDays(), ScriptType.POLICY_BOTTOM, Map.of()));

        // 9. 2026-12 纪元重设计新增的各纪元专属剧本日（附录 A.1）。整块放在旧掷骰之后：
        //    老种子的既有排期与随机流一字不变，新增名场面只往新世界加行。
        rollEraSetPieces(r, gameMode, eras, out);

        out.sort(Comparator.comparingInt(ScriptDayInstance::gameDay)
                .thenComparingInt(d -> d.type().ordinal()));
        return Collections.unmodifiableList(out);
    }

    /**
     * 各纪元专属剧本日（附录 A.1）。每类各自维护 used 集合（同一天同类型只排一行，DB 唯一键），
     * 装不下就少排或不排——快速模式纪元只有 2~4 天，硬塞会让 pickDay 无界重掷。
     *
     * <p>随机消费顺序固定（同 seed 同结果）：按下面注释里的纪元顺序依次掷，
     * 每个剧本日的参数在排进列表时一次掷完。
     */
    private static void rollEraSetPieces(Random r, GameMode mode, List<EraScheduler.EraInstance> eras,
                                         List<ScriptDayInstance> out) {
        EraScheduler.EraInstance era1 = eras.get(0);
        EraScheduler.EraInstance era2 = eras.get(1);
        EraScheduler.EraInstance era3 = eras.get(2);
        EraScheduler.EraInstance era4 = eras.get(3);
        EraScheduler.EraInstance era5 = eras.get(4);
        EraScheduler.EraInstance era6 = eras.get(5);
        EraScheduler.EraInstance era7 = eras.get(6);
        EraScheduler.EraInstance era8 = eras.get(7);
        EraScheduler.EraInstance era9 = eras.get(8);
        EraScheduler.EraInstance era10 = eras.get(9);
        EraScheduler.EraInstance era11 = eras.get(10);
        int finalDay = mode.totalDays();

        // 纪元 1 券商起舞：券商集体涨停（中后段 1 天）——2014.11 券商板块连续涨停是这轮牛市的招牌。
        int len1 = era1.endDay() - era1.startDay() + 1;
        addPicked(r, out, era1.startDay() + (len1 + 1) / 2, era1.endDay(),
                new HashSet<>(), ScriptType.BROKER_LIMIT_UP, Map.of());

        // 纪元 2 杠杆疯牛：两融余额破 2 万亿（1 天）——2015.5 两融余额首破 2 万亿，情绪加速。
        addPicked(r, out, era2.startDay(), era2.endDay(),
                new HashSet<>(), ScriptType.MARGIN_MILESTONE, Map.of());

        // 纪元 3 股灾降临：千股停牌（30%~45% 停牌 1~2 天）。真实口径里它和千股跌停是同一场戏
        // （2015.7.8 那天既跌停又停牌），所以只避开救市日与救市次日的千股涨停——
        // 在那两天冻住四成股票会把"国家队入场"和"次日涨停"整段压掉。
        Set<Integer> era3Busy = new HashSet<>();
        for (ScriptDayInstance day : out) {
            if (day.type() == ScriptType.RESCUE || day.type() == ScriptType.LIMIT_UP_ALL) {
                era3Busy.add(day.gameDay());
            }
        }
        int haltDay = pickDayOrSkip(r, era3.startDay(), era3.endDay(), era3Busy);
        if (haltDay > 0) {
            // 2015.7 真实口径：7 月 8 日前后有上千家公司停牌（沪深两市约四成），停 1~2 个交易日。
            out.add(new ScriptDayInstance(haltDay, ScriptType.MASS_HALT,
                    params("haltRatio", 0.30 + 0.15 * r.nextDouble(), "haltDays", 1 + r.nextInt(2))));
        }

        // 纪元 4 二次探底：股灾 2.0（开头 1~2 天）→ 次日婴儿底反弹 → 末段券商集体涨停。
        // 2015.8.18 起是股灾 2.0（千股跌停重演），8.25 央行双降后是"婴儿底"反弹。
        int len4 = era4.endDay() - era4.startDay() + 1;
        int crash2Days = Math.min(2, Math.max(1, len4 - 2));
        int lastCrash2 = era4.startDay();
        for (int i = 0; i < crash2Days; i++) {
            lastCrash2 = era4.startDay() + i;
            out.add(new ScriptDayInstance(lastCrash2, ScriptType.CRASH_2, Map.of()));
        }
        if (lastCrash2 + 1 <= era4.endDay()) {
            out.add(new ScriptDayInstance(lastCrash2 + 1, ScriptType.BABY_BOTTOM, Map.of()));
        }
        addPicked(r, out, Math.max(lastCrash2 + 2, era4.endDay() - 1), era4.endDay(),
                new HashSet<>(), ScriptType.BROKER_LIMIT_UP, Map.of());

        // 纪元 5 熔断开局：熔断机制暂停（第 3 个交易日）——2016.1.7 晚间宣布暂停，次日不再熔断。
        if (era5.startDay() + 2 <= era5.endDay()) {
            out.add(new ScriptDayInstance(era5.startDay() + 2, ScriptType.CIRCUIT_SUSPENDED, Map.of()));
        }

        // 纪元 6 漂亮50：MSCI 纳入（2017.6 宣布、2018.6 生效，蓝筹被外资买起来）+ 小票闪崩（1 天）。
        Set<Integer> era6Used = new HashSet<>();
        addPicked(r, out, era6.startDay(), era6.endDay(), era6Used, ScriptType.MSCI_INCLUSION, Map.of());
        addPicked(r, out, era6.startDay(), era6.endDay(), era6Used, ScriptType.SMALL_CAP_FLASH, Map.of());

        // 纪元 7 贸易战熊市：关税落地（2018.7.6 首轮 340 亿生效）+ 反制清单（农业单日脉冲）。
        Set<Integer> era7Used = new HashSet<>();
        addPicked(r, out, era7.startDay(), era7.endDay(), era7Used, ScriptType.TARIFF_LANDED, Map.of());
        addPicked(r, out, era7.startDay(), era7.endDay(), era7Used, ScriptType.RETALIATION_LIST, Map.of());

        // 纪元 8 宁组合：赛道轮动——三段各给一个名场面（宁王涨停 / 核心资产崩盘 / 盐湖提锂）。
        addPickedInSegment(r, out, era8, 0, ScriptType.NING_KING_LIMIT_UP,
                params("targetStockId", NING_KING_STOCK_ID));
        addPickedInSegment(r, out, era8, 1, ScriptType.CORE_ASSET_CRASH, Map.of());
        addPickedInSegment(r, out, era8, 2, ScriptType.LITHIUM_BOOM, Map.of());

        // 纪元 9 AI抱团：天量成交 / 存储超级周期 / 百元股大爆发（各 1 天，不撞日）。
        Set<Integer> era9Used = new HashSet<>();
        addPicked(r, out, era9.startDay(), era9.endDay(), era9Used, ScriptType.HUGE_VOLUME, Map.of());
        addPicked(r, out, era9.startDay(), era9.endDay(), era9Used, ScriptType.STORAGE_SUPER_CYCLE, Map.of());
        addPicked(r, out, era9.startDay(), era9.endDay(), era9Used, ScriptType.HUNDRED_YUAN_BOOM, Map.of());

        // 纪元 10 盛夏崩盘：算力过剩是导火索（钉在纪元首日，早于崩盘日）→ 崩盘日（上面已排）
        // → 暴力反弹 ×2（必须晚于最后一个崩盘日）→ 月末反弹（纪元最后一天）。
        out.add(new ScriptDayInstance(era10.startDay(), ScriptType.COMPUTE_OVERSUPPLY, Map.of()));
        int lastCrash = era10.startDay();
        for (ScriptDayInstance day : out) {
            if (day.type() == ScriptType.CRASH_WEEK && day.gameDay() > lastCrash) {
                lastCrash = day.gameDay();
            }
        }
        Set<Integer> reboundUsed = new HashSet<>();
        reboundUsed.add(era10.endDay());
        int reboundCount = Math.min(2, availableDays(lastCrash + 1, era10.endDay() - 1, reboundUsed));
        for (int i = 0; i < reboundCount; i++) {
            out.add(new ScriptDayInstance(pickDay(r, lastCrash + 1, era10.endDay() - 1, reboundUsed),
                    ScriptType.VIOLENT_REBOUND, Map.of()));
        }
        out.add(new ScriptDayInstance(era10.endDay(), ScriptType.MONTH_END_REBOUND, Map.of()));

        // 纪元 11 二次探底·政策底：十月再崩 ×2（优先落在"10 月"那一段，装不下就退到整段）
        // + ETF 托市（"9 月"那一段）。收官日留给政策底兑现，不参与。
        Set<Integer> era11Used = new HashSet<>();
        era11Used.add(finalDay);
        int[] october = era11.segmentDayRange(1);
        int octLo = october == null ? era11.startDay() : october[0];
        int octHi = october == null ? finalDay - 1 : Math.min(october[1], finalDay - 1);
        if (octHi < octLo || availableDays(octLo, octHi, era11Used) < 2) {
            octLo = era11.startDay();
            octHi = finalDay - 1;
        }
        // 快速模式把"十月再崩"从 2 次降到 1 次（spec §4.4：短纪元装不下就少排）。
        // 年 3 的 12 天要同时供纪元 9 的三拍、纪元 10 的"崩2+暴力反弹+月末反弹"、
        // 纪元 11 的"再崩+ETF托市+政策底收官"。实测再崩留 2 次时，托市与再崩抢格子，
        // 挤掉的是 HUNDRED_YUAN_BOOM（10 次→0 次）——那是拿一拍换两拍，不是更完整。
        int octoberCap = mode == GameMode.QUICK ? OCTOBER_CRASH_QUICK : 2;
        int octoberCrashes = Math.min(octoberCap, availableDays(octLo, octHi, era11Used));
        for (int i = 0; i < octoberCrashes; i++) {
            out.add(new ScriptDayInstance(pickDay(r, octLo, octHi, era11Used),
                    ScriptType.OCTOBER_CRASH, Map.of()));
        }
        int[] september = era11.segmentDayRange(0);
        int etfLo = september == null ? era11.startDay() : september[0];
        int etfHi = september == null ? finalDay - 1 : Math.min(september[1], finalDay - 1);
        int etfDay = pickDayOrSkip(r, etfLo, etfHi, era11Used);
        if (etfDay <= 0) {
            // 短局兜底（2026-12-06）：快速模式的"9 月磨底"往往只有一格，而上面十月再崩退档时
            // 会把整段（含那一格）当窗口抢走——托市这拍于是整类消失。允许它在全纪元
            // （收官日除外）另找空格。标准模式几乎走不到这里（磨底段有好几天），
            // 所以这条兜底不会改动标准档已标定好的落点分布。
            etfDay = pickDayOrSkip(r, era11.startDay(), finalDay - 1, era11Used);
        }
        if (etfDay > 0) {
            out.add(new ScriptDayInstance(etfDay, ScriptType.ETF_SUPPORT, Map.of()));
        }
    }

    /** 在 [lo, hi] 内掷一天并追加一行；区间为空或已被占满则跳过（装不下就不排，绝不抛）。 */
    private static void addPicked(Random r, List<ScriptDayInstance> out, int lo, int hi,
                                  Set<Integer> used, ScriptType type, Map<String, Object> params) {
        int day = pickDayOrSkip(r, lo, hi, used);
        if (day > 0) {
            out.add(new ScriptDayInstance(day, type, params));
        }
    }

    /** 在纪元第 index 段内掷一天；该段本局一天都没占上（短纪元）时退到整个纪元。 */
    private static void addPickedInSegment(Random r, List<ScriptDayInstance> out,
                                           EraScheduler.EraInstance era, int index,
                                           ScriptType type, Map<String, Object> params) {
        int[] range = era.segmentDayRange(index);
        int lo = range == null ? era.startDay() : range[0];
        int hi = range == null ? era.endDay() : range[1];
        addPicked(r, out, lo, hi, new HashSet<>(), type, params);
    }

    /** 在 [lo, hi] 内掷一天；区间为空或已占满时返回 -1（跳过这一行）。 */
    private static int pickDayOrSkip(Random r, int lo, int hi, Set<Integer> used) {
        if (hi < lo || availableDays(lo, hi, used) <= 0) {
            return -1;
        }
        return pickDay(r, lo, hi, used);
    }

    /**
     * 妖股三幕（spec §4.4）：{@code crashDay} 前 3 天钉涨停连板 → 崩盘当天集体停牌躲跌
     * → 救市后 1~2 只一字断魂刀。停牌的那几只由既有"复牌补跌"接管（halt_until_day 到期
     * 即 −5%~−10%），本方法只管排期与参数，不改价。
     *
     * <p>边界：连板日不越过第 1 天；断魂刀不越过收官日，且同一天同类型只排一行
     * （{@code user_script_day} 对 (user_id, game_day, script_type) 有唯一键）。
     */
    private static List<ScriptDayInstance> rollHotStreak(Random r, GameMode mode, int crashDay, int rescueDay) {
        List<ScriptDayInstance> out = new ArrayList<>();
        List<Long> pool = new ArrayList<>(HOT_STOCK_IDS);
        Collections.shuffle(pool, r);
        List<Long> hot = List.copyOf(pool.subList(0, Math.min(2 + r.nextInt(2), pool.size())));
        Map<String, Object> streakParams = params("stockIds", hot);

        for (int day = Math.max(1, crashDay - HOT_STREAK_DAYS); day < crashDay; day++) {
            out.add(new ScriptDayInstance(day, ScriptType.HOT_STREAK, streakParams));
        }
        out.add(new ScriptDayInstance(crashDay, ScriptType.HALT_SWARM,
                params("stockIds", hot, "haltDays", 2 + r.nextInt(2))));

        int dao = 1 + r.nextInt(2);
        Set<Integer> daoDays = new HashSet<>();
        for (int i = 0; i < dao; i++) {
            int day = rescueDay + 2 + i;
            if (day > mode.totalDays() || !daoDays.add(day)) {
                continue;
            }
            out.add(new ScriptDayInstance(day, ScriptType.HUN_DAO,
                    params("targetStockId", hot.get(r.nextInt(hot.size())))));
        }
        return out;
    }

    /** 在 [lo, hi] 内掷一天，命中已用日期则重掷（确定性），最终登记并返回。 */
    private static int pickDay(Random r, int lo, int hi, Set<Integer> used) {
        if (availableDays(lo, hi, used) <= 0) {
            throw new IllegalStateException(
                    "script day pool exhausted: range [" + lo + "," + hi + "] already holds " + used.size() + " used days");
        }
        int day;
        do {
            day = lo + r.nextInt(hi - lo + 1);
        } while (used.contains(day));
        used.add(day);
        return day;
    }

    /** [lo, hi] 内还能掷到几天（总天数减去已用且落在区间内的天数）。 */
    private static int availableDays(int lo, int hi, Set<Integer> used) {
        int free = hi - lo + 1;
        for (int day = lo; day <= hi; day++) {
            if (used.contains(day)) {
                free--;
            }
        }
        return free;
    }

    /** {rescueDay, rescueDay+1} 中落在 [lo, hi] 内的天数。 */
    private static int blockedCount(int rescueDay, int lo, int hi) {
        int count = 0;
        if (rescueDay >= lo && rescueDay <= hi) {
            count++;
        }
        if (rescueDay + 1 >= lo && rescueDay + 1 <= hi) {
            count++;
        }
        return count;
    }

    /** 构建不可变参数 Map（LinkedHashMap 固定 JSON 键序）。 */
    private static Map<String, Object> params(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return Collections.unmodifiableMap(map);
    }
}
