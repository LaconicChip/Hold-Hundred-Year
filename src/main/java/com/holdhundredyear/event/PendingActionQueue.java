package com.holdhundredyear.event;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按 userId 保存"到期待结算"的事件动作。
 *
 * <p>入队时已把文案/参数/真伪值全部预填，flush 阶段零掷骰；不持久化——重启即丢
 * （spec 授权，followup 不了了之），重开一局由 {@code GameEndService} 调
 * {@link #clear} 清理。
 */
@Component
class PendingActionQueue {

    /** 待办定时器种类：真伪翻面 / 报道反噬 / 冲高回落 / 连环补跌。 */
    enum PendingKind { TRUTH_REVEAL, REVEAL_SHOCK, REVERT_SHOCK, CHAIN_SHOCK }

    /** 待到期动作：入队时预填全部参数与真伪值（flush 零掷骰）。 */
    record PendingAction(PendingKind kind, long dueAbsTick, long messageId, long stockId,
                         boolean marketWide, double pct, String title, String content,
                         String truthValue) {
    }

    private final Map<Long, List<PendingAction>> byUser = new ConcurrentHashMap<>();

    void add(long userId, PendingAction action) {
        byUser.computeIfAbsent(userId, key -> Collections.synchronizedList(new ArrayList<>())).add(action);
    }

    /** 冲击类待办：每股一条（MARKET 为 marketWide 单条）。 */
    void addShock(long userId, PendingKind kind, List<Long> stockIds,
                  boolean marketWide, long due, double pct) {
        for (Long stockId : stockIds) {
            add(userId, new PendingAction(kind, due, 0L, stockId, marketWide, pct, null, null, null));
        }
    }

    /** 取出所有已到期动作并移除；未到期的保留。 */
    List<PendingAction> drainDue(long userId, long absTick) {
        List<PendingAction> pendings = byUser.get(userId);
        if (pendings == null) {
            return List.of();
        }
        List<PendingAction> due = new ArrayList<>();
        synchronized (pendings) {
            Iterator<PendingAction> it = pendings.iterator();
            while (it.hasNext()) {
                PendingAction action = it.next();
                if (action.dueAbsTick() <= absTick) {
                    due.add(action);
                    it.remove();
                }
            }
        }
        return due;
    }

    void clear(long userId) {
        byUser.remove(userId);
    }
}
