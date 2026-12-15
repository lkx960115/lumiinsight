package com.lumiinsight.modules.review.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class MoodTimeline {
    private String message;
    private List<Point> points;

    @Data
    @Builder
    public static class Point {
        private String key;
        private String label;
        private String title;
        private long volume;
        private long neg;
        private long pos;
        private boolean burst;
        private String aspect;
        private String quote;
        private Long reviewId;
        private List<Quote> quotes;
    }

    @Data
    @Builder
    public static class Quote {
        private Long reviewId;
        private String platform;
        private String reviewTime;
        private String sentiment;
        private String aspectName;
        private String content;
    }
}
