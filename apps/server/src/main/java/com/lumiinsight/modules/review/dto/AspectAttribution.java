package com.lumiinsight.modules.review.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AspectAttribution {
    private String aspect;
    private boolean unavailable;
    private String reason;
    private long total;
    private List<Cluster> clusters;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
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
