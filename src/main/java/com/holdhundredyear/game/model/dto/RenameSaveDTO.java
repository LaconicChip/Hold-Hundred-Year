package com.holdhundredyear.game.model.dto;

import lombok.Data;

/**
 * 存档改名的请求体（PATCH /api/saves/{id}/name）。
 *
 * <p>服务端去首尾空格后按 1~24 个字符校验；允许与别的存档同名。
 */
@Data
public class RenameSaveDTO {

    private String name;
}
