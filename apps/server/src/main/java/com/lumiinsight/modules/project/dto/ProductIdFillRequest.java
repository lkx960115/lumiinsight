package com.lumiinsight.modules.project.dto;

import lombok.Data;

@Data
public class ProductIdFillRequest {
    private String target;
    private String competitorName;
    private String platform;
    private String productId;
}
