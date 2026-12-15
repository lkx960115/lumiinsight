package com.lumiinsight.modules.review.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class HitTeardown {
    private String rival;
    private String ownName;
    private List<String> rivals;
    private String headline;
    private String rivalQuote;
    private String ownQuote;
    private Long rivalReviewId;
    private Long ownReviewId;
    private String message;
    private List<String> productNames;
    private List<AspectHit> aspects;

    @Data
    @Builder
    public static class AspectHit {
        private String aspect;
        private long rivalPos;
        private long ownPos;
        private long ownNeg;
        private boolean gap;
        private String rivalQuote;
        private String ownQuote;
        private Long rivalReviewId;
        private Long ownReviewId;
    }
}
