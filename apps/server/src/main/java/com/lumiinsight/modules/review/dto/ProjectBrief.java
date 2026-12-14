package com.lumiinsight.modules.review.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class ProjectBrief {
    private String headline;
    private String quote;
    private String monthLabel;
    private long counted;
    private int negPercent;
    private List<Pick> issues;
    private List<PlatformCount> platforms;
    private List<Pick> signals;
    private List<ImprovementItem> improvements;

    @Data
    @Builder
    public static class Pick {
        private String key;
        private String kind;
        private String name;
        private String title;
        private long count;
        private String quote;
        private String aspect;
        private Long reviewId;
    }

    @Data
    @Builder
    public static class PlatformCount {
        private String platform;
        private long count;
    }
}
