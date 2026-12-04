package com.holdhundredyear.web;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.holdhundredyear.common.ErrorCode;
import com.holdhundredyear.common.JwtUtil;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.market.entity.UserGameState;
import com.holdhundredyear.market.mapper.UserGameStateMapper;
import com.holdhundredyear.world.WorldSeeder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 终局接口集成测试（hold_year_test 库，方法级事务自动回滚）。
 * 覆盖：未认证查询结果被 JWT 门槛拦下（401 + UNAUTHORIZED）、终局结果查询、
 * 模式选择器用的 /api/game/modes 与 GameMode 档案一致，以及附录 A.6 的新口径——
 * 「同档再来一局」的端点已经不存在（终局后只有新建存档）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class GameControllerTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserGameStateMapper userGameStateMapper;

    @Autowired
    private WorldSeeder worldSeeder;

    @Autowired
    private JwtUtil jwtUtil;

    @Test
    void resultWithoutTokenReturnsUnauthorized() throws Exception {
        JsonNode body = json(mockMvc.perform(get("/api/game/result"))
                .andExpect(status().isUnauthorized()));

        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), body.path("code").asInt(), "UNAUTHORIZED, body=" + body);
    }

    /** 终局后只有「新建存档」：同档重开的端点必须已经下线，带着合法令牌也不该再有。 */
    @Test
    void restartEndpointIsGone() throws Exception {
        long userId = newSave("norestart");
        String token = tokenOf(userId);

        UserGameState gs = userGameStateMapper.selectOne(new LambdaQueryWrapper<UserGameState>()
                .eq(UserGameState::getUserId, userId));
        gs.setMarketState("FINISHED");
        userGameStateMapper.updateById(gs);

        int status = mockMvc.perform(post("/api/game/restart")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andReturn().getResponse().getStatus();
        assertEquals(404, status, "POST /api/game/restart must no longer be mapped");

        UserGameState after = userGameStateMapper.selectOne(new LambdaQueryWrapper<UserGameState>()
                .eq(UserGameState::getUserId, userId));
        assertEquals("FINISHED", after.getMarketState(),
                "a finished save must stay finished: nothing may re-roll it in place");
    }

    @Test
    void resultOfAFinishedSaveStaysReadable() throws Exception {
        long userId = newSave("game");
        String token = tokenOf(userId);

        UserGameState gs = userGameStateMapper.selectOne(new LambdaQueryWrapper<UserGameState>()
                .eq(UserGameState::getUserId, userId));
        gs.setMarketState("FINISHED");
        gs.setEndReason("NORMAL_FINISH");
        gs.setEndDay(1);
        userGameStateMapper.updateById(gs);

        JsonNode result = json(mockMvc.perform(get("/api/game/result")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()));
        assertEquals(0, result.path("code").asInt(), "result must succeed, body=" + result);
        assertEquals("FINISHED", result.path("data").path("ending").asString());
    }

    @Test
    void modesListEveryProfileForTheModePicker() throws Exception {
        String token = tokenOf(newSave("modes"));

        JsonNode body = json(mockMvc.perform(get("/api/game/modes")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()));
        assertEquals(0, body.path("code").asInt(), "modes must succeed, body=" + body);

        JsonNode data = body.path("data");
        assertEquals(GameMode.values().length, data.size(), "one entry per GameMode, body=" + data);
        for (GameMode mode : GameMode.values()) {
            JsonNode entry = null;
            for (JsonNode node : data) {
                if (mode.name().equals(node.path("code").asString())) {
                    entry = node;
                }
            }
            assertNotNull(entry, "missing mode in payload: " + mode.name());
            assertEquals(mode.getLabel(), entry.path("label").asString(), "label of " + mode);
            assertEquals(mode.getDescription(), entry.path("description").asString(), "description of " + mode);
            assertEquals(mode.totalDays(), entry.path("totalDays").asInt(), "totalDays of " + mode);
        }
    }

    private static String unique(String suffix) {
        return "u" + System.nanoTime() + "_" + suffix;
    }

    /** 直接播种一份存档（账号系统已删除，测试不再走注册/登录接口）。 */
    private long newSave(String suffix) {
        return worldSeeder.seedUser(unique(suffix), "$2a$10$bcrypthash");
    }

    private String tokenOf(long userId) {
        return jwtUtil.generate(userId);
    }

    private static JsonNode json(ResultActions actions) throws Exception {
        return MAPPER.readTree(actions.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
