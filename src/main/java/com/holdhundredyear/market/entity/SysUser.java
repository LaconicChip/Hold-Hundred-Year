package com.holdhundredyear.market.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("sys_user")
public class SysUser {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private String username;

    @ToString.Exclude
    private String password;

    private BigDecimal balance;

    private BigDecimal debt;

    /** 高利贷未清余额（与融资债分列：担保比例只读 debt，净资产读两者之和）。 */
    private BigDecimal sharkDebt;

    /**
     * 挂买单冻结的资金（2026-12-05 限价挂单）。
     * <p>刻意与 {@link #balance} 分列：balance 保持"总现金"语义，净资产 = balance + 市值 − 负债
     * 才不会因为挂单而缩水。可用现金 = balance − frozen_cash（只在挂单校验里用）。
     */
    private BigDecimal frozenCash;

    private LocalDateTime createdAt;
}
