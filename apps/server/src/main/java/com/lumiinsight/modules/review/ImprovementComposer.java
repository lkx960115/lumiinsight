package com.lumiinsight.modules.review;

import com.lumiinsight.modules.review.dto.AspectAttribution;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 归并簇 → 改进项（规则先写，不调模型）。无簇则空列表。
 */
public final class ImprovementComposer {

    private ImprovementComposer() {
    }

    public record Draft(
            String key,
            String priority,
            String priorityLabel,
            String problem,
            String impact,
            String action,
            String aspect,
            String name,
            long count,
            String quote,
            List<Long> reviewIds
    ) {
    }

    public static List<Draft> compose(List<AspectAttribution> attrs, long totalNeg) {
        if (attrs == null || attrs.isEmpty()) {
            return List.of();
        }
        List<Draft> raw = new ArrayList<>();
        for (AspectAttribution row : attrs) {
            if (row == null || row.isUnavailable() || row.getClusters() == null || !StringUtils.hasText(row.getAspect())) {
                continue;
            }
            String aspect = row.getAspect().trim();
            for (AspectAttribution.Cluster cluster : row.getClusters()) {
                if (cluster == null || !StringUtils.hasText(cluster.getName()) || cluster.getCount() < 2) {
                    continue;
                }
                String quote = cluster.getQuote() == null ? "" : cluster.getQuote().trim();
                if (!StringUtils.hasText(quote)) {
                    continue;
                }
                String name = cluster.getName().trim();
                String summary = cluster.getSummary() == null ? "" : cluster.getSummary().trim();
                String problem = StringUtils.hasText(summary) ? summary : name + "相关差评集中，需对照原评确认";
                List<Long> reviewIds = cluster.getReviewIds() == null ? List.of() : List.copyOf(cluster.getReviewIds());
                String groupId = StringUtils.hasText(cluster.getGroupId()) ? cluster.getGroupId() : name;
                raw.add(new Draft(
                        "improve:" + aspect + ":" + groupId,
                        "P2",
                        "关注",
                        problem,
                        impactOf(aspect, name, cluster.getCount(), totalNeg),
                        actionOf(aspect, name, problem),
                        aspect,
                        name,
                        cluster.getCount(),
                        quote,
                        reviewIds
                ));
            }
        }
        raw.sort(Comparator.comparingLong(Draft::count).reversed());
        List<Draft> top = raw.size() <= 5 ? raw : raw.subList(0, 5);
        List<Draft> out = new ArrayList<>(top.size());
        for (int i = 0; i < top.size(); i++) {
            Draft d = top.get(i);
            String[] pri = priorityOf(d.count(), i);
            out.add(new Draft(
                    d.key(),
                    pri[0],
                    pri[1],
                    d.problem(),
                    d.impact(),
                    d.action(),
                    d.aspect(),
                    d.name(),
                    d.count(),
                    d.quote(),
                    d.reviewIds()
            ));
        }
        return out;
    }

    public static String claimText(Draft draft) {
        return "【" + draft.priorityLabel() + "】" + draft.aspect() + " · " + draft.name()
                + "（" + draft.count() + " 条）\n"
                + "问题：" + draft.problem() + "\n"
                + "影响：" + draft.impact() + "\n"
                + "建议：" + draft.action() + "\n"
                + "「" + draft.quote() + "」";
    }

    private static String[] priorityOf(long count, int rank) {
        if (count >= 10 || (rank == 0 && count >= 5)) {
            return new String[]{"P0", "紧急"};
        }
        if (count >= 4) {
            return new String[]{"P1", "优先"};
        }
        return new String[]{"P2", "关注"};
    }

    private static String impactOf(String aspect, String name, long count, long totalNeg) {
        String base = aspect + "方面「" + name + "」" + count + " 条差评";
        if (totalNeg <= 0) {
            return base;
        }
        int pct = (int) Math.round(count * 100.0 / totalNeg);
        return base + "，约占本月负向 " + Math.min(100, pct) + "%";
    }

    private static String actionOf(String aspect, String name, String problem) {
        String tip = switch (aspect) {
            case "安装" -> "排查安装指引与配件清单，补步骤图与常见失败案例";
            case "色温" -> "核对出厂色温档位与详情页表述是否一致，详情页补场景示意";
            case "亮度" -> "核对标称亮度与实际场景，详情页补场景示意与功率对照";
            case "频闪" -> "核对驱动与宣称，详情页补无频闪说明与实测依据";
            case "外观" -> "对照原评槽点改外观细节或包装展示图";
            case "价格" -> "对照竞品价带与赠品策略，详情页写清价值点";
            case "物流" -> "检查包装防护与承运环节，优先改原评里提到的破损点";
            case "售后" -> "梳理售后话术与时效承诺，抽查原评里的响应点";
            default -> "围绕「" + name + "」优先改产品或详情页表述";
        };
        if (problem.length() <= 36) {
            return tip + "：" + problem;
        }
        return tip;
    }
}
