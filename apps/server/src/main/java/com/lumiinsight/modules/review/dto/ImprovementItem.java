package com.lumiinsight.modules.review.dto;

import com.lumiinsight.modules.evidence.dto.EvidenceView;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class ImprovementItem {
    private String key;
    private String priority;
    private String priorityLabel;
    private String problem;
    private String impact;
    private String action;
    private String aspect;
    private String name;
    private long count;
    private String quote;
    private Long reviewId;
    private List<Long> reviewIds;
    private List<EvidenceView> evidences;
}
