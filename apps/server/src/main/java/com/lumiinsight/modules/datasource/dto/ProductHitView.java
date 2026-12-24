package com.lumiinsight.modules.datasource.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ProductHitView {
    private String productId;
    private String title;
    private String shopName;
    private String price;
    private String landUrl;
}
