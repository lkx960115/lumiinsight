package com.lumiinsight.modules.dict.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AspectDictPackView {
    private Long id;
    private String code;
    private String name;
    private Integer sortNo;
    private Integer enabled;
    private long aspectCount;
}
