package com.lumiinsight.modules.review;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumiinsight.common.util.MaskingUtil;
import com.lumiinsight.modules.project.ProjectService;
import com.lumiinsight.modules.project.entity.Project;
import com.lumiinsight.modules.project.mapper.ProjectMapper;
import com.lumiinsight.modules.evidence.dto.EvidenceView;
import com.lumiinsight.modules.review.dto.AspectAttribution;
import com.lumiinsight.modules.review.dto.ImprovementItem;
import com.lumiinsight.modules.review.dto.ProjectBrief;
import com.lumiinsight.modules.review.entity.Review;
import com.lumiinsight.modules.review.entity.ReviewAspect;
import com.lumiinsight.modules.review.mapper.ReviewAspectMapper;
import com.lumiinsight.modules.review.mapper.ReviewMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class BriefService {

    private final ProjectService projectService;
    private final ProjectMapper projectMapper;
    private final ReviewMapper reviewMapper;
    private final ReviewAspectMapper reviewAspectMapper;
    private final ObjectMapper objectMapper;
    private final AttributionService attributionService;
    private final BriefAttrCacheService briefAttrCacheService;

    public BriefService(
            ProjectService projectService,
            ProjectMapper projectMapper,
            ReviewMapper reviewMapper,
            ReviewAspectMapper reviewAspectMapper,
            ObjectMapper objectMapper,
            AttributionService attributionService,
            BriefAttrCacheService briefAttrCacheService
    ) {
        this.projectService = projectService;
        this.projectMapper = projectMapper;
        this.reviewMapper = reviewMapper;
        this.reviewAspectMapper = reviewAspectMapper;
        this.objectMapper = objectMapper;
        this.attributionService = attributionService;
        this.briefAttrCacheService = briefAttrCacheService;
    }

    public ProjectBrief brief(Long projectId) {
        return brief(projectId, null);
    }

    public ProjectBrief brief(Long projectId, String month) {
        projectService.requireVisible(projectId);
        // 打开项目页要快：不现场调差评归并。优先读本月洞察生成时落下的归并缓存；没有则按方面排。
        List<Review> counted = reviewMapper.selectList(
                new LambdaQueryWrapper<Review>()
                        .eq(Review::getProjectId, projectId)
                        .eq(Review::getCounted, 1)
        );
        YearMonth focus = resolveFocus(counted, month);
        List<AspectAttribution> cached = focus == null
                ? List.of()
                : briefAttrCacheService.load(projectId, focus);
        return briefUnchecked(projectId, cached, month);
    }

    public ProjectBrief briefUnchecked(Long projectId) {
        return briefUnchecked(projectId, null, null);
    }

    public ProjectBrief briefUnchecked(Long projectId, List<AspectAttribution> ready) {
        return briefUnchecked(projectId, ready, null);
    }

    public ProjectBrief briefUnchecked(Long projectId, List<AspectAttribution> ready, String monthRaw) {
        Project project = projectMapper.selectById(projectId);
        List<Review> counted = reviewMapper.selectList(
                new LambdaQueryWrapper<Review>()
                        .eq(Review::getProjectId, projectId)
                        .eq(Review::getCounted, 1)
        );
        YearMonth focus = resolveFocus(counted, monthRaw);
        Map<Long, Review> byId = new HashMap<>();
        long analyzed = 0;
        long neg = 0;
        long scopedCount = 0;
        Map<String, Long> platforms = new HashMap<>();
        Map<YearMonth, Long> negByMonth = new HashMap<>();
        for (Review review : counted) {
            byId.put(review.getId(), review);
            YearMonth month = monthOf(review);
            if (month != null && "neg".equals(review.getSentiment())) {
                negByMonth.merge(month, 1L, Long::sum);
            }
            if (focus != null && !focus.equals(month)) {
                continue;
            }
            scopedCount++;
            if (StringUtils.hasText(review.getPlatform())) {
                platforms.merge(review.getPlatform(), 1L, Long::sum);
            }
            if (!StringUtils.hasText(review.getSentiment())) {
                continue;
            }
            analyzed++;
            if ("neg".equals(review.getSentiment())) {
                neg++;
            }
        }
        Map<String, long[]> aspectNeg = new HashMap<>();
        Map<String, Review> aspectQuote = new HashMap<>();
        Map<String, List<Long>> aspectNegIds = new HashMap<>();
        Map<String, Map<YearMonth, Long>> aspectMonthNeg = new HashMap<>();
        if (!byId.isEmpty()) {
            List<ReviewAspect> rows = reviewAspectMapper.selectList(
                    new LambdaQueryWrapper<ReviewAspect>().eq(ReviewAspect::getProjectId, projectId)
            );
            for (ReviewAspect row : rows) {
                if (row.getReviewId() == null || !byId.containsKey(row.getReviewId()) || !StringUtils.hasText(row.getAspectName())) {
                    continue;
                }
                if (!"neg".equals(row.getSentiment())) {
                    continue;
                }
                String name = row.getAspectName().trim();
                Review review = byId.get(row.getReviewId());
                YearMonth month = monthOf(review);
                if (month != null) {
                    aspectMonthNeg.computeIfAbsent(name, key -> new HashMap<>()).merge(month, 1L, Long::sum);
                }
                if (focus != null && !focus.equals(month)) {
                    continue;
                }
                aspectNeg.computeIfAbsent(name, key -> new long[1])[0]++;
                aspectNegIds.computeIfAbsent(name, key -> new ArrayList<>()).add(row.getReviewId());
                Review current = aspectQuote.get(name);
                if (current == null || newer(review, current)) {
                    aspectQuote.put(name, review);
                }
            }
        }
        List<String> ranked = aspectNeg.entrySet().stream()
                .filter(entry -> entry.getValue()[0] > 0)
                .sorted(Comparator.<Map.Entry<String, long[]>>comparingLong(entry -> entry.getValue()[0]).reversed())
                .map(Map.Entry::getKey)
                .limit(3)
                .toList();
        String monthPrefix = focus == null ? "本月" : focus.getMonthValue() + " 月";
        List<ProjectBrief.Pick> aspectIssues = new ArrayList<>();
        for (String name : ranked) {
            Review quote = aspectQuote.get(name);
            List<Long> ids = distinctIds(aspectNegIds.get(name));
            aspectIssues.add(ProjectBrief.Pick.builder()
                    .key("issue:" + name)
                    .kind("issue")
                    .name(name)
                    .title(monthPrefix + "先改" + name)
                    .count(aspectNeg.get(name)[0])
                    .quote(quoteOf(quote))
                    .aspect(name)
                    .reviewId(quote == null ? null : quote.getId())
                    .reviewIds(ids)
                    .evidences(evidenceViews(ids, name, byId))
                    .build());
        }
        List<AspectAttribution> attrs = ready != null ? ready : attributionService.forProject(projectId, true);
        List<ProjectBrief.Pick> issues = clusterIssues(attrs, monthPrefix, byId);
        // mode 必须在 issues 被兜底覆盖之前算好，否则永远返回 aspect。
        boolean clustered = !issues.isEmpty();
        if (issues.isEmpty()) {
            issues = aspectIssues;
        }
        ProjectBrief.Pick top = issues.isEmpty() ? null : issues.get(0);
        List<String> competitors = competitorsOf(project);
        String mainModel = project == null ? "" : project.getMainModel();
        List<Review> scoped = focus == null
                ? counted
                : counted.stream().filter(review -> focus.equals(monthOf(review))).toList();
        List<ProjectBrief.Pick> signals = new ArrayList<>();
        signals.add(alertOf(top, focus, aspectMonthNeg));
        signals.add(hitOf(scoped, competitors, mainModel, aspectNeg, aspectQuote));
        signals.add(burstOf(counted, focus, negByMonth));
        int percent = analyzed <= 0 ? 0 : (int) Math.round(neg * 100.0 / analyzed);
        long monthNeg = focus == null
                ? neg
                : counted.stream().filter(review -> focus.equals(monthOf(review)) && "neg".equals(review.getSentiment())).count();
        List<ImprovementItem> improvements = improvementItems(attrs, monthNeg, counted);
        return ProjectBrief.builder()
                .headline(top == null ? "还没有能改品的判断" : top.getTitle())
                .quote(top == null ? "" : top.getQuote())
                .monthLabel(focus == null ? "" : focus.getMonthValue() + " 月")
                .counted(scopedCount)
                .negPercent(percent)
                .mode(clustered ? "clustered" : "aspect")
                .issues(issues)
                .platforms(platformRows(platforms))
                .signals(signals)
                .improvements(improvements)
                .build();
    }

    private static List<ImprovementItem> improvementItems(
            List<AspectAttribution> attrs,
            long totalNeg,
            List<Review> counted
    ) {
        List<ImprovementComposer.Draft> drafts = ImprovementComposer.compose(attrs, totalNeg);
        if (drafts.isEmpty()) {
            return List.of();
        }
        Map<Long, Review> byId = new HashMap<>();
        for (Review review : counted) {
            if (review.getId() != null) {
                byId.put(review.getId(), review);
            }
        }
        List<ImprovementItem> out = new ArrayList<>(drafts.size());
        for (ImprovementComposer.Draft draft : drafts) {
            List<EvidenceView> evidences = new ArrayList<>();
            if (draft.reviewIds() != null) {
                for (Long reviewId : draft.reviewIds()) {
                    Review review = byId.get(reviewId);
                    if (review == null) {
                        continue;
                    }
                    evidences.add(toEvidence(review, draft.aspect()));
                    if (evidences.size() >= 3) {
                        break;
                    }
                }
            }
            if (evidences.isEmpty() && StringUtils.hasText(draft.quote())) {
                evidences.add(EvidenceView.builder()
                        .id(draft.reviewIds() == null || draft.reviewIds().isEmpty() ? null : draft.reviewIds().get(0))
                        .reviewId(draft.reviewIds() == null || draft.reviewIds().isEmpty() ? null : draft.reviewIds().get(0))
                        .aspectName(draft.aspect())
                        .sentiment("neg")
                        .quote(draft.quote())
                        .content(draft.quote())
                        .build());
            }
            Long reviewId = draft.reviewIds() == null || draft.reviewIds().isEmpty()
                    ? null
                    : draft.reviewIds().get(0);
            out.add(ImprovementItem.builder()
                    .key(draft.key())
                    .priority(draft.priority())
                    .priorityLabel(draft.priorityLabel())
                    .problem(draft.problem())
                    .impact(draft.impact())
                    .action(draft.action())
                    .aspect(draft.aspect())
                    .name(draft.name())
                    .count(draft.count())
                    .quote(draft.quote())
                    .reviewId(reviewId)
                    .reviewIds(draft.reviewIds())
                    .evidences(evidences)
                    .build());
        }
        return out;
    }

    private static EvidenceView toEvidence(Review row, String aspect) {
        String content = MaskingUtil.maskReview(row.getContent());
        String sentiment = StringUtils.hasText(row.getSentiment()) ? row.getSentiment() : "neg";
        return EvidenceView.builder()
                .id(row.getId())
                .reviewId(row.getId())
                .aspectName(aspect)
                .sentiment(sentiment)
                .quote(content)
                .platform(row.getPlatform())
                .content(content)
                .reviewTime(row.getReviewTime())
                .build();
    }

    private static YearMonth resolveFocus(List<Review> counted, String monthRaw) {
        if (StringUtils.hasText(monthRaw)) {
            try {
                return YearMonth.parse(monthRaw.trim());
            } catch (Exception e) {
                return null;
            }
        }
        YearMonth latest = null;
        for (Review review : counted) {
            YearMonth month = monthOf(review);
            if (month != null && (latest == null || month.isAfter(latest))) {
                latest = month;
            }
        }
        return latest;
    }

    private List<ProjectBrief.Pick> clusterIssues(
            List<AspectAttribution> attrs,
            String monthPrefix,
            Map<Long, Review> byId
    ) {
        if (attrs == null || attrs.isEmpty()) {
            return List.of();
        }
        String prefix = StringUtils.hasText(monthPrefix) ? monthPrefix : "本月";
        List<ProjectBrief.Pick> out = new ArrayList<>();
        for (AspectAttribution row : attrs) {
            if (row == null || row.isUnavailable() || row.getClusters() == null || !StringUtils.hasText(row.getAspect())) {
                continue;
            }
            for (AspectAttribution.Cluster cluster : row.getClusters()) {
                if (cluster == null || !StringUtils.hasText(cluster.getName()) || cluster.getCount() < 2) {
                    continue;
                }
                List<Long> ids = distinctIds(cluster.getReviewIds());
                Long reviewId = ids.isEmpty() ? null : ids.get(0);
                out.add(ProjectBrief.Pick.builder()
                        .key("cluster:" + row.getAspect() + ":" + cluster.getGroupId())
                        .kind("cluster")
                        .name(cluster.getName())
                        .title(prefix + "先改" + cluster.getName())
                        .count(cluster.getCount())
                        .quote(cluster.getQuote() == null ? "" : cluster.getQuote())
                        .aspect(row.getAspect())
                        .reviewId(reviewId)
                        .reason(cluster.getSummary() == null ? "" : cluster.getSummary().trim())
                        .reviewIds(ids)
                        .evidences(evidenceViews(ids, row.getAspect(), byId))
                        .build());
            }
        }
        out.sort(Comparator.comparingLong(ProjectBrief.Pick::getCount).reversed());
        if (out.size() <= 3) {
            return out;
        }
        return out.subList(0, 3);
    }

    private static List<Long> distinctIds(List<Long> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Long> out = new ArrayList<>();
        for (Long id : raw) {
            if (id != null && !out.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    private static List<EvidenceView> evidenceViews(List<Long> ids, String aspect, Map<Long, Review> byId) {
        List<EvidenceView> out = new ArrayList<>();
        for (Long id : ids) {
            Review review = byId.get(id);
            if (review == null) {
                continue;
            }
            out.add(toEvidence(review, aspect));
            if (out.size() >= 3) {
                break;
            }
        }
        return out;
    }

    private ProjectBrief.Pick alertOf(
            ProjectBrief.Pick top,
            YearMonth latest,
            Map<String, Map<YearMonth, Long>> aspectMonthNeg
    ) {
        if (top == null) {
            return signal("alert", "预警", "还没有差评可对照", "", "", null);
        }
        long recent = monthCount(aspectMonthNeg.get(top.getName()), latest);
        long prev = monthCount(aspectMonthNeg.get(top.getName()), latest == null ? null : latest.minusMonths(1));
        String title = recent > prev
                ? top.getName() + "负向变多，先看" + top.getName()
                : "先看" + top.getName();
        return signal("alert", "预警", title, top.getQuote(), top.getAspect(), top.getReviewId());
    }

    private ProjectBrief.Pick hitOf(
            List<Review> counted,
            List<String> competitors,
            String mainModel,
            Map<String, long[]> aspectNeg,
            Map<String, Review> aspectQuote
    ) {
        if (competitors.isEmpty()) {
            return signal("hit", "爆品", "还没填写竞品，填上后才能看它靠什么卖", "", "", null);
        }
        boolean anyCompetitorReview = counted.stream().anyMatch(review -> matchesAny(review.getProductName(), competitors));
        if (!anyCompetitorReview) {
            return signal("hit", "爆品", "还没有竞品原评，导入带商品名的评论后再看", "", "", null);
        }
        String best = null;
        long bestGap = 0;
        for (Map.Entry<String, long[]> entry : aspectNeg.entrySet()) {
            long ours = entry.getValue()[0];
            if (ours < 2) {
                continue;
            }
            if (ours > bestGap) {
                bestGap = ours;
                best = entry.getKey();
            }
        }
        if (best == null) {
            return signal("hit", "爆品", "竞品评论已在，本品还没有成类的差评", "", "", null);
        }
        Review quote = aspectQuote.get(best);
        String rival = competitors.get(0);
        String ours = StringUtils.hasText(mainModel) ? mainModel : "本品";
        return signal(
                "hit",
                "爆品",
                rival + "和" + ours + "放在一起看，本品差评最多的是" + best,
                quoteOf(quote),
                best,
                quote == null ? null : quote.getId()
        );
    }

    private ProjectBrief.Pick burstOf(List<Review> counted, YearMonth latest, Map<YearMonth, Long> negByMonth) {
        if (latest == null) {
            return signal("burst", "突发", "评论没有时间，看不出哪天突然在说", "", "", null);
        }
        long recent = negByMonth.getOrDefault(latest, 0L);
        long prev = negByMonth.getOrDefault(latest.minusMonths(1), 0L);
        if (recent >= 4 && recent >= prev * 2) {
            Review quote = counted.stream()
                    .filter(review -> "neg".equals(review.getSentiment()) && latest.equals(monthOf(review)))
                    .max(Comparator.comparing(Review::getReviewTime, Comparator.nullsLast(Comparator.naturalOrder())))
                    .orElse(null);
            return signal("burst", "突发", latest.getMonthValue() + " 月负向突然变多", quoteOf(quote), "", quote == null ? null : quote.getId());
        }
        return signal("burst", "突发", "最近没有突然集中的差评", "", "", null);
    }

    private static ProjectBrief.Pick signal(String key, String kind, String title, String quote, String aspect, Long reviewId) {
        return ProjectBrief.Pick.builder()
                .key(key)
                .kind(kind)
                .name(kind)
                .title(title)
                .quote(quote == null ? "" : quote)
                .aspect(aspect == null ? "" : aspect)
                .reviewId(reviewId)
                .build();
    }

    private static long monthCount(Map<YearMonth, Long> months, YearMonth month) {
        if (months == null || month == null) {
            return 0;
        }
        return months.getOrDefault(month, 0L);
    }

    private List<ProjectBrief.PlatformCount> platformRows(Map<String, Long> platforms) {
        return platforms.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, Long>>comparingLong(Map.Entry::getValue).reversed())
                .map(entry -> ProjectBrief.PlatformCount.builder().platform(entry.getKey()).count(entry.getValue()).build())
                .toList();
    }

    private List<String> competitorsOf(Project project) {
        if (project == null || !StringUtils.hasText(project.getCompetitors())) {
            return List.of();
        }
        try {
            List<String> rows = objectMapper.readValue(project.getCompetitors(), new TypeReference<>() {});
            return rows.stream().filter(StringUtils::hasText).map(String::trim).toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private static boolean matchesAny(String productName, List<String> names) {
        if (!StringUtils.hasText(productName)) {
            return false;
        }
        for (String name : names) {
            if (productName.contains(name)) {
                return true;
            }
        }
        return false;
    }

    private static YearMonth monthOf(Review review) {
        LocalDateTime time = review.getReviewTime();
        return time == null ? null : YearMonth.from(time);
    }

    private static boolean newer(Review candidate, Review current) {
        if (candidate.getReviewTime() == null) {
            return false;
        }
        if (current.getReviewTime() == null) {
            return true;
        }
        return candidate.getReviewTime().isAfter(current.getReviewTime());
    }

    private static String quoteOf(Review review) {
        if (review == null || !StringUtils.hasText(review.getContent())) {
            return "";
        }
        String text = MaskingUtil.maskReview(review.getContent()).replaceAll("\\s+", " ").trim();
        if (text.length() <= 42) {
            return text;
        }
        return text.substring(0, 42) + "…";
    }
}
