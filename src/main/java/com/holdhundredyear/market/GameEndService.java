package com.holdhundredyear.market;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.holdhundredyear.common.BizException;
import com.holdhundredyear.common.ErrorCode;
import com.holdhundredyear.event.EventFactory;
import com.holdhundredyear.event.NpcService;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.model.dto.GameResultDTO;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.game.model.enums.MarketState;
import com.holdhundredyear.market.entity.GameEvent;
import com.holdhundredyear.market.entity.StockDailyBar;
import com.holdhundredyear.market.entity.LoanRecord;
import com.holdhundredyear.market.entity.SysUser;
import com.holdhundredyear.market.entity.TradeRecord;
import com.holdhundredyear.market.entity.UserDailySnapshot;
import com.holdhundredyear.market.entity.UserEra;
import com.holdhundredyear.market.entity.UserGameState;
import com.holdhundredyear.market.entity.UserIpoRecord;
import com.holdhundredyear.market.entity.UserMessage;
import com.holdhundredyear.market.entity.UserPosition;
import com.holdhundredyear.market.entity.UserScriptDay;
import com.holdhundredyear.market.entity.UserSharkLoan;
import com.holdhundredyear.market.entity.UserStockState;
import com.holdhundredyear.market.entity.UserTitle;
import com.holdhundredyear.market.mapper.GameEventMapper;
import com.holdhundredyear.market.mapper.StockDailyBarMapper;
import com.holdhundredyear.market.mapper.LoanRecordMapper;
import com.holdhundredyear.market.mapper.SysUserMapper;
import com.holdhundredyear.market.mapper.TradeRecordMapper;
import com.holdhundredyear.market.mapper.UserDailySnapshotMapper;
import com.holdhundredyear.market.mapper.UserEraMapper;
import com.holdhundredyear.market.mapper.UserGameStateMapper;
import com.holdhundredyear.market.mapper.UserIpoRecordMapper;
import com.holdhundredyear.market.mapper.UserMessageMapper;
import com.holdhundredyear.market.mapper.UserPositionMapper;
import com.holdhundredyear.market.mapper.UserScriptDayMapper;
import com.holdhundredyear.market.mapper.UserSharkLoanMapper;
import com.holdhundredyear.market.mapper.UserStockStateMapper;
import com.holdhundredyear.market.mapper.UserTitleMapper;
import com.holdhundredyear.trade.CorporateActionService;
import com.holdhundredyear.trade.SharkService;
import com.holdhundredyear.world.WorldSeeder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 终局结算页与重开（Phase 7.2，spec §12 /api/game/result 与 /api/game/restart）。
 * result 只读无锁：终局快照（game_day = endDay 的 user_daily_snapshot）为唯一数据源，
 * 排行榜 NPC 行解析自其 npc_assets_json，玩家行以终局净资产追加、按资产降序。
 * restart 采用与 MarginService.borrow 相同的世界锁 + TransactionTemplate 锁内提交
 * 协议：事务内校验终局、逐表清空用户游戏数据、重置存档行与 game_state（含 null 字段
 * 须用 LambdaUpdateWrapper 显式 set，updateById 会跳过 null）、以新种子重播种世界；
 * 行情板缓存在事务提交后、锁内 evict，下次访问从重置后的落库行重建。
 *
 * <p>"再来一局"是<b>覆盖当前存档</b>（用户 2026-10-21 选定）：新开的一份请从存档架
 * "新建存档"走 {@code SaveService.create}，两者不混用。
 */
@Service
public class GameEndService {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final UserGameStateMapper userGameStateMapper;
    private final SysUserMapper sysUserMapper;
    private final UserPositionMapper userPositionMapper;
    private final UserStockStateMapper userStockStateMapper;
    private final UserDailySnapshotMapper userDailySnapshotMapper;
    private final UserMessageMapper userMessageMapper;
    private final LoanRecordMapper loanRecordMapper;
    private final TradeRecordMapper tradeRecordMapper;
    private final UserEraMapper userEraMapper;
    private final UserScriptDayMapper userScriptDayMapper;
    private final UserSharkLoanMapper userSharkLoanMapper;
    private final UserIpoRecordMapper userIpoRecordMapper;
    private final UserTitleMapper userTitleMapper;
    private final GameEventMapper gameEventMapper;
    private final StockDailyBarMapper stockDailyBarMapper;
    private final QuoteBoardRegistry quoteBoardRegistry;
    private final WorldSeeder worldSeeder;
    private final EventFactory eventFactory;
    private final NpcService npcService;
    private final CorporateActionService corporateActionService;
    private final TransactionTemplate transactionTemplate;

    public GameEndService(UserGameStateMapper userGameStateMapper,
                          SysUserMapper sysUserMapper,
                          UserPositionMapper userPositionMapper,
                          UserStockStateMapper userStockStateMapper,
                          UserDailySnapshotMapper userDailySnapshotMapper,
                          UserMessageMapper userMessageMapper,
                          LoanRecordMapper loanRecordMapper,
                          TradeRecordMapper tradeRecordMapper,
                          UserEraMapper userEraMapper,
                          UserScriptDayMapper userScriptDayMapper,
                          UserIpoRecordMapper userIpoRecordMapper,
                          UserTitleMapper userTitleMapper,
                          GameEventMapper gameEventMapper,
                          StockDailyBarMapper stockDailyBarMapper,
                          UserSharkLoanMapper userSharkLoanMapper,
                          QuoteBoardRegistry quoteBoardRegistry,
                          WorldSeeder worldSeeder,
                          EventFactory eventFactory,
                          NpcService npcService,
                          CorporateActionService corporateActionService,
                          PlatformTransactionManager transactionManager) {
        this.userGameStateMapper = userGameStateMapper;
        this.sysUserMapper = sysUserMapper;
        this.userPositionMapper = userPositionMapper;
        this.userStockStateMapper = userStockStateMapper;
        this.userDailySnapshotMapper = userDailySnapshotMapper;
        this.userMessageMapper = userMessageMapper;
        this.loanRecordMapper = loanRecordMapper;
        this.tradeRecordMapper = tradeRecordMapper;
        this.userEraMapper = userEraMapper;
        this.userScriptDayMapper = userScriptDayMapper;
        this.userIpoRecordMapper = userIpoRecordMapper;
        this.userTitleMapper = userTitleMapper;
        this.gameEventMapper = gameEventMapper;
        this.stockDailyBarMapper = stockDailyBarMapper;
        this.userSharkLoanMapper = userSharkLoanMapper;
        this.quoteBoardRegistry = quoteBoardRegistry;
        this.worldSeeder = worldSeeder;
        this.eventFactory = eventFactory;
        this.npcService = npcService;
        this.corporateActionService = corporateActionService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * 终局结算页数据：结局类型、存活天数、总收益率（对初始资金 10 万）、指数涨幅
     * （对基期 1000 点）、最终段位、强平流水、本局种子号、0..endDay 资产 vs 指数曲线、
     * 最终排行榜。非终局抛 GAME_NOT_FINISHED，无 game_state 抛 NOT_FOUND。
     */
    public GameResultDTO result(long userId) {
        UserGameState gs = gameState(userId);
        MarketState state = MarketState.valueOf(gs.getMarketState());
        if (state != MarketState.FINISHED && state != MarketState.BANKRUPT) {
            throw new BizException(ErrorCode.GAME_NOT_FINISHED);
        }
        // 终局快照取"最后一个已结算日"，不是"endDay 当天"：盘中爆仓（MarginService.intradayCheck
        // 在某一跳直接落 BANKRUPT 并短路）当天根本不会走收盘结算，按 endDay 等值查会拿到 null，
        // 终局接口 500、玩家永远看不到「天台见」。最坏情况退到播种时的第 0 天快照，页面照样能画。
        List<UserDailySnapshot> settled = userDailySnapshotMapper.selectList(
                new LambdaQueryWrapper<UserDailySnapshot>()
                        .eq(UserDailySnapshot::getUserId, userId)
                        .le(UserDailySnapshot::getGameDay, gs.getEndDay())
                        .orderByDesc(UserDailySnapshot::getGameDay));
        if (settled.isEmpty()) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        UserDailySnapshot finalSnapshot = settled.get(0);

        GameResultDTO result = new GameResultDTO();
        result.setEnding(state.name());
        result.setEndReason(gs.getEndReason());
        result.setEndDay(gs.getEndDay());
        double totalReturnPct = (finalSnapshot.getNetAsset().doubleValue()
                / GameConstants.INITIAL_BALANCE - 1) * 100;
        double indexGainPct = (finalSnapshot.getIndexValue() / GameConstants.INITIAL_INDEX - 1) * 100;
        result.setTotalReturnPct(totalReturnPct);
        result.setIndexGainPct(indexGainPct);
        // 终局胜负看相对百年指数的超额，而不是绝对收益：指数整体偏牛时，跑平指数不算赢。
        result.setExcessReturnPct(totalReturnPct - indexGainPct);
        result.setFinalTier(gs.getTier());
        result.setFinalTierName(SettlementService.tierNameOf(gs.getTier()));
        result.setWorldSeed(String.valueOf(gs.getWorldSeed()));
        SysUser account = sysUserMapper.selectById(userId);
        // 天台页要显示"欠了多少"：融资债 + 高利贷余额合计
        result.setDebt(account == null ? BigDecimal.ZERO
                : account.getDebt().add(SharkService.sharkOf(account)));
        result.setLiquidations(liquidations(userId));
        result.setCurve(curve(userId, gs.getEndDay()));
        result.setRankings(rankings(state, finalSnapshot));
        return result;
    }

    /**
     * 终局重开：世界锁 + 锁内事务提交后 evict 行情板缓存。事务内校验终局（非终局抛
     * GAME_NOT_FINISHED），按 userId 逐表清空游戏数据（持仓/股票状态/快照/消息/
     * 融资流水/成交记录/纪元/剧本日/打新记录/称号/事件/高利贷台账），重置账户为初始资金 10 万、
     * 负债 0，game_state 全字段重置回第 1 天 NOT_STARTED（null 字段显式 set），
     * 最后以新种子重新播种世界。账号与密码保留。
     */
    /** 以本局原有模式重开一局。 */
    public void restart(long userId) {
        restart(userId, null);
    }

    /**
     * 开新的一局，可同时选定这一局的模式（mode=null 表示沿用当前模式）。
     * 模式是"一局一选"：终局后"再来一局"要能换，注册后还没开局也要能换。
     */
    public void restart(long userId, GameMode mode) {
        restart(userId, mode, false);
    }

    /**
     * 同上，但允许调用方指定"进行中也照开"。
     *
     * 只有存档架的"覆盖当前存档"路径用得上：玩家已经在前端确认过清空后果，此时
     * "本局还没结束"不该成为拒绝理由——拒绝只会让他以为按钮坏了。常规的终局页
     * "再来一局"仍走两参重载，进行中重开照旧报 GAME_NOT_FINISHED。
     */
    public void restart(long userId, GameMode mode, boolean allowInProgress) {
        quoteBoardRegistry.worldLock(userId).lock();
        try {
            transactionTemplate.executeWithoutResult(status -> doRestart(userId, mode, allowInProgress));
            quoteBoardRegistry.evict(userId);
        } finally {
            quoteBoardRegistry.worldLock(userId).unlock();
        }
    }

    /** restart 事务体（世界锁内开启，提交先于锁释放与 evict）。 */
    private void doRestart(long userId, GameMode mode, boolean allowInProgress) {
        UserGameState gs = gameState(userId);
        MarketState state = MarketState.valueOf(gs.getMarketState());
        boolean finished = state == MarketState.FINISHED || state == MarketState.BANKRUPT;
        // 终局后可重开；注册后从未开过局（第 1 天、零成交零持仓）也可以——那是"开局前选模式"
        if (!allowInProgress && !finished && !untouchedNewRun(userId, gs)) {
            throw new BizException(ErrorCode.GAME_NOT_FINISHED);
        }
        GameMode next = mode == null ? GameMode.of(gs.getGameMode()) : mode;
        long newSeed = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);

        clearGameData(userId);

        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        user.setBalance(BigDecimal.valueOf(GameConstants.INITIAL_BALANCE));
        user.setDebt(BigDecimal.valueOf(0.00));
        user.setSharkDebt(BigDecimal.ZERO);
        sysUserMapper.updateById(user);

        // MyBatis-Plus updateById 跳过 null 字段，endReason/endDay/prevTotalAsset 必须显式 set null
        userGameStateMapper.update(null, new LambdaUpdateWrapper<UserGameState>()
                .eq(UserGameState::getUserId, userId)
                .set(UserGameState::getCurrentDay, 1)
                .set(UserGameState::getMarketState, "NOT_STARTED")
                .set(UserGameState::getTickIndex, 0)
                .set(UserGameState::getWorldSeed, newSeed)
                .set(UserGameState::getIndexValue, 1000.0)
                .set(UserGameState::getPrevIndex, 1000.0)
                .set(UserGameState::getGameMode, next.name())
                .set(UserGameState::getPrevTotalAsset, null)
                .set(UserGameState::getVolRegime, "NORMAL")
                .set(UserGameState::getTier, "RETAIL")
                .set(UserGameState::getEndReason, null)
                .set(UserGameState::getEndDay, null));

        worldSeeder.seedWorld(userId, newSeed);
    }

    /**
     * 删除一份存档：世界锁 + 锁内事务清掉该 userId 的全部游戏数据与账户行。
     *
     * <p>与 restart 的区别只有最后一步：restart 清空后重新播种，delete 连 {@code sys_user}
     * 一起删掉，存档架上不再有这一份。两者共用 {@link #clearGameData}，以后加"按用户"维度的
     * 新表只要改那一处。
     */
    public void purgeSave(long userId) {
        quoteBoardRegistry.worldLock(userId).lock();
        try {
            transactionTemplate.executeWithoutResult(status -> {
                if (sysUserMapper.selectById(userId) == null) {
                    throw new BizException(ErrorCode.NOT_FOUND);
                }
                clearGameData(userId);
                // game_state 是 restart 要保留并原地重置的那一行，所以不放进 clearGameData；
                // 删除存档时必须连它一起删，否则会留下一条指向已不存在账户的孤儿世界时钟。
                userGameStateMapper.delete(new LambdaQueryWrapper<UserGameState>()
                        .eq(UserGameState::getUserId, userId));
                sysUserMapper.deleteById(userId);
            });
            quoteBoardRegistry.evict(userId);
        } finally {
            quoteBoardRegistry.worldLock(userId).unlock();
        }
    }

    /** 清空该账户的全部游戏数据（不动 sys_user）。restart 与 deleteSave 共用这一份清单。 */
    private void clearGameData(long userId) {
        userPositionMapper.delete(new LambdaQueryWrapper<UserPosition>()
                .eq(UserPosition::getUserId, userId));
        userStockStateMapper.delete(new LambdaQueryWrapper<UserStockState>()
                .eq(UserStockState::getUserId, userId));
        userDailySnapshotMapper.delete(new LambdaQueryWrapper<UserDailySnapshot>()
                .eq(UserDailySnapshot::getUserId, userId));
        userMessageMapper.delete(new LambdaQueryWrapper<UserMessage>()
                .eq(UserMessage::getUserId, userId));
        loanRecordMapper.delete(new LambdaQueryWrapper<LoanRecord>()
                .eq(LoanRecord::getUserId, userId));
        tradeRecordMapper.delete(new LambdaQueryWrapper<TradeRecord>()
                .eq(TradeRecord::getUserId, userId));
        userEraMapper.delete(new LambdaQueryWrapper<UserEra>()
                .eq(UserEra::getUserId, userId));
        userScriptDayMapper.delete(new LambdaQueryWrapper<UserScriptDay>()
                .eq(UserScriptDay::getUserId, userId));
        userIpoRecordMapper.delete(new LambdaQueryWrapper<UserIpoRecord>()
                .eq(UserIpoRecord::getUserId, userId));
        userTitleMapper.delete(new LambdaQueryWrapper<UserTitle>()
                .eq(UserTitle::getUserId, userId));
        stockDailyBarMapper.delete(new LambdaQueryWrapper<StockDailyBar>()
                .eq(StockDailyBar::getUserId, userId));
        userSharkLoanMapper.delete(new LambdaQueryWrapper<UserSharkLoan>()
                .eq(UserSharkLoan::getUserId, userId));
        gameEventMapper.delete(new LambdaQueryWrapper<GameEvent>()
                .eq(GameEvent::getUserId, userId));
        eventFactory.clearPending(userId);
        npcService.clearUserState(userId);
        corporateActionService.clearUserState(userId);
    }

    /** 是否"注册后从未开过局"：NOT_STARTED、还在第 1 天、零成交零持仓。 */
    private boolean untouchedNewRun(long userId, UserGameState gs) {
        if (MarketState.valueOf(gs.getMarketState()) != MarketState.NOT_STARTED || gs.getCurrentDay() > 1) {
            return false;
        }
        Long trades = tradeRecordMapper.selectCount(new LambdaQueryWrapper<TradeRecord>()
                .eq(TradeRecord::getUserId, userId));
        Long positions = userPositionMapper.selectCount(new LambdaQueryWrapper<UserPosition>()
                .eq(UserPosition::getUserId, userId));
        return (trades == null || trades == 0L) && (positions == null || positions == 0L);
    }

    /** 强平流水：loan_type=LIQUIDATE，按 gameDay,id 升序。 */
    private List<LoanRecord> liquidations(long userId) {
        return loanRecordMapper.selectList(new LambdaQueryWrapper<LoanRecord>()
                .eq(LoanRecord::getUserId, userId)
                .in(LoanRecord::getLoanType, List.of("LIQUIDATE", "SHARK_LIQUIDATE"))
                .orderByAsc(LoanRecord::getGameDay)
                .orderByAsc(LoanRecord::getId));
    }

    /** 曲线：game_day 0..endDay 快照升序映射为净资产 vs 指数点。 */
    private List<GameResultDTO.CurvePoint> curve(long userId, int endDay) {
        List<UserDailySnapshot> snapshots = userDailySnapshotMapper.selectList(
                new LambdaQueryWrapper<UserDailySnapshot>()
                        .eq(UserDailySnapshot::getUserId, userId)
                        .le(UserDailySnapshot::getGameDay, endDay)
                        .orderByAsc(UserDailySnapshot::getGameDay));
        List<GameResultDTO.CurvePoint> curve = new ArrayList<>(snapshots.size());
        for (UserDailySnapshot snapshot : snapshots) {
            GameResultDTO.CurvePoint point = new GameResultDTO.CurvePoint();
            point.setGameDay(snapshot.getGameDay());
            point.setNetAsset(snapshot.getNetAsset().doubleValue());
            point.setIndexValue(snapshot.getIndexValue());
            curve.add(point);
        }
        return curve;
    }

    /** 最终排行榜：终局快照 npc_assets_json 的 8 个 NPC 行 + 玩家行（终局净资产，
     * 爆仓结局 status=BANKRUPT 否则 ACTIVE），按资产降序。 */
    private List<GameResultDTO.RankRow> rankings(MarketState state, UserDailySnapshot finalSnapshot) {
        List<GameResultDTO.RankRow> rankings = new ArrayList<>();
        String npcJson = finalSnapshot.getNpcAssetsJson();
        if (npcJson != null && !npcJson.isBlank()) {
            JsonNode npcs = MAPPER.readTree(npcJson);
            for (int i = 0; i < npcs.size(); i++) {
                JsonNode npc = npcs.get(i);
                GameResultDTO.RankRow row = new GameResultDTO.RankRow();
                row.setName(npc.get("name").asString());
                row.setAsset(npc.get("asset").asDouble());
                row.setStatus(npc.get("status").asString());
                row.setPlayer(false);
                rankings.add(row);
            }
        }
        GameResultDTO.RankRow player = new GameResultDTO.RankRow();
        player.setName("您");
        player.setAsset(finalSnapshot.getNetAsset().doubleValue());
        player.setStatus(state == MarketState.BANKRUPT ? "BANKRUPT" : "ACTIVE");
        player.setPlayer(true);
        rankings.add(player);
        rankings.sort(Comparator.comparing(GameResultDTO.RankRow::getAsset).reversed());
        return rankings;
    }

    /** 读取用户世界状态，缺失抛 NOT_FOUND。 */
    private UserGameState gameState(long userId) {
        UserGameState gs = userGameStateMapper.selectOne(
                new LambdaQueryWrapper<UserGameState>().eq(UserGameState::getUserId, userId));
        if (gs == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return gs;
    }
}
