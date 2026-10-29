package com.holdhundredyear.trade;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.holdhundredyear.event.NotifyPublisher;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.content.SharkLines;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.market.entity.LoanRecord;
import com.holdhundredyear.market.entity.SysUser;
import com.holdhundredyear.market.entity.TradeRecord;
import com.holdhundredyear.market.entity.UserPosition;
import com.holdhundredyear.market.entity.UserSharkLoan;
import com.holdhundredyear.market.mapper.LoanRecordMapper;
import com.holdhundredyear.market.mapper.SysUserMapper;
import com.holdhundredyear.market.mapper.TradeRecordMapper;
import com.holdhundredyear.market.mapper.UserPositionMapper;
import com.holdhundredyear.market.mapper.UserSharkLoanMapper;
import com.holdhundredyear.market.quote.Quote;
import com.holdhundredyear.market.quote.QuoteBoard;
import com.holdhundredyear.world.WorldRandom;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * 高利贷的日终结算与台账冲账：计息滚存 → 到期清算（现金优先、不足强卖）→ 节点播报。
 *
 * <p>台账是唯一权威：{@code sys_user.shark_debt} 永远由 {@link #syncBalance} 从未清各笔重算，
 * 不做手工加减。强卖与 {@code MarginService.liquidate} 同一套跳过规则（停牌 / 跌停封死 /
 * 可卖 0），区别只在还的是高利贷、目标清零而不是回到担保比例线。
 *
 * <p>{@link #settleDay} 由收盘结算在锁内事务里调用，自身不加锁、不开新事务。
 */
@Component
class SharkSettlement {

    private final UserSharkLoanMapper sharkLoanMapper;
    private final UserPositionMapper userPositionMapper;
    private final SysUserMapper sysUserMapper;
    private final TradeRecordMapper tradeRecordMapper;
    private final LoanRecordMapper loanRecordMapper;
    private final NotifyPublisher notifyPublisher;

    SharkSettlement(UserSharkLoanMapper sharkLoanMapper, UserPositionMapper userPositionMapper,
                    SysUserMapper sysUserMapper, TradeRecordMapper tradeRecordMapper,
                    LoanRecordMapper loanRecordMapper, NotifyPublisher notifyPublisher) {
        this.sharkLoanMapper = sharkLoanMapper;
        this.userPositionMapper = userPositionMapper;
        this.sysUserMapper = sysUserMapper;
        this.tradeRecordMapper = tradeRecordMapper;
        this.loanRecordMapper = loanRecordMapper;
        this.notifyPublisher = notifyPublisher;
    }

    /**
     * 收盘结算调用（{@code SettlementService.settle} 在融资计息之后、追保强平之前）。
     * 三步：① 各笔按账龄取档计息并滚入本金；② 到期（{@code dueDay <= day}）的笔先扣现金、
     * 不足则强制卖出持仓冲账；③ 按最紧急的程度挑一条台词播报。
     * 全程只改传入的 user / positions（与 {@code MarginService.liquidate} 同一套原地改账约定），
     * 调用方随后重算净资产再评价与快照。
     */
    void settleDay(long userId, int day, SysUser user, List<UserPosition> positions,
                   QuoteBoard board, GameMode mode, long worldSeed) {
        List<UserSharkLoan> loans = openLoans(userId);
        if (loans.isEmpty()) {
            syncBalance(user, loans);
            return;
        }
        // ① 计息（利滚利：利息进余额，明天按更大的基数再算）
        BigDecimal interest = BigDecimal.ZERO;
        boolean rateSteppedUp = false;
        for (UserSharkLoan loan : loans) {
            // 涨档是玩家唯一该被打扰的时刻之一：今天这一档和昨天不一样
            if (day > loan.getStartDay()
                    && SharkService.annualRateAt(loan, day) != SharkService.annualRateAt(loan, day - 1)) {
                rateSteppedUp = true;
            }
            BigDecimal add = SharkService.dailyInterestOf(loan.getBalance(),
                    SharkService.annualRateAt(loan, day), mode);
            if (add.signum() <= 0) {
                continue;
            }
            loan.setBalance(loan.getBalance().add(add));
            sharkLoanMapper.updateById(loan);
            interest = interest.add(add);
        }
        if (interest.signum() > 0) {
            syncBalance(user, loans);
            sysUserMapper.updateById(user);
            insertLoan(userId, SharkService.TYPE_INTEREST, interest, SharkService.sharkOf(user), day);
        }

        // ② 到期清算：现金优先，不足则按市值从大到小强卖（停牌 / 跌停封死 / T+1 未解冻跳过）
        boolean forced = false;
        boolean clearedDue = false;
        boolean overdue = false;
        for (UserSharkLoan loan : loans) {
            if (loan.getDueDay() > day) {
                continue;
            }
            repayFromCash(user, loan);
            if (loan.getBalance().signum() > 0) {
                forced |= forceSellFor(userId, day, user, loan, positions, board);
            }
            if (loan.getBalance().signum() <= 0) {
                loan.setStatus(SharkService.STATUS_REPAID);
                clearedDue = true;
            } else {
                loan.setStatus(SharkService.STATUS_OVERDUE);
                overdue = true;
            }
            sharkLoanMapper.updateById(loan);
        }
        syncBalance(user, loans);
        sysUserMapper.updateById(user);

        // ③ 播报：只在"事情变了"的节点打扰玩家，一天最多一条。
        //    优先级：到期强卖 > 逾期 > 到期结清 > 临近到期（剩 3 天 / 剩 1 天）> 利率涨档。
        //    平时静默——利息照滚、流水照记，但不再每天推一条催债（实测一局能刷十几条）。
        int daysToNearestDue = Integer.MAX_VALUE;
        for (UserSharkLoan loan : loans) {
            if (!SharkService.STATUS_REPAID.equals(loan.getStatus()) && loan.getDueDay() > day) {
                daysToNearestDue = Math.min(daysToNearestDue, loan.getDueDay() - day);
            }
        }
        Random rng = WorldRandom.of(worldSeed, "shark" + day);
        SharkLines.Scene scene = null;
        String title = null;
        if (forced) {
            scene = SharkLines.Scene.LIQUIDATED;
            title = "高利贷到期清算";
        } else if (overdue) {
            scene = SharkLines.Scene.OVERDUE;
            title = "高利贷逾期";
        } else if (clearedDue) {
            scene = SharkLines.Scene.DUE_TODAY;
            title = "高利贷到期结清";
        } else if (daysToNearestDue == 3 || daysToNearestDue == 1) {
            scene = SharkLines.Scene.DUE_SOON;
            title = "高利贷临近到期";
        } else if (rateSteppedUp) {
            scene = SharkLines.Scene.CHATTER;
            title = "高利贷涨息";
        }
        if (scene != null) {
            String line = SharkLines.pick(scene, rng) + " 未清余额 " + SharkService.money(SharkService.sharkOf(user))
                    + " 元，今日利息 " + SharkService.money(interest) + " 元。";
            if (forced || overdue) {
                // 到期强卖与逾期是"刀已经落下来"，弹窗暂停让玩家看清楚少了什么
                notifyPublisher.alert(userId, day, title, line, null);
            } else {
                notifyPublisher.system(userId, day, title, line, null);
            }
        }
    }

    // ---- 内部：现金冲账 / 强卖 / 台账同步 ----

    /** 现金还高利贷：还到现金见底或本笔清零为止。 */
    private void repayFromCash(SysUser user, UserSharkLoan loan) {
        BigDecimal paid = user.getBalance().min(loan.getBalance());
        if (paid.signum() <= 0) {
            return;
        }
        user.setBalance(user.getBalance().subtract(paid));
        loan.setBalance(loan.getBalance().subtract(paid));
    }

    /**
     * 到期强卖：持仓按市值从大到小逐笔卖出，净额先入账再冲本笔余额——
     * 与 {@code MarginService.liquidate} 同一套跳过规则（停牌 / 跌停封死 / 可卖 0 跳过），
     * 区别只在还的是高利贷、目标清零而不是回到担保比例线。
     */
    private boolean forceSellFor(long userId, int day, SysUser user, UserSharkLoan loan,
                                 List<UserPosition> positions, QuoteBoard board) {
        List<UserPosition> targets = positions.stream()
                .filter(position -> position.getShares() > 0)
                .sorted(Comparator.comparing((UserPosition position) ->
                                BigDecimal.valueOf(board.quote(position.getStockId()).getCurrent())
                                        .multiply(BigDecimal.valueOf(position.getShares())))
                        .reversed())
                .toList();
        boolean sold = false;
        for (UserPosition position : targets) {
            if (loan.getBalance().signum() <= 0) {
                break;
            }
            Quote quote = board.quote(position.getStockId());
            if (quote.isHalted() || !quote.canSell() || position.getAvailableShares() <= 0) {
                continue;
            }
            int shares = Math.min(position.getShares(), position.getAvailableShares());
            BigDecimal price = BigDecimal.valueOf(quote.getCurrent()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal amount = price.multiply(BigDecimal.valueOf(shares));
            BigDecimal commission = amount.multiply(BigDecimal.valueOf(GameConstants.COMMISSION_RATE))
                    .setScale(2, RoundingMode.HALF_UP)
                    .max(BigDecimal.valueOf(GameConstants.COMMISSION_MIN).setScale(2, RoundingMode.HALF_UP));
            BigDecimal tax = amount.multiply(BigDecimal.valueOf(GameConstants.STAMP_TAX_RATE))
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal net = amount.subtract(commission).subtract(tax);

            user.setBalance(user.getBalance().add(net));
            BigDecimal paid = user.getBalance().min(loan.getBalance());
            user.setBalance(user.getBalance().subtract(paid));
            loan.setBalance(loan.getBalance().subtract(paid));

            int remaining = position.getShares() - shares;
            if (remaining == 0) {
                userPositionMapper.deleteById(position.getId());
                position.setShares(0);
                position.setAvailableShares(0);
            } else {
                position.setShares(remaining);
                position.setAvailableShares(position.getAvailableShares() - shares);
                userPositionMapper.updateById(position);
            }
            insertTrade(userId, position.getStockId(), price, shares, amount, commission, tax, day,
                    TradeService.chartTickIndex(board));
            insertLoan(userId, SharkService.TYPE_LIQUIDATE, paid, SharkService.sharkOf(user), day);
            sold = true;
        }
        return sold;
    }

    /** 还款冲账：按到期日升序逐笔冲（先还到期近的），溢出的钱继续往后冲。原地改台账行。 */
    void applyRepayment(List<UserSharkLoan> loans, BigDecimal amount, int day) {
        BigDecimal left = amount;
        for (UserSharkLoan loan : loans) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal paid = left.min(loan.getBalance());
            loan.setBalance(loan.getBalance().subtract(paid));
            left = left.subtract(paid);
            if (loan.getBalance().signum() <= 0) {
                loan.setStatus(SharkService.STATUS_REPAID);
            }
            sharkLoanMapper.updateById(loan);
        }
    }

    /** 台账是权威：sys_user.shark_debt 永远等于未清各笔之和，重算而非加减。 */
    void syncBalance(SysUser user, List<UserSharkLoan> loans) {
        BigDecimal sum = BigDecimal.ZERO;
        for (UserSharkLoan loan : loans) {
            if (!SharkService.STATUS_REPAID.equals(loan.getStatus())) {
                sum = sum.add(loan.getBalance());
            }
        }
        user.setSharkDebt(sum.setScale(2, RoundingMode.HALF_UP));
    }

    /** 未清台账（OPEN + OVERDUE），按到期日升序——还款与视图都用这个顺序。 */
    List<UserSharkLoan> openLoans(long userId) {
        return sharkLoanMapper.selectList(new LambdaQueryWrapper<UserSharkLoan>()
                .eq(UserSharkLoan::getUserId, userId)
                .in(UserSharkLoan::getStatus, List.of(SharkService.STATUS_OPEN, SharkService.STATUS_OVERDUE))
                .orderByAsc(UserSharkLoan::getDueDay)
                .orderByAsc(UserSharkLoan::getId));
    }

    void insertLoan(long userId, String type, BigDecimal amount, BigDecimal debtAfter, int day) {
        LoanRecord record = new LoanRecord();
        record.setUserId(userId);
        record.setLoanType(type);
        record.setAmount(amount);
        record.setDebtAfter(debtAfter);
        record.setGameDay(day);
        loanRecordMapper.insert(record);
    }

    private void insertTrade(long userId, long stockId, BigDecimal price, int shares, BigDecimal amount,
                             BigDecimal commission, BigDecimal tax, int day, int tickIndex) {
        TradeRecord record = new TradeRecord();
        record.setUserId(userId);
        record.setStockId(stockId);
        record.setTradeType("SELL");
        record.setPrice(price);
        record.setShares(shares);
        record.setAmount(amount);
        record.setCommission(commission);
        record.setTax(tax);
        record.setGameDay(day);
        record.setTickIndex(tickIndex);
        tradeRecordMapper.insert(record);
    }
}
