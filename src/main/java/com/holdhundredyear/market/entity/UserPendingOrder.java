package com.holdhundredyear.market.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 限价挂单（2026-12-05）：当日有效，收盘未成交即作废。
 *
 * <p>冻结口径见 schema.sql 的表注释：买单冻结 {@code sys_user.frozen_cash}，
 * 卖单冻结 {@code user_position.available_shares}；两边都不动 balance / shares，
 * 净资产与市值口径不受挂单影响。
 */
@Data
@TableName("user_pending_order")
public class UserPendingOrder {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long stockId;

    /** BUY / SELL。 */
    private String side;

    /** 委托限价（与成交价同精度：股票 2 位、ETF 3 位）。 */
    private BigDecimal limitPrice;

    /** 委托股数（整手）。 */
    private Integer shares;

    /** 已成交股数；等于 shares 时 status 转 FILLED。 */
    private Integer filledShares;

    /** PENDING / FILLED / CANCELLED / EXPIRED / VOIDED。 */
    private String status;

    private Integer gameDay;

    private Integer createdTick;

    private LocalDateTime createdAt;

    /** 尚未成交的股数（撤单/作废时退回的就是这个数）。 */
    public int remainingShares() {
        return shares - filledShares;
    }
}
