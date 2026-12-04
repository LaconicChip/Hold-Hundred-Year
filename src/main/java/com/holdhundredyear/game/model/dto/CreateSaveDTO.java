package com.holdhundredyear.game.model.dto;

import lombok.Data;

/**
 * 新建存档的请求体（body 可为空）。mode 省略时按标准模式建档；传 STANDARD / QUICK
 * 则为这份新存档选定模式（大小写不敏感，未知值按标准模式兜底）。
 */
@Data
public class CreateSaveDTO {

    private String mode;
}
