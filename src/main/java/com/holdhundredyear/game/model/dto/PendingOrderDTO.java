package com.holdhundredyear.game.model.dto;

import lombok.Data;

import java.math.BigDecimal;

/** 挂单列表项（2026-12-05）：只带前端渲染一行所需的字段。 */
@Data
public class PendingOrderDTO {

    private Long id;

    private Long stockId;

    private String stockName;

    /** BUY / SELL。 */
    private String side;

    private BigDecimal limitPrice;

    /** 委托股数。 */
    private Integer shares;

    /** 已成交股数。 */
    private Integer filledShares;

    /** PENDING / FILLED / CANCELLED / EXPIRED / VOIDED。 */
    private String status;

    private Integer gameDay;

    /** 现价（方便前端显示"离成交还差多少"）。 */
    private Double currentPrice;
}
