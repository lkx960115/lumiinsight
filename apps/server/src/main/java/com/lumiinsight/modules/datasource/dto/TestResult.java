package com.lumiinsight.modules.datasource.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Data
@Builder
public class TestResult {
    private boolean ok;
    private Integer code;
    private String message;
    private int httpStatus;
    private int itemCount;
    private BigDecimal costYuan;
    private List<FieldProbe> fields;
    /** 测通时实际用到的列表路径（可能与配置不同，便于一键改对） */
    private String itemsPath;
    /** 建议字段映射：系统字段 → JSON 路径 */
    private Map<String, String> suggestedMapping;
    /** 第一条评价里能看到的扁平字段，方便对照改映射 */
    private List<ItemKey> itemKeys;
    private String rawSample;

    @Data
    @Builder
    public static class FieldProbe {
        private String name;
        private boolean ok;
        private String sample;
    }

    @Data
    @Builder
    public static class ItemKey {
        private String path;
        private String sample;
    }
}
