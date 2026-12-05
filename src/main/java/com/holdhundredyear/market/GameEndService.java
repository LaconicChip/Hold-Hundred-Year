package com.holdhundredyear.market;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.holdhundredyear.common.BizException;
import com.holdhundredyear.common.ErrorCode;
import com.holdhundredyear.event.EventFactory;
import com.holdhundredyear.event.NpcService;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.model.dto.GameResultDTO;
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
import com.holdhundredyear.market.entity.UserPendingOrder;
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
import com.holdhundredyear.market.mapper.UserPendingOrderMapper;
import com.holdhundredyear.market.mapper.UserPositionMapper;
import com.holdhundredyear.market.mapper.UserScriptDayMapper;
import com.holdhundredyear.market.mapper.UserSharkLoanMapper;
import com.holdhundredyear.market.mapper.UserStockStateMapper;
import com.holdhundredyear.market.mapper.UserTitleMapper;
import com.holdhundredyear.trade.CorporateActionService;
import com.holdhundredyear.trade.SharkService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 终局结算页与删档（Phase 7.2，spec §12 /api/game/result 与存档架删除）。
 * result 只读无锁：终局快照（game_day = endDay 的 user_daily_snapshot）为唯一数据源，
 * 排行榜 NPC 行解析自其 npc_assets_json，玩家行以终局净资产追加、按资产降序。
 *
 * <p>「同档再来一局」已经删除（spec 附录 A.6）：终局后只有<b>新建存档</b>
 * （{@code SaveService.create} 真新建一行、不覆盖旧档），本服务只剩两个入口——
 * 只读的 {@link #result} 与清世界的 {@link #purgeSave}。两者共用
 * {@link #clearGameData}，以后加"按用户"维度的新表只要改那一处。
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
    private final UserPendingOrderMapper pendingOrderMapper;
    private final QuoteBoardRegistry quoteBoardRegistry;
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
                          UserPendingOrderMapper pendingOrderMapper,
                          UserSharkLoanMapper userSharkLoanMapper,
                          QuoteBoardRegistry quoteBoardRegistry,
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
        this.pendingOrderMapper = pendingOrderMapper;
        this.userSharkLoanMapper = userSharkLoanMapper;
        this.quoteBoardRegistry = quoteBoardRegistry;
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
     * 删除一份存档：世界锁 + 锁内事务清掉该 userId 的全部游戏数据与账户行。
     *
     * <p>清世界与删档共用 {@link #clearGameData}；{@code user_game_state} 不放进去，因为它是
     * 存档自己的世界时钟，删档时必须连它一起删，否则会留下一条指向已不存在账户的孤儿行。
     */
    public void purgeSave(long userId) {
        quoteBoardRegistry.worldLock(userId).lock();
        try {
            transactionTemplate.executeWithoutResult(status -> {
                if (sysUserMapper.selectById(userId) == null) {
                    throw new BizException(ErrorCode.NOT_FOUND);
                }
                clearGameData(userId);
                // game_state 是存档自己的世界时钟，不放进 clearGameData；删档时必须连它一起删，
                // 否则会留下一条指向已不存在账户的孤儿世界时钟。
                userGameStateMapper.delete(new LambdaQueryWrapper<UserGameState>()
                        .eq(UserGameState::getUserId, userId));
                sysUserMapper.deleteById(userId);
            });
            quoteBoardRegistry.evict(userId);
        } finally {
            quoteBoardRegistry.worldLock(userId).unlock();
        }
    }

    /** 清空该账户的全部游戏数据（不动 sys_user）。删档是唯一调用方，但清单要跟着"按用户"的新表一起长。 */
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
        // 限价挂单（2026-12-05）：按 user_id 分表，删档必须一起清，否则留下孤儿挂单
        pendingOrderMapper.delete(new LambdaQueryWrapper<UserPendingOrder>()
                .eq(UserPendingOrder::getUserId, userId));
        eventFactory.clearPending(userId);
        npcService.clearUserState(userId);
        corporateActionService.clearUserState(userId);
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
