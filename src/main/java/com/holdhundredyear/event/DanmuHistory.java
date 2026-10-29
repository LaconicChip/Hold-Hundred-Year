package com.holdhundredyear.event;

import com.holdhundredyear.event.DanmuService.DanmuLine;
import com.holdhundredyear.event.DanmuService.DanmuPost;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按账户保留的弹幕历史（纯内存，不落库，重启从头计）。
 *
 * <p>这是"个股页能翻出这只票最近在聊什么"的唯一来源——前端原来只有 30 条全局环形缓冲，
 * 24 只票一分，个股页几乎总是空的（玩家反馈"股吧弹幕不会正常显示"）。
 *
 * <p>序号由这里统一发：前端拿它去重（WS 实时推的那条与历史接口拉回来的那条是同一条），
 * 也用它做"最新在上"的排序依据。所以**后端序号是唯一真源**，别在前端另起一套。
 */
@Component
class DanmuHistory {

    /** 每只票保留的历史弹幕条数（内存态，够个股页翻一屏）。 */
    static final int HISTORY_PER_STOCK = 80;
    /** 大盘闲聊保留条数：每只票的股吧都带着它们。 */
    static final int HISTORY_MARKET = 20;

    /** per-user 弹幕历史（内存态）：个股页要能翻出"这只票最近在聊什么"。 */
    private final Map<Long, UserDanmu> histories = new ConcurrentHashMap<>();

    /** 记进本账户的弹幕历史并分配序号。 */
    long remember(long userId, DanmuLine line, int tick) {
        UserDanmu history = histories.computeIfAbsent(userId, key -> new UserDanmu());
        synchronized (history) {
            long seq = ++history.seq;
            DanmuPost post = new DanmuPost(seq, line.category(), line.text(), line.stockId(), tick);
            if (line.stockId() > 0) {
                Deque<DanmuPost> queue = history.byStock.computeIfAbsent(line.stockId(), key -> new ArrayDeque<>());
                queue.addLast(post);
                while (queue.size() > HISTORY_PER_STOCK) {
                    queue.removeFirst();
                }
            } else {
                history.market.addLast(post);
                while (history.market.size() > HISTORY_MARKET) {
                    history.market.removeFirst();
                }
            }
            return seq;
        }
    }

    /**
     * 某只票的近期弹幕：这只票专属 + 不点名的大盘闲聊（按 seq 升序，最新在后）。
     *
     * <p>与前端 {@code forumPosts} 的过滤口径一致（"在说这只票的 + 不点名的大盘闲聊"）。
     */
    List<DanmuPost> recentFor(long userId, long stockId, int limit) {
        UserDanmu history = histories.get(userId);
        if (history == null) {
            return List.of();
        }
        synchronized (history) {
            List<DanmuPost> all = new ArrayList<>(history.byStock.getOrDefault(stockId, new ArrayDeque<>()));
            all.addAll(history.market);
            all.sort(Comparator.comparingLong(DanmuPost::seq));
            int from = Math.max(0, all.size() - Math.max(1, limit));
            return List.copyOf(all.subList(from, all.size()));
        }
    }

    /** 单个用户的弹幕历史（内存态）：每股最近若干条 + 大盘闲聊若干条。 */
    private static final class UserDanmu {
        /** 本账户内自增序号（前端据此去重与排序）。 */
        private long seq;
        /** stockId → 该票的弹幕（焦点票专属）。 */
        private final Map<Long, Deque<DanmuPost>> byStock = new HashMap<>();
        /** 不点名的大盘闲聊：每只票的股吧都带着它们。 */
        private final Deque<DanmuPost> market = new ArrayDeque<>();
    }
}
