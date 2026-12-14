package com.lumiinsight.modules.datasource.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
public class UsageView {
    private Long id;
    private Long providerId;
    private String providerName;
    private String platform;
    private Integer requestCount;
    private Integer itemCount;
    private BigDecimal costYuan;
    private Integer success;
    private String detail;
    private LocalDateTime createdAt;
}
