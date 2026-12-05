package com.holdhundredyear.event;

import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.content.DanmuTexts;
import com.holdhundredyear.game.content.StockPersonas;
import com.holdhundredyear.game.model.enums.SealState;
import com.holdhundredyear.market.quote.Quote;
import com.holdhundredyear.market.quote.QuoteBoard;
import com.holdhundredyear.world.WorldRandom;
import com.holdhundredyear.ws.PushService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 弹幕服务（Phase 8.3，spec §7.3）：按行情板当前快照判定触发类别并随机抽一条文案。
 *
 * <p>触发优先序（自顶向下首个命中即返回，全不命中返回 null 避免每跳刷屏）：
 * ① 封板（任一 sealed=UP→涨停 / DOWN→跌停，焦点票在封板的那几只里随机取）；
 * ② 指数大跌（≤ -2%）/ ③ 指数大涨（≥ +2%）；
 * ④ 暴涨暴跌（任一 |dayChangePct| > 5%→急拉/跳水）；⑤ 小级别急动（3%~5%→次级急拉/跳水）；
 * ⑥ 横盘冷门（全部活跃股 |dayChangePct| < 1%）；⑦ 否则 null。
 *
 * <p>文案三级混抽（解决"来去就那几句"）：个股级触发先抽该股专属池（{@link StockPersonas}），
 * 50% 命中；否则 25% 抽所属板块池（{@link DanmuTexts#SECTOR_FLAVOR}），余下抽全局类别池。
 * 大盘级与横盘触发只用全局池——股吧里聊指数不会点名某只票。
 * 判定只与 board 快照有关、与 rng 无关，rng 仅决定命中类别内抽哪条文案（确定可测）。
 *
 * <p>软依赖投递：构造器只注入 {@code ObjectProvider<PushService>}，maybePush 用
 * {@code getIfAvailable()} 判空——PushService bean 缺失时静默跳过，Task 10.2 落地后自动生效。
 * 弹幕仅推送、绝不写 user_message 表。
 */
@Service
public class DanmuService {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /**
     * 每跳每只票"开口说话"的概率基准（冷门票）。
     *
     * <p>2026-12-05 试过提到 0.5，为了"一直有弹幕"——已回滚：真正让弹幕"一轮一轮"的是
     * {@link DanmuThrottle} 的指数分布间隔（短间隔扎堆、长间隔空档），那个已经改成均匀分布 +
     * 随机起步，平均频率并没有变。基准留在 0.38 是为了让热门票能拉开冷门 2 倍以上
     * （{@code DanmuServiceTest.hotStocksGetMoreChatterThanColdOnes} 断言），热度差才是股吧的看点。
     */
    static final double CHATTER_BASE_P = 0.38;
    /** 热门加成：涨跌幅越大说话的人越多（涨跌幅 8% 时拿满）。 */
    static final double CHATTER_HOT_GAIN = 0.45;
    /** 封板额外加成：封板是全场最热的话题，人人都在问能不能买。 */
    static final double CHATTER_SEAL_BONUS = 0.3;
    /** 每跳出一条"不点名的大盘闲聊"的概率（每个股吧都看得见）。 */
    static final double MARKET_LINE_P = 0.2;
    /**
     * 票在动的时候，仍然说日常闲聊的概率。
     *
     * <p>真实股吧里绝大多数帖子是闲话（这票明天怎么看、我是不是该割了），涨跌播报只是其中
     * 一小撮。以前涨跌一有动静就必说涨跌，股吧里清一色"急拉/跳水"，看着像行情播报不像人话。
     */
    static final double CHATTER_MIX_WHEN_MOVING = 0.35;

    /** 一条消息落地后股吧接话的概率：不是每条消息都值一条弹幕，但大多数值得。 */
    static final double EVENT_REACTION_P = 0.75;
    /** 跟读文案里引用事件标题的最大字数：再长就不是弹幕，是转载。 */
    static final int EVENT_TITLE_MAX = 14;

    // ---------------- 2026-12-05 情绪/纪元/时段混抽权重（spec 附录 A.4） ----------------

    /** 情绪池命中概率：情绪极端时四成闲聊直接走情绪池。 */
    static final double MOOD_MIX = 0.4;
    /** 纪元基调命中概率：让"这个纪元大家都在聊什么"渗进每只票的股吧。 */
    static final double ERA_MIX = 0.18;
    /** 时段命中概率：早盘说早安、尾盘说复盘。 */
    static final double TIME_MIX = 0.12;
    /** 几连板才算"旺旺队"（第 1 板只是涨停，2 板起才有人喊连板）。 */
    static final int STREAK_MIN = 2;
    /** 早盘时段上界（tick < 15）。 */
    static final int TIME_OPEN_TICKS = 15;
    /** 尾盘时段下界（tick ≥ 75）。 */
    static final int TIME_CLOSE_TICKS = 75;

    private final ObjectProvider<PushService> pushProvider;
    private final DanmuThrottle throttle;
    private final DanmuHistory history;
    private final DanmuMood mood;

    public DanmuService(ObjectProvider<PushService> pushProvider,
                        DanmuThrottle throttle,
                        DanmuHistory history,
                        DanmuMood mood) {
        this.pushProvider = pushProvider;
        this.throttle = throttle;
        this.history = history;
        this.mood = mood;
    }

    /** 冷却判定（委托 {@link DanmuThrottle}）：单测直接打这个口子验收节流规则。 */
    boolean allow(long userId, int tick, DanmuLine line) {
        return throttle.allow(userId, tick, line);
    }

    /** 该股近期弹幕（委托 {@link DanmuHistory}）：这只票专属 + 不点名的大盘闲聊。 */
    public List<DanmuPost> recentFor(long userId, long stockId, int limit) {
        return history.recentFor(userId, stockId, limit);
    }

    /** 一条弹幕：类别（冷却与前端分组）、文案、焦点股（0 = 大盘级，不点名某只票）。 */
    record DanmuLine(String category, String text, long stockId) {
    }

    /**
     * 一条已推送的弹幕（带本账户内自增序号与产生它的跳号）。
     *
     * <p>序号由后端统一发：前端拿它去重（WS 实时推的那条与历史接口拉回来的那条是同一条），
     * 也用它做"最新在上"的排序依据。跳号留着量节奏用——"弹幕是一波一波还是持续的"
     * 靠看相邻两条的跳号间隔才能说话。
     */
    public record DanmuPost(long seq, String category, String text, long stockId, int tick) {
    }

    /** 纯判定函数：按 board 快照返回命中类别的一条文案，未命中返回 null。
     *  userId 为签名兼容保留（触发判定只读 board）。 */
    static String pickDanmu(long userId, QuoteBoard board, Random rng) {
        DanmuLine line = pickLine(userId, board, rng);
        return line == null ? null : line.text();
    }

    /** 纯判定函数：同上，但带上类别与焦点股。 */
    static DanmuLine pickLine(long userId, QuoteBoard board, Random rng) {
        // ① 封板：焦点票在封板的那几只里随机取
        // （旧版永远取"第一只封板的票"，弹幕于是全落在同一只票上，别的票的股吧一直空着）
        // 优先级放在大盘之前（2026-10-20）：个股页的股吧该先说"这只票封板了"，
        // 而不是先说大盘涨跌——日 σ 抬到 5% 之后指数经常 ±2%，大盘级弹幕会把名额占满，
        // 结果每只票的股吧里全是"指数高歌猛进"这类不点名的闲聊。
        List<Quote> sealedUp = new ArrayList<>();
        List<Quote> sealedDown = new ArrayList<>();
        for (Quote q : board.getQuotes().values()) {
            if (q.isHalted() || StockDefs.isEtf(q.getStockId())) {
                continue;
            }
            if (q.getSealed() == SealState.UP) {
                sealedUp.add(q);
            } else if (q.getSealed() == SealState.DOWN) {
                sealedDown.add(q);
            }
        }
        if (!sealedUp.isEmpty()) {
            Quote focus = sealedUp.get(rng.nextInt(sealedUp.size()));
            return new DanmuLine("涨停", pickStockFlavor(focus, DanmuTexts.LIMIT_UP, rng), focus.getStockId());
        }
        if (!sealedDown.isEmpty()) {
            Quote focus = sealedDown.get(rng.nextInt(sealedDown.size()));
            return new DanmuLine("跌停", pickStockFlavor(focus, DanmuTexts.LIMIT_DOWN, rng), focus.getStockId());
        }
        // ② 大盘级：只抽全局池
        if (board.getPrevIndex() > 0) {
            double indexPct = board.getIndexValue() / board.getPrevIndex() - 1;
            if (indexPct <= -0.02) {
                return new DanmuLine("大盘", pick(DanmuTexts.INDEX_DROP, rng), 0L);
            }
            if (indexPct >= 0.02) {
                return new DanmuLine("大盘", pick(DanmuTexts.INDEX_RISE, rng), 0L);
            }
        }
        boolean allCalm = true;
        List<Quote> bigUps = new ArrayList<>();
        List<Quote> bigDowns = new ArrayList<>();
        List<Quote> minorUps = new ArrayList<>();
        List<Quote> minorDowns = new ArrayList<>();
        for (Quote q : board.getQuotes().values()) {
            if (q.isHalted() || StockDefs.isEtf(q.getStockId())) {
                continue;
            }
            double pct = q.dayChangePct();
            double abs = Math.abs(pct);
            if (abs > 0.05) {
                (pct > 0 ? bigUps : bigDowns).add(q);
            } else if (abs > 0.03) {
                (pct > 0 ? minorUps : minorDowns).add(q);
            } else if (abs >= 0.01) {
                allCalm = false;
            }
        }
        // ④ 暴涨暴跌、⑤ 小级别急动：焦点票在同类里随机取（见上：不能让弹幕总落在同一只票上）
        if (!bigUps.isEmpty()) {
            Quote focus = bigUps.get(rng.nextInt(bigUps.size()));
            return new DanmuLine("急拉", pickStockFlavor(focus, DanmuTexts.RALLY, rng), focus.getStockId());
        }
        if (!bigDowns.isEmpty()) {
            Quote focus = bigDowns.get(rng.nextInt(bigDowns.size()));
            return new DanmuLine("跳水", pickStockFlavor(focus, DanmuTexts.DIVE, rng), focus.getStockId());
        }
        if (!minorUps.isEmpty()) {
            Quote focus = minorUps.get(rng.nextInt(minorUps.size()));
            return new DanmuLine("急拉", pickStockFlavor(focus, DanmuTexts.RALLY_MINOR, rng), focus.getStockId());
        }
        if (!minorDowns.isEmpty()) {
            Quote focus = minorDowns.get(rng.nextInt(minorDowns.size()));
            return new DanmuLine("跳水", pickStockFlavor(focus, DanmuTexts.DIVE_MINOR, rng), focus.getStockId());
        }
        // ⑤ 横盘冷门
        if (allCalm) {
            return new DanmuLine("清淡", pick(DanmuTexts.FLAT, rng), 0L);
        }
        return null;
    }

    /**
     * 命中且通过节流才投递；未命中、被冷却挡下、或推送不可用一律静默。
     *
     * <p>节流是"人机味"的主要解药：旧版每跳最多一条、且同一天同一句能连着来八遍。
     * 弹幕不写库、不影响行情，所以挡掉几条不改变任何可复现结果（掷骰仍按跳派生）。
     */
    public void maybePush(long userId, QuoteBoard board) {
        PushService push = pushProvider.getIfAvailable();
        if (push == null) {
            return;
        }
        int tick = board.getTickIndex();
        // ① 每只票各自的流：热门的票话多、冷门的票偶尔一句（真实的股吧就是这样）
        for (Quote q : board.getQuotes().values()) {
            if (q.isHalted() || StockDefs.isEtf(q.getStockId())) {
                continue;
            }
            long stockId = q.getStockId();
            // 每只票一条自己的随机流：24 只票共用一条流会让"谁在说话"绑在同一拍上，
            // 看上去是全场一起刷屏；分开之后各说各的，节奏才像真的。
            Random rng = WorldRandom.of(userId, "danmu" + tick + "." + stockId);
            // 情绪状态机先走一步：不管这一跳说不说话，情绪都要按行情累积（否则"隔几跳才说"
            // 的票情绪永远停在 0，说话时抽到的还是万金油闲聊）
            mood.update(userId, stockId, q.dayChangePct());
            if (!throttle.dueForSpeech(userId, stockId, tick, chatterProbability(q), rng)) {
                continue;
            }
            DanmuLine line = pickLineFor(userId, q, board, rng, mood.of(userId, stockId));
            if (!throttle.allow(userId, tick, line)) {
                continue;
            }
            long seq = history.remember(userId, line, tick);
            push.pushDanmu(userId, payload(line, seq, tick));
        }
        // ② 一条不点名的大盘闲聊：每个股吧都看得见（指数涨跌、全场清淡这类）
        Random marketRng = WorldRandom.of(userId, "danmu" + tick + ".market");
        if (marketRng.nextDouble() < MARKET_LINE_P) {
            DanmuLine market = pickLine(userId, board, marketRng);
            if (market != null && throttle.allow(userId, tick, market)) {
                long seq = history.remember(userId, market, tick);
                push.pushDanmu(userId, payload(market, seq, tick));
            }
        }
    }

    /**
     * 事件跟读（2026-10-25）：一条消息落地后，股吧里立刻有人接着这条消息说话。
     *
     * <p>为什么不让随机流自己"碰巧"聊到事件：原来的弹幕只认行情快照（涨跌幅、封板、指数），
     * 消息中心里写着"某公司被立案调查"，股吧里却还在聊"这票明天怎么看"——两条信息流各说各的。
     * 这条口子把事件标题塞进股吧，玩家读到的是"同一件事的两种说法"。
     *
     * <p>独立随机流（盐 {@code evdanmu}）不消费主 tick 的 rng，行情与事件的确定性不受影响；
     * 仍然走 {@link #allow} 的按票冷却，不会因为一天十条消息就把股吧刷成播报栏。
     *
     * @param stockId  焦点股（0 = 不点名的大盘闲聊，每个股吧都看得见）
     * @param positive 利好还是利空，决定抽哪一组跟读文案
     */
    public void pushEventReaction(long userId, long stockId, String eventTitle, boolean positive,
                                  int tick, long worldSeed, int day) {
        PushService push = pushProvider.getIfAvailable();
        if (push == null || eventTitle == null || eventTitle.isBlank()) {
            return;
        }
        Random rng = WorldRandom.of(worldSeed, "evdanmu" + day + "." + tick + "." + stockId);
        if (rng.nextDouble() >= EVENT_REACTION_P) {
            return;
        }
        String title = eventTitle.length() > EVENT_TITLE_MAX
                ? eventTitle.substring(0, EVENT_TITLE_MAX) + "…" : eventTitle;
        String text = pick(positive ? DanmuTexts.EVENT_GOOD : DanmuTexts.EVENT_BAD, rng)
                .replace("{title}", title);
        DanmuLine line = new DanmuLine("事件", text, stockId);
        if (!throttle.allow(userId, tick, line)) {
            return;
        }
        long seq = history.remember(userId, line, tick);
        push.pushDanmu(userId, payload(line, seq, tick));
    }

    /**
     * 这只票这一跳"有人说话"的概率：冷门基准 35%，涨得越多话越多，封板再加一档。
     *
     * <p>这就是"热点票的股吧永远比冷门票热闹"的量化版——玩家抱怨"每只票尤其热点票应该
     * 每时每刻都有好多条弹幕"，而冷门票也该有人问一句"这票怎么不动"。
     */
    static double chatterProbability(Quote q) {
        double heat = Math.min(1.0, Math.abs(q.dayChangePct()) / 0.08);
        double p = CHATTER_BASE_P + CHATTER_HOT_GAIN * heat;
        if (q.getSealed() != SealState.NONE) {
            p += CHATTER_SEAL_BONUS;
        }
        return Math.min(0.9, p);
    }

    /**
     * 这只票这一跳该轮到他说话了没——按"下一次发言时刻"排期，间隔服从指数分布。
     *
     * <p><b>为什么不用"每跳掷骰"</b>：那样出来的间隔是几何分布，会成团（连着两三条），
     * 看上去就是"一轮一轮的"；而且同类别冷却再叠一层，节奏会固定成"隔两跳一条"，
     * 更像机关枪不像人。这里改成给每只票排一个随机的"下次发言跳号"，
     * 间隔在 1~几跳之间随机，连着来与隔很久来都会出现——节奏才是活的。
     */

    /**
     * 一条<b>关于某只票</b>的弹幕：类别按这只票自己的状态选，文案走三级混抽。
     *
     * <p>涨跌之外一律落到"闲聊"——这才是股吧里绝大多数帖子（这票明天怎么看、主力在干嘛、
     * 我是不是该割了），否则每只票的股吧除了涨跌播报就没别的了。
     */
    static DanmuLine pickLineFor(Quote q, Random rng) {
        return pickLineFor(0L, q, null, rng, 0.0);
    }

    /**
     * 带情绪/纪元/时段的个股级弹幕（2026-12-05，spec 附录 A.4）。
     *
     * <p>闲聊不再是"万金油一池"，按下面的顺序逐层加权（每次掷骰都消费一个 double，
     * 保证同 seed 的序列与池子内容无关）：
     * <ol>
     *   <li>连板（limitUpStreak ≥ 2）且不在封板态 → 旺旺队；</li>
     *   <li>情绪极端（{@link DanmuMood}）→ 恐慌/愤怒/贪婪/喊单，概率 {@link #MOOD_MIX}；</li>
     *   <li>平静 → 自嘲/归因外盘；</li>
     *   <li>纪元基调（当前纪元）概率 {@link #ERA_MIX}；</li>
     *   <li>时段（早盘/盘中/尾盘）概率 {@link #TIME_MIX}；</li>
     *   <li>兜底：原来的 380 条闲聊。</li>
     * </ol>
     *
     * <p>静态 + 情绪值当参数：这样纯函数单测不必装配 Spring，同 seed 同结果也更好证。
     *
     * @param board     可为空（纯函数单测路径），为空时跳过纪元与时段
     * @param moodValue 该票当前情绪值（{@link DanmuMood#of}）
     */
    static DanmuLine pickLineFor(long userId, Quote q, QuoteBoard board, Random rng, double moodValue) {
        double chg = q.dayChangePct();
        double abs = Math.abs(chg);
        // 票在动的时候也常有闲话：先掷一次决定"说涨跌"还是"说闲话"（横盘的票不必掷，直接说闲话）
        boolean moving = q.getSealed() != SealState.NONE || abs > 0.03;
        boolean chatter = !moving || rng.nextDouble() < CHATTER_MIX_WHEN_MOVING;
        if (q.getSealed() == SealState.UP && !chatter) {
            return new DanmuLine("涨停", pickStockFlavor(q, DanmuTexts.LIMIT_UP, rng), q.getStockId());
        }
        if (q.getSealed() == SealState.DOWN && !chatter) {
            return new DanmuLine("跌停", pickStockFlavor(q, DanmuTexts.LIMIT_DOWN, rng), q.getStockId());
        }
        if (abs > 0.05 && !chatter) {
            return chg > 0
                    ? new DanmuLine("急拉", pickStockFlavor(q, DanmuTexts.RALLY, rng), q.getStockId())
                    : new DanmuLine("跳水", pickStockFlavor(q, DanmuTexts.DIVE, rng), q.getStockId());
        }
        if (abs > 0.03 && !chatter) {
            return chg > 0
                    ? new DanmuLine("急拉", pickStockFlavor(q, DanmuTexts.RALLY_MINOR, rng), q.getStockId())
                    : new DanmuLine("跳水", pickStockFlavor(q, DanmuTexts.DIVE_MINOR, rng), q.getStockId());
        }
        return new DanmuLine("闲聊", pickChatter(q, board, rng, moodValue), q.getStockId());
    }

    /** 闲聊混抽：连板 → 情绪 → 纪元 → 时段 → 兜底闲聊池。 */
    private static String pickChatter(Quote q, QuoteBoard board, Random rng, double moodValue) {
        // 连板但此刻没封板（开板了）：旺旺队还在讨论
        if (q.getLimitUpStreak() >= STREAK_MIN && q.getSealed() == SealState.NONE) {
            return pickStockFlavor(q, DanmuTexts.SCENE_STREAK, rng);
        }
        String moodPool = moodPoolOf(moodValue, rng);
        double roll = rng.nextDouble();
        if (moodPool != null && roll < MOOD_MIX) {
            return pickStockFlavor(q, DanmuTexts.emotionPool(moodPool), rng);
        }
        if (board != null && board.getCurrentEra() != null && roll < MOOD_MIX + ERA_MIX) {
            return pickStockFlavor(q, DanmuTexts.eraTonePool(board.getCurrentEra().eraIndex()), rng);
        }
        if (board != null && roll < MOOD_MIX + ERA_MIX + TIME_MIX) {
            return pickStockFlavor(q, timePool(board.getTickIndex()), rng);
        }
        return pickStockFlavor(q, DanmuTexts.CHATTER, rng);
    }

    /**
     * 情绪值 → 情绪池名（null = 回退普通闲聊）。
     *
     * <p>用弹幕自己的 rng 在同侧两个池之间二选一：恐慌侧是「恐慌/愤怒」，贪婪侧是
     * 「贪婪/喊单」，平静是「自嘲/归因外盘」。这样同一只票连跌时不会每条都是"别跌了"，
     * 也会有人骂主力、有人自嘲。
     */
    static String moodPoolOf(double moodValue, Random rng) {
        if (moodValue <= DanmuMood.PANIC_AT) {
            return rng.nextBoolean() ? "EMO_PANIC" : "EMO_ANGER";
        }
        if (moodValue >= DanmuMood.GREED_AT) {
            return rng.nextBoolean() ? "EMO_GREED" : "EMO_CALL";
        }
        if (Math.abs(moodValue) <= DanmuMood.CALM_AT) {
            return rng.nextBoolean() ? "EMO_IRONY" : "EMO_EXTERNAL";
        }
        return null;
    }

    /** 时段池：早盘（tick < 15）/ 盘中（15~74）/ 尾盘（≥ 75）。 */
    static List<String> timePool(int tick) {
        if (tick < TIME_OPEN_TICKS) {
            return DanmuTexts.TIME_OPEN;
        }
        return tick < TIME_CLOSE_TICKS ? DanmuTexts.TIME_MID : DanmuTexts.TIME_CLOSE;
    }

    /**
     * 场景弹幕（2026-12-05，spec 附录 A.4 的「与机制联动」）：由其他服务主动调用，
     * 不是随机流碰巧聊到——"隔壁老王喊单了"必须紧跟着老王那条喊单出现，晚两跳就假了。
     *
     * <p>随机流按 userId 派生（与 {@link #maybePush} 同口径，调用方不必再去查 world_seed）；
     * 盐 {@code scenedanmu} 与主 tick 的 {@code danmu} 流、事件的 {@code evdanmu} 流都不撞，
     * 行情与弹幕的确定性互不影响。仍走 {@link #allow} 的按票冷却。
     *
     * @param stockId 焦点股（0 = 不点名的大盘闲聊）
     * @param scene   SCENE_STREAK / SCENE_BLOWUP / SCENE_IPO / SCENE_NPC_FOLLOW /
     *                SCENE_NPC_REVERSE / SCENE_SCRIPT
     * @param chance  本次触发开口的概率（0~1），由调用方按场景轻重给
     */
    public void pushScene(long userId, long stockId, String scene, double chance, int tick, int day) {
        PushService push = pushProvider.getIfAvailable();
        if (push == null || scene == null) {
            return;
        }
        List<String> pool = DanmuTexts.scenePool(scene);
        if (pool == null) {
            return;
        }
        Random rng = WorldRandom.of(userId, "scenedanmu" + day + "." + tick + "." + scene + "." + stockId);
        if (rng.nextDouble() >= chance) {
            return;
        }
        DanmuLine line = new DanmuLine(sceneCategory(scene), pick(pool, rng), stockId);
        if (!throttle.allow(userId, tick, line)) {
            return;
        }
        long seq = history.remember(userId, line, tick);
        push.pushDanmu(userId, payload(line, seq, tick));
    }

    /** 场景池名 → 前端展示用的类别（中文短词，与现有类别风格一致）。 */
    private static String sceneCategory(String scene) {
        return switch (scene) {
            case "SCENE_STREAK" -> "连板";
            case "SCENE_BLOWUP" -> "天台";
            case "SCENE_IPO" -> "打新";
            case "SCENE_NPC_FOLLOW", "SCENE_NPC_REVERSE" -> "跟单";
            case "SCENE_SCRIPT" -> "传闻";
            default -> "闲聊";
        };
    }

    /**
     * 记进本账户的弹幕历史并分配序号（内存态：弹幕不落库，重启后从头计）。
     *
     * <p>历史是"个股页能翻出这只票最近在聊什么"的唯一来源——前端原来只有 30 条全局环形缓冲，
     * 24 只票一分，个股页几乎总是空的（玩家反馈"股吧弹幕不会正常显示"）。
     */

    /**
     * 某只票的近期弹幕：这只票专属 + 不点名的大盘闲聊（按 seq 升序，最新在后）。
     *
     * <p>与前端 {@code forumPosts} 的过滤口径一致（"在说这只票的 + 不点名的大盘闲聊"）。
     */

    /**
     * 冷却判定与记账（同一只票上同步，跨票互不影响）。
     * 包内可见是为了让节流规则能被直接单测——它关系到"刷屏"这个玩家投诉点，
     * 不能只靠"看起来少了一点"来验收。
     *
     * <p>冷却按<b>票</b>算（2026-10-20）：每只票有自己的股吧、各有各的刷屏节奏。
     * 早年是整个账户一把锁（任意两条隔 3 跳），结果全市场一天只出三十来条。
     */

    /** 下发载荷：带上类别与焦点股，个股页的股吧才分得出"在说谁"。 */
    static String payload(DanmuLine line) {
        return payload(line, 0L, 0);
    }

    /** 下发载荷（带本账户内序号与跳号）：前端据此把实时推送与历史接口拉回来的条目去重合并。 */
    static String payload(DanmuLine line, long seq, int tick) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("seq", seq);
        body.put("tick", tick);
        body.put("category", line.category());
        body.put("stockId", line.stockId());
        body.put("text", line.text());
        return MAPPER.writeValueAsString(body);
    }

    /** 单个用户的单只票的节流与排期状态。 */

    /**
     * 个股级触发的三级混抽：50% 该股专属 → 25% 所属板块 → 25% 全局类别池。
     * 无论是否命中都消费一个 double，保证同 seed 的抽文案序列与池子内容无关。
     */
    private static String pickStockFlavor(Quote focus, List<String> globalPool, Random rng) {
        double roll = rng.nextDouble();
        if (roll < 0.5 && StockPersonas.has(focus.getStockId())) {
            return pick(StockPersonas.byId(focus.getStockId()).danmu(), rng);
        }
        if (roll < 0.75) {
            return pick(DanmuTexts.sectorPool(StockDefs.byId(focus.getStockId()).sector()), rng);
        }
        return pick(globalPool, rng);
    }

    /** 从类别池随机抽一条文案（非空池，nextIndex 恒在界内）。 */
    private static String pick(List<String> pool, Random rng) {
        return pool.get(rng.nextInt(pool.size()));
    }
}