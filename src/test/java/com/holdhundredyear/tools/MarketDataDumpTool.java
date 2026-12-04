package com.holdhundredyear.tools;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.market.FastForwardService;
import com.holdhundredyear.market.GameEndService;
import com.holdhundredyear.market.entity.GameEvent;
import com.holdhundredyear.market.entity.StockDailyBar;
import com.holdhundredyear.market.entity.StockInfo;
import com.holdhundredyear.market.entity.SysUser;
import com.holdhundredyear.market.entity.UserDailySnapshot;
import com.holdhundredyear.market.entity.UserEra;
import com.holdhundredyear.market.entity.UserGameState;
import com.holdhundredyear.market.entity.UserScriptDay;
import com.holdhundredyear.market.mapper.GameEventMapper;
import com.holdhundredyear.market.mapper.StockDailyBarMapper;
import com.holdhundredyear.market.mapper.StockInfoMapper;
import com.holdhundredyear.market.mapper.SysUserMapper;
import com.holdhundredyear.market.mapper.UserDailySnapshotMapper;
import com.holdhundredyear.market.mapper.UserEraMapper;
import com.holdhundredyear.market.mapper.UserGameStateMapper;
import com.holdhundredyear.market.mapper.UserScriptDayMapper;
import com.holdhundredyear.world.EraScheduler;
import com.holdhundredyear.world.ScriptDayScheduler;
import com.holdhundredyear.world.WorldSeeder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据统计工具（不是测试，mvn test 默认不会跑）：按指定模式跑 10 局，把每局每只股票 / ETF 的
 * 每日 OHLC 与涨跌幅、以及每日大盘指数导出成 CSV，供外部脚本生成 Excel 报表。
 *
 * <p>运行：{@code mvn -Dtest=MarketDataDumpTool test}（需要本机 hold_year_test）。
 * 默认标准模式；快速模式加环境变量 {@code DUMP_MODE=QUICK}。
 * 固定 10 个世界种子，结果可复现；跑完用 {@link GameEndService#purgeSave} 清掉这 10 份临时存档。
 */
@SpringBootTest
class MarketDataDumpTool {

    /**
     * 前 10 局沿用旧基线种子，超过 10 局用 2026111501 起的追加种子。
     * 默认 10 局；归因审计时用环境变量 DUMP_GAMES=30 扩样。
     */
    private static final int GAMES = Math.max(1,
            Integer.parseInt(System.getenv().getOrDefault("DUMP_GAMES", "10")));
    /** 本模式；标准模式沿用旧输出目录，快速模式单独一档，避免互相覆盖。 */
    private static final GameMode MODE =
            GameMode.of(System.getenv().getOrDefault("DUMP_MODE", "STANDARD"));
    private static final int DAYS = MODE.totalDays();
    private static final tools.jackson.databind.json.JsonMapper MAPPER =
            tools.jackson.databind.json.JsonMapper.builder().build();

    private static long seedFor(int index) {
        return index < 10 ? 2026102501L + index : 2026111501L + (index - 10);
    }
    private static final Path OUT = Paths.get("target",
            MODE == GameMode.STANDARD ? "market-dump" : "market-dump-" + MODE.name().toLowerCase());
    /** 本轮临时账号后缀：中断过的旧轮次可能留下同名账号，唯一化后不会撞 sys_user 唯一键。 */
    private static final String RUN_TAG = MODE.name().toLowerCase() + "_" + System.currentTimeMillis();

    @Autowired private WorldSeeder worldSeeder;
    @Autowired private FastForwardService fastForwardService;
    @Autowired private GameEndService gameEndService;
    @Autowired private UserGameStateMapper userGameStateMapper;
    @Autowired private UserEraMapper userEraMapper;
    @Autowired private UserScriptDayMapper userScriptDayMapper;
    @Autowired private GameEventMapper gameEventMapper;
    @Autowired private StockDailyBarMapper stockDailyBarMapper;
    @Autowired private StockInfoMapper stockInfoMapper;
    @Autowired private UserDailySnapshotMapper userDailySnapshotMapper;
    @Autowired private SysUserMapper sysUserMapper;

    @Test
    void dumpTenGames() throws Exception {
        Files.createDirectories(OUT);
        // 先清掉历史中断留下的 dump_* 临时账号：它们会占唯一用户名、拖慢后续测试库
        List<SysUser> leftovers = sysUserMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .likeRight(SysUser::getUsername, "dump_"));
        for (SysUser leftover : leftovers) {
            gameEndService.purgeSave(leftover.getId());
        }
        System.out.println("DUMP purged " + leftovers.size() + " leftover save(s)");
        Map<Long, StockDefs.StockDef> defs = new LinkedHashMap<>();
        for (StockDefs.StockDef def : StockDefs.ALL_INSTRUMENTS) {
            defs.put(def.id(), def);
        }
        Map<Long, StockInfo> infoById = new HashMap<>();
        for (StockInfo info : stockInfoMapper.selectList(null)) {
            infoById.put(info.getId(), info);
        }

        List<Long> users = new ArrayList<>();
        try (BufferedWriter daily = Files.newBufferedWriter(OUT.resolve("daily.csv"), StandardCharsets.UTF_8);
             BufferedWriter games = Files.newBufferedWriter(OUT.resolve("games.csv"), StandardCharsets.UTF_8);
             BufferedWriter scripts = Files.newBufferedWriter(OUT.resolve("script-days.csv"), StandardCharsets.UTF_8);
             BufferedWriter eras = Files.newBufferedWriter(OUT.resolve("eras.csv"), StandardCharsets.UTF_8);
             BufferedWriter events = Files.newBufferedWriter(OUT.resolve("events.csv"), StandardCharsets.UTF_8)) {
            daily.write("game,seed,gameDay,stockId,code,name,sector,kind,open,high,low,close,prevClose,changePct,"
                    + "indexValue,indexDayPct\n");
            games.write("game,seed,finalIndex,indexTotalReturnPct,days\n");
            scripts.write("game,seed,gameDay,scriptType\n");
            eras.write("game,seed,eraIndex,eraCode,startDay,endDay,muMkt,sectorCoefs\n");
            events.write("game,seed,gameDay,eventType,scope,impactPattern,stockId,impactPct,scriptType,title\n");

            for (int g = 0; g < GAMES; g++) {
                long seed = seedFor(g);
                long userId = worldSeeder.seedUser("dump_" + RUN_TAG + "_" + g, "$2a$10$bcrypthash", MODE);
                users.add(userId);
                setWorldSeed(userId, seed);
                for (UserEra era : userEraMapper.selectList(
                        new LambdaQueryWrapper<UserEra>()
                                .eq(UserEra::getUserId, userId)
                                .orderByAsc(UserEra::getEraIndex))) {
                    eras.write(String.join(",",
                            String.valueOf(g + 1),
                            String.valueOf(seed),
                            String.valueOf(era.getEraIndex()),
                            csv(era.getEraCode()),
                            String.valueOf(era.getStartDay()),
                            String.valueOf(era.getEndDay()),
                            num(MAPPER.readTree(era.getParamsJson()).get("muMkt").asDouble()),
                            csv(era.getParamsJson())));
                    eras.write('\n');
                }
                for (UserScriptDay row : userScriptDayMapper.selectList(
                        new LambdaQueryWrapper<UserScriptDay>()
                                .eq(UserScriptDay::getUserId, userId)
                                .orderByAsc(UserScriptDay::getGameDay))) {
                    scripts.write(g + 1 + "," + seed + "," + row.getGameDay() + "," + row.getScriptType() + "\n");
                }
                for (int day = 0; day < DAYS; day++) {
                    fastForwardService.skip(userId);
                }

                UserGameState gs = userGameStateMapper.selectOne(new LambdaQueryWrapper<UserGameState>()
                        .eq(UserGameState::getUserId, userId));
                Map<Integer, UserDailySnapshot> snapshotByDay = new HashMap<>();
                for (UserDailySnapshot s : userDailySnapshotMapper.selectList(
                        new LambdaQueryWrapper<UserDailySnapshot>().eq(UserDailySnapshot::getUserId, userId))) {
                    snapshotByDay.put(s.getGameDay(), s);
                }

                List<StockDailyBar> bars = stockDailyBarMapper.selectList(
                        new LambdaQueryWrapper<StockDailyBar>()
                                .eq(StockDailyBar::getUserId, userId)
                                .gt(StockDailyBar::getGameDay, 0)
                                .orderByAsc(StockDailyBar::getGameDay)
                                .orderByAsc(StockDailyBar::getStockId));
                Map<Long, Double> lastClose = new HashMap<>();
                for (StockDailyBar bar : bars) {
                    StockDefs.StockDef def = defs.get(bar.getStockId());
                    if (def == null) {
                        continue;
                    }
                    double close = bar.getClose().doubleValue();
                    double prevClose = lastClose.getOrDefault(bar.getStockId(), def.basePrice());
                    lastClose.put(bar.getStockId(), close);
                    UserDailySnapshot snap = snapshotByDay.get(bar.getGameDay());
                    double indexValue = snap != null ? snap.getIndexValue() : 0.0;
                    double indexDayPct = snap != null && snap.getIndexDayPct() != null
                            ? snap.getIndexDayPct() : 0.0;
                    daily.write(String.join(",",
                            String.valueOf(g + 1),
                            String.valueOf(seed),
                            String.valueOf(bar.getGameDay()),
                            String.valueOf(bar.getStockId()),
                            csv(def.code()),
                            csv(def.name()),
                            csv(def.sector()),
                            StockDefs.isEtf(def.id()) ? "ETF" : "STOCK",
                            num(bar.getOpen().doubleValue()),
                            num(bar.getHigh().doubleValue()),
                            num(bar.getLow().doubleValue()),
                            num(close),
                            num(prevClose),
                            num(bar.getChangePct() != null ? bar.getChangePct() * 100 : 0.0),
                            num(indexValue),
                            num(indexDayPct)));
                    daily.write('\n');
                }
                for (GameEvent event : gameEventMapper.selectList(
                        new LambdaQueryWrapper<GameEvent>()
                                .eq(GameEvent::getUserId, userId)
                                .orderByAsc(GameEvent::getGameDay)
                                .orderByAsc(GameEvent::getId))) {
                    events.write(String.join(",",
                            String.valueOf(g + 1),
                            String.valueOf(seed),
                            String.valueOf(event.getGameDay()),
                            csv(event.getEventType()),
                            csv(event.getScope()),
                            csv(event.getImpactPattern()),
                            String.valueOf(event.getStockId() == null ? "" : event.getStockId()),
                            event.getImpactPct() == null ? "" : num(event.getImpactPct()),
                            csv(event.getScriptType()),
                            csv(event.getTitle())));
                    events.write('\n');
                }
                double finalIndex = gs.getIndexValue();
                games.write(String.join(",",
                        String.valueOf(g + 1),
                        String.valueOf(seed),
                        num(finalIndex),
                        num((finalIndex / GameConstants.INITIAL_INDEX - 1) * 100),
                        String.valueOf(DAYS)));
                games.write('\n');
                System.out.println("DUMP " + MODE + " game " + (g + 1) + "/" + GAMES + " done, index=" + finalIndex);
            }
        } finally {
            for (long userId : users) {
                gameEndService.purgeSave(userId);
            }
        }
        System.out.println("DUMP written to " + OUT.toAbsolutePath());
    }

    /** 固定种子：改 game_state 的种子后必须按同一种子重掷纪元与剧本日，否则行情与日历对不上。 */
    private void setWorldSeed(long userId, long seed) {
        UserGameState gs = userGameStateMapper.selectOne(new LambdaQueryWrapper<UserGameState>()
                .eq(UserGameState::getUserId, userId));
        gs.setWorldSeed(seed);
        gs.setIndexValue(GameConstants.INITIAL_INDEX);
        gs.setPrevIndex(GameConstants.INITIAL_INDEX);
        userGameStateMapper.updateById(gs);

        userEraMapper.delete(new LambdaQueryWrapper<UserEra>().eq(UserEra::getUserId, userId));
        List<EraScheduler.EraInstance> eras = new EraScheduler().roll(seed, MODE);
        for (EraScheduler.EraInstance era : eras) {
            UserEra row = new UserEra();
            row.setUserId(userId);
            row.setEraIndex(era.eraIndex());
            row.setEraCode(era.code().name());
            row.setStartDay(era.startDay());
            row.setEndDay(era.endDay());
            row.setParamsJson(era.paramsJson());
            userEraMapper.insert(row);
        }

        userScriptDayMapper.delete(new LambdaQueryWrapper<UserScriptDay>()
                .eq(UserScriptDay::getUserId, userId));
        List<ScriptDayScheduler.ScriptDayInstance> days =
                new ScriptDayScheduler().roll(seed, eras, MODE);
        for (ScriptDayScheduler.ScriptDayInstance day : days) {
            UserScriptDay row = new UserScriptDay();
            row.setUserId(userId);
            row.setGameDay(day.gameDay());
            row.setScriptType(day.type().name());
            row.setParamsJson(day.paramsJson());
            userScriptDayMapper.insert(row);
        }
    }

    private static String num(double v) {
        return String.format(java.util.Locale.ROOT, "%.4f", v);
    }

    private static String csv(String s) {
        if (s == null) {
            return "";
        }
        return s.contains(",") ? '"' + s + '"' : s;
    }
}
