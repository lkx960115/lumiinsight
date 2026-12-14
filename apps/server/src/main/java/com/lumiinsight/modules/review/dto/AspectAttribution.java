package com.lumiinsight.modules.review.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class AspectAttribution {
    private String aspect;
    private boolean unavailable;
    private String reason;
    private long total;
    private List<Cluster> clusters;

    @Data
    @Builder
    public static class Cluster {
        private String groupId;
        private String name;
        private String summary;
        private long count;
        private List<Long> reviewIds;
        private String quote;
        private String source;
    }
}
