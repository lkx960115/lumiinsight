package com.lumiinsight.modules.datasource.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class ProductSearchView {
    private String platform;
    private int page;
    private boolean hasMore;
    private String nextSearchId;
    private String hint;
    private boolean fromCache;
    private List<ProductHitView> items;
}
