package com.lumiinsight.modules.review.dto;

import com.lumiinsight.modules.evidence.dto.EvidenceView;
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
    /** clustered=差评归并结果，aspect=按方面兜底统计。页面据此区分 AI 态与降级态。 */
    private String mode;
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
        /** 归并簇的一句归因；按方面兜底时为空。 */
        private String reason;
        /** 该类可点回的原评 ID，来源为本月本项目评论。 */
        private List<Long> reviewIds;
        /** 抽屉里展示的原评，最多 3 条；无证据时为空列表。 */
        private List<EvidenceView> evidences;
    }

    @Data
    @Builder
    public static class PlatformCount {
        private String platform;
        private long count;
    }
}
