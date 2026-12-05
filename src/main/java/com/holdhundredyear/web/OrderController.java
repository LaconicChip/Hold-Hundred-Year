package com.holdhundredyear.web;

import com.holdhundredyear.common.R;
import com.holdhundredyear.game.model.dto.PendingOrderDTO;
import com.holdhundredyear.game.model.dto.PlaceOrderDTO;
import com.holdhundredyear.trade.PendingOrderService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 限价挂单接口（2026-12-05）：下单 / 撤单 / 查当日挂单。
 * 业务拒绝经 BizException 统一转为 400 + R.fail(ErrorCode)。
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final PendingOrderService pendingOrderService;

    public OrderController(PendingOrderService pendingOrderService) {
        this.pendingOrderService = pendingOrderService;
    }

    /** 挂单：冻结资金或可卖股数后落一条 PENDING。 */
    @PostMapping
    public R<PendingOrderDTO> place(@AuthenticationPrincipal Long userId, @Valid @RequestBody PlaceOrderDTO dto) {
        return R.ok(pendingOrderService.place(userId, dto));
    }

    /** 撤单：退回尚未成交部分的冻结。已成交/已作废的单子撤不掉。 */
    @DeleteMapping("/{orderId}")
    public R<Void> cancel(@AuthenticationPrincipal Long userId, @PathVariable long orderId) {
        pendingOrderService.cancel(userId, orderId);
        return R.ok();
    }

    /** 当日仍挂着的单子。 */
    @GetMapping
    public R<List<PendingOrderDTO>> list(@AuthenticationPrincipal Long userId) {
        return R.ok(pendingOrderService.list(userId));
    }
}
