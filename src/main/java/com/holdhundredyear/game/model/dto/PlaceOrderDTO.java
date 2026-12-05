package com.holdhundredyear.game.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

/** 限价挂单请求体（2026-12-05）。side 只认 BUY / SELL。 */
@Data
public class PlaceOrderDTO {

    @NotNull(message = "股票不能为空")
    private Long stockId;

    @NotBlank(message = "买卖方向不能为空")
    private String side;

    @NotNull(message = "限价不能为空")
    private BigDecimal limitPrice;

    @NotNull(message = "委托数量不能为空")
    private Integer shares;
}
