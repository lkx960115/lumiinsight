package com.lumiinsight.modules.ask.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class AskRequest {
    @NotBlank(message = "请输入要问的问题")
    private String question;

    /** 可选，洞察月份 YYYY-MM；有则只在该月原评里找依据 */
    private String month;
}
