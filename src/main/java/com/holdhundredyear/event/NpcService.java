package com.holdhundredyear.event;

import com.holdhundredyear.game.constants.NpcDefs;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.content.NpcLines;
import com.holdhundredyear.game.model.enums.EraCode;
import com.holdhundredyear.game.model.enums.SealState;
import com.holdhundredyear.game.model.enums.VolRegime;
import com.holdhundredyear.market.engine.PriceShock;
import com.holdhundredyear.market.entity.SysUser;
import com.holdhundredyear.market.entity.TradeRecord;
import com.holdhundredyear.market.entity.UserDailySnapshot;
import com.holdhundredyear.market.entity.UserGameState;
import com.holdhundredyear.market.mapper.SysUserMapper;
import com.holdhundredyear.market.mapper.TradeRecordMapper;
import com.holdhundredyear.market.mapper.UserDailySnapshotMapper;
import com.holdhundredyear.market.quote.Quote;
import com.holdhundredyear.market.quote.QuoteBoard;
import com.holdhundredyear.world.EraScheduler;
import com.holdhundredyear.world.WorldRandom;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NPC 行情服务（Task 8.4，spec §7.7 + 附录 A.6）：每日收盘时为当日快照生成 NPC 资产 JSON
 * （收益 = beta×rMkt + 风格漂移 + seeded 噪声，可复现）+ 触发 NPC 角色线消息。
 * 消息统一来源 "NPC"、type "NOTIFY"，经 user_message 落库。
 *
 * <p>附录 A.6 的口径：<b>画像有输有赢</b>。日收益除了跟行情（beta×rMkt），还跟<b>当前纪元方向</b>挂钩——
 * 熊市纪元（μ&lt;0）里散户要额外失血（杠杆利息、追涨杀跌的割肉损耗，β 越高失血越重），
 * 资产自历史峰值回撤到 {@link #WIPEOUT_DRAWDOWN} 就"天台排队中/已销户"并定格；牛市里没有这笔失血，
 * 赚钱全靠行情。全程走 {@link WorldRandom}（盐 {@code "npc"+day}），同种子同结果。
 *
 * <p>由 {@link com.holdhundredyear.market.SettlementService#settle} 在每个 insertSnapshot
 * 前调用；本方法只返回 JSON 字符串并顺带写角色线消息，快照落库由调用方负责。
 *
 * <p>@玩家事件每日至多 1 条，用进程内 Set(userId,day) 去重，{@link #clearUserState} 供删档清理。
 */
@Service
public class NpcService {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** NPC 初始本金：与玩家同为 10 万（排行榜的收益率按它算）。 */
    static final double INITIAL_ASSET = 100000.0;

    /**
     * 熊市每日失血比例（按 β 加权后再乘）：散户在熊市里除了跟着大盘跌，还要付杠杆利息、
     * 反复割肉再追。牛市不加分——想赚钱只能靠行情本身。
     */
    static final double BEAR_BLEED = 0.012;

    /**
     * 出清线：熊市纪元里资产自<b>历史峰值</b>回撤达到这个比例，NPC 就"天台排队中/已销户"，
     * 资产定格在那个值不再演进（销户了就不会再回来）。
     */
    static final double WIPEOUT_DRAWDOWN = 0.35;

    /** 在市状态（排行榜行 status 字段的"还在玩"取值）。 */
    private static final String ACTIVE = "ACTIVE";

    /** 张大妈荐股每日触发概率（其余天不荐股，防每日常发）。 */
    private static final double CHATTER_PROB = 0.45;
    private static final double DAMA_RECO_PROB = 0.85;

    /** 满仓判定：玩家现金 ≤ 该阈值视为基本全部买入（spec §7.7 老李停车场）。 */
    private static final double FULL_POSITION_CASH = 1000.0;

    /** 张大妈反指走弱介入的负向幅度。 */
    private static final double DAMA_DECLINE_PCT = -0.05;

    private final NotifyPublisher notifyPublisher;
    private final UserDailySnapshotMapper userDailySnapshotMapper;
    private final SysUserMapper sysUserMapper;
    private final TradeRecordMapper tradeRecordMapper;
    private final DanmuService danmuService;

    /** NPC 喊单后股吧接话的概率：喊一次单，八成会有人在股吧里说点什么。 */
    private static final double NPC_REACTION_P = 0.8;
    /** 跟单 / 反向二选一的随机源（与行情确定性无关，只影响股吧里那句话）。 */
    private static final java.util.Random NPC_SCENE = new java.util.Random();

    /** @玩家消息每日去重：userId → 已发消息的 gameDay。 */
    private final Map<Long, Set<Integer>> playerMsgDays = new ConcurrentHashMap<>();

    public NpcService(NotifyPublisher notifyPublisher,
                      UserDailySnapshotMapper userDailySnapshotMapper,
                      SysUserMapper sysUserMapper,
                      TradeRecordMapper tradeRecordMapper,
                      DanmuService danmuService) {
        this.notifyPublisher = notifyPublisher;
        this.userDailySnapshotMapper = userDailySnapshotMapper;
        this.sysUserMapper = sysUserMapper;
        this.tradeRecordMapper = tradeRecordMapper;
        this.danmuService = danmuService;
    }

    /**
     * 生成当日 NPC 资产 JSON（顺序=NpcDefs.ALL）并顺带触发本日角色线消息。
     * 历史快照里没有该 code 的记录时按基期（asset=100000、ACTIVE）；已出局的 NPC 资产定格、状态带下去。
     * 黑7月中 withdrawInBlackJuly 的 NPC 资产定格在上一次值并标记状态，其余正常演进；
     * 熊市纪元里按 {@link #BEAR_BLEED} 额外失血，回撤到 {@link #WIPEOUT_DRAWDOWN} 即出局并定格。
     * 只返回 JSON 字符串，不落库（落库由 SettlementService.insertSnapshot 负责）。
     */
    public String dailyAssetsJson(long userId, int day, UserGameState gs, QuoteBoard board, double rMkt) {
        Random rng = WorldRandom.of(gs.getWorldSeed(), "npc" + day);
        Map<String, NpcPrev> prev = readPrevStates(userId, day);
        EraScheduler.EraInstance era = board.getCurrentEra();
        boolean blackJuly = era != null && era.code() == EraCode.SUMMER_CRASH;
        // 熊市判定看当日所在段的 μ（附录 A.2 分段 μ）：二次探底后半段是反弹，不该再让 NPC 失血
        boolean bear = era != null && era.segmentFor(day).muMkt() < 0;

        List<Map<String, Object>> npcs = new ArrayList<>(NpcDefs.ALL.size());
        for (NpcDefs.Npc npc : NpcDefs.ALL) {
            NpcDefs.NpcConfig config = NpcDefs.CONFIG.get(npc.code());
            NpcPrev before = prev.get(npc.code());
            double prevAsset = before == null ? INITIAL_ASSET : before.asset();
            double peak = before == null ? prevAsset : before.peak();
            double asset;
            String status;
            if (before != null && !ACTIVE.equals(before.status())) {
                // 已经天台/销户：资产定格在上一次的值，状态原样带下去（销户了就不再回来）
                asset = prevAsset;
                status = before.status();
            } else if (config.withdrawInBlackJuly() && blackJuly) {
                // 黑7月销户：资产定格在上一次值，状态标记为销户/排队
                asset = prevAsset;
                status = blackJulyWithdraw(npc.code(), true);
            } else {
                asset = nextAsset(prevAsset, config.beta(), config.driftMean(),
                        config.styleVol(), rMkt, rng) * (1 + eraBleed(bear, config.beta()));
                status = "ACTIVE";
                if (bear && asset <= peak * (1 - WIPEOUT_DRAWDOWN)) {
                    status = wipeoutStatus(npc.code());
                }
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("code", npc.code());
            entry.put("name", npc.name());
            entry.put("asset", asset);
            entry.put("status", status);
            npcs.add(entry);
        }

        maybeDamaRecommends(userId, day, board, rng);
        maybeLaoliParkingWarn(userId, day, board, rng);
        maybePlayerEvents(userId, day, board, rng);
        maybeNpcChatter(userId, day, npcs, rng);
        return MAPPER.writeValueAsString(npcs);
    }

    /** 删档/离开存档时清除该 userId 的 @玩家消息当日去重记录。 */
    public void clearUserState(long userId) {
        playerMsgDays.remove(userId);
    }

    // ---- 静态纯函数（供统计测试）----

    /** 单日日收益模型：prev × (1 + beta·rMkt + driftMean + styleVol·nextGaussian)。 */
    static double nextAsset(double prev, double beta, double driftMean, double styleVol,
                            double rMkt, Random rng) {
        return prev * (1 + beta * rMkt + driftMean + styleVol * rng.nextGaussian());
    }

    /**
     * 纪元方向的额外失血（附录 A.6）：熊市纪元里散户每天多亏一笔，按 β 加权——
     * 高杠杆、追涨杀跌的失血最重，定投/吃息这类低 β 的几乎不受影响；牛市与中性纪元返回 0。
     */
    static double eraBleed(boolean bear, double beta) {
        if (!bear) {
            return 0.0;
        }
        return -BEAR_BLEED * Math.max(0.2, beta - 0.4);
    }

    /** 出清状态：高杠杆的老王"天台排队中"，其余"已销户"。 */
    static String wipeoutStatus(String code) {
        return "LAOWANG".equals(code) ? "天台排队中" : "已销户";
    }

    /** 张大妈荐股反指：65% 概率后续走弱。 */
    static boolean damaDeclines(Random rng) {
        return rng.nextDouble() < 0.65;
    }

    /** 老李停车场：满仓且波动体制 WILD 时命中。 */
    static boolean laoliParkingTrigger(boolean fullPosition, VolRegime regime) {
        return fullPosition && regime == VolRegime.WILD;
    }

    /** 黑7月销户状态："ACTIVE"（不打扰）或 "天台排队中"/"已销户"。 */
    static String blackJulyWithdraw(String code, boolean blackJuly) {
        if (!blackJuly) {
            return "ACTIVE";
        }
        NpcDefs.NpcConfig config = NpcDefs.CONFIG.get(code);
        if (config == null || !config.withdrawInBlackJuly()) {
            return "ACTIVE";
        }
        return "LAOWANG".equals(code) ? "天台排队中" : "已销户";
    }

    // ---- 角色线 ----

    /** 张大妈荐股：每日掷门（防每日常发），挑一只非停牌股荐股并写通知；再掷反指，命中则
     *  对该股入一个负向 ONCE 冲击表达走弱。 */
    private void maybeDamaRecommends(long userId, int day, QuoteBoard board, Random rng) {
        if (rng.nextDouble() >= DAMA_RECO_PROB) {
            return;
        }
        List<Long> tradable = new ArrayList<>();
        for (Quote quote : board.getQuotes().values()) {
            if (!quote.isHalted() && !StockDefs.isEtf(quote.getStockId())) {
                tradable.add(quote.getStockId());
            }
        }
        if (tradable.isEmpty()) {
            return;
        }
        long stockId = tradable.get(rng.nextInt(tradable.size()));
        String stockName = StockDefs.byId(stockId).name();
        notify(userId, day, "张大妈荐股",
                pick(NpcLines.Scene.DAMA_RECOMMEND, rng).replace("{stock}", stockName),
                stockId);
        if (damaDeclines(rng)) {
            board.getShocks().enqueue(new PriceShock(stockId, false,
                    DAMA_DECLINE_PCT, 1, PriceShock.Decay.ONCE));
        }
    }

    /** 老李停车场：满仓且 WILD 时写一条停车位警示通知（台词从池里抽）。 */
    private void maybeLaoliParkingWarn(long userId, int day, QuoteBoard board, Random rng) {
        SysUser user = sysUserMapper.selectById(userId);
        boolean fullPosition = user != null && isFullPosition(user);
        if (laoliParkingTrigger(fullPosition, board.getVolRegime())) {
            notify(userId, day, "老李停车场", pick(NpcLines.Scene.LAOLI_PARKING, rng), null);
        }
    }

    /** 满仓判定：现金基本归零视为全部买入。 */
    private static boolean isFullPosition(SysUser user) {
        return user.getBalance() != null
                && user.getBalance().doubleValue() <= FULL_POSITION_CASH;
    }

    /** @玩家事件（每日至多 1 条）：追涨停买入当日收盘 → 龙虎榜；跌停割肉次日涨停 → 割肉。 */
    private void maybePlayerEvents(long userId, int day, QuoteBoard board, Random rng) {
        for (TradeRecord record : trades(userId, day, "BUY")) {
            if (closedAtLimitUp(board, record.getStockId())) {
                if (claimPlayerMsg(userId, day)) {
                    notify(userId, day, "龙虎榜",
                            pick(NpcLines.Scene.LONGBOARD, rng), record.getStockId());
                }
                return;
            }
        }
        for (TradeRecord record : trades(userId, day - 1, "SELL")) {
            if (closedAtLimitUp(board, record.getStockId())) {
                if (claimPlayerMsg(userId, day)) {
                    notify(userId, day, "割肉", pick(NpcLines.Scene.CUT_LOSS, rng), record.getStockId());
                }
                return;
            }
        }
    }

    /**
     * 每日 NPC 闲聊（约 45% 概率）：从当日仍在场的 ACTIVE NPC 里挑一位说一句性格台词，
     * 让排行榜那几张老面孔真的贯穿全剧，而不是只在结算时冒出一个数字。
     */
    private void maybeNpcChatter(long userId, int day, List<Map<String, Object>> npcs, Random rng) {
        if (rng.nextDouble() >= CHATTER_PROB) {
            return;
        }
        List<Integer> active = new ArrayList<>();
        for (int i = 0; i < npcs.size(); i++) {
            if ("ACTIVE".equals(npcs.get(i).get("status"))) {
                active.add(i);
            }
        }
        if (active.isEmpty()) {
            return;
        }
        Map<String, Object> npc = npcs.get(active.get(rng.nextInt(active.size())));
        String code = String.valueOf(npc.get("code"));
        String name = String.valueOf(npc.get("name"));
        List<String> lines = NpcLines.chatter(code);
        if (lines.isEmpty()) {
            return;
        }
        notify(userId, day, name + "的今日语录", lines.get(rng.nextInt(lines.size())), null);
    }

    /** 从场景台词池抽一条。 */
    private static String pick(NpcLines.Scene scene, Random rng) {
        List<String> lines = NpcLines.scene(scene);
        return lines.get(rng.nextInt(lines.size()));
    }

    /** 该 user 某日某方向的成交记录。 */
    private List<TradeRecord> trades(long userId, int gameDay, String tradeType) {
        return tradeRecordMapper.selectList(new LambdaQueryWrapper<TradeRecord>()
                .eq(TradeRecord::getUserId, userId)
                .eq(TradeRecord::getGameDay, gameDay)
                .eq(TradeRecord::getTradeType, tradeType));
    }

    /** 收于涨停判定：结算时 prevClose 已被 settleStocks 覆盖为收盘价，!canBuy() 失真，
     *  以封板状态机维护的 sealed=UP 作为"收涨停"权威信号。 */
    private static boolean closedAtLimitUp(QuoteBoard board, long stockId) {
        return board.quote(stockId).getSealed() == SealState.UP;
    }

    /** @玩家消息当日占位：返回 true 表示本日首次（放行），false 表示本日已发（去重）。 */
    private boolean claimPlayerMsg(long userId, int day) {
        return playerMsgDays.computeIfAbsent(userId, key -> ConcurrentHashMap.newKeySet()).add(day);
    }

    // ---- 数据读取 ----

    /** 上一交易日的 NPC 状态：最近一次资产、历史峰值、状态（峰值要跨全剧看，所以读全部历史快照）。 */
    private record NpcPrev(double asset, double peak, String status) {
    }

    /**
     * 读 day 之前全部快照的 NPC 资产 JSON，按 code 归并为"最近资产 + 历史峰值 + 最近状态"；
     * 一份快照都没有（或都没有 NPC JSON）时返回空 Map，调用方按基期 10 万处理。
     *
     * <p>为什么不只读 day-1：出清线看的是<b>自历史峰值的回撤</b>，而峰值可能出现在好几年前
     * 的牛市里；峰值不落库（npc_assets_json 只有 code/name/asset/status 四个字段，
     * {@code WorldSeederTest} 钉死了这个形状），所以每次从快照序列重算——一局最多 73 行，代价可忽略。
     */
    private Map<String, NpcPrev> readPrevStates(long userId, int day) {
        List<UserDailySnapshot> snapshots = userDailySnapshotMapper.selectList(
                new LambdaQueryWrapper<UserDailySnapshot>()
                        .eq(UserDailySnapshot::getUserId, userId)
                        .lt(UserDailySnapshot::getGameDay, day)
                        .orderByAsc(UserDailySnapshot::getGameDay));
        Map<String, NpcPrev> states = new LinkedHashMap<>();
        for (UserDailySnapshot snapshot : snapshots) {
            if (snapshot.getNpcAssetsJson() == null || snapshot.getNpcAssetsJson().isBlank()) {
                continue;
            }
            for (JsonNode node : MAPPER.readTree(snapshot.getNpcAssetsJson())) {
                String code = node.get("code").asString();
                double asset = node.get("asset").asDouble();
                String status = node.has("status") ? node.get("status").asString() : ACTIVE;
                NpcPrev before = states.get(code);
                double peak = before == null ? asset : Math.max(before.peak(), asset);
                states.put(code, new NpcPrev(asset, peak, status));
            }
        }
        return states;
    }

    /** NPC 角色线消息落库（source=NPC，字段惯例统一在 {@link NotifyPublisher}）。 */
    private void notify(long userId, int day, String title, String content, Long stockId) {
        notifyPublisher.npc(userId, day, title, content, stockId);
        // 喊单联动（2026-12-05，spec 附录 A.4）：NPC 点评个股之后，股吧里立刻有人接话——
        // 一半人跟单、一半人反着来（"张大妈又买了，我赶紧清仓"）。带个股的消息才算喊单。
        if (stockId != null) {
            String scene = NPC_SCENE.nextBoolean() ? "SCENE_NPC_FOLLOW" : "SCENE_NPC_REVERSE";
            danmuService.pushScene(userId, stockId, scene, NPC_REACTION_P, 0, day);
        }
    }
}