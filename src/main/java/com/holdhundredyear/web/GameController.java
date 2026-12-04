package com.holdhundredyear.web;

import com.holdhundredyear.common.R;
import com.holdhundredyear.game.model.dto.GameModeDTO;
import com.holdhundredyear.game.model.dto.GameResultDTO;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.market.GameEndService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;

/**
 * 终局接口：查询双结局结果（只读）与可选的一局模式。
 *
 * <p>「再来一局」已经删除（spec 附录 A.6）：终局后只有<b>新建存档</b>（{@code POST /api/saves}，
 * 真新建一行、不覆盖旧档），本控制器不再提供任何写接口。业务拒绝经 BizException 统一转为
 * 400 + R.fail(ErrorCode)。
 */
@RestController
@RequestMapping("/api/game")
public class GameController {

    private final GameEndService gameEndService;

    public GameController(GameEndService gameEndService) {
        this.gameEndService = gameEndService;
    }

    /** 可选的一局模式（开新局的选择器用）：档案只有一个来源 GameMode。 */
    @GetMapping("/modes")
    public R<List<GameModeDTO>> modes() {
        return R.ok(Arrays.stream(GameMode.values()).map(GameModeDTO::of).toList());
    }

    @GetMapping("/result")
    public R<GameResultDTO> result(@AuthenticationPrincipal Long userId) {
        return R.ok(gameEndService.result(userId));
    }
}
