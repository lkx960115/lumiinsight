package com.lumiinsight.modules.review;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumiinsight.common.util.MaskingUtil;
import com.lumiinsight.modules.project.ProjectService;
import com.lumiinsight.modules.project.entity.Project;
import com.lumiinsight.modules.review.dto.ProjectOverview;
import com.lumiinsight.modules.review.dto.ReviewAspectView;
import com.lumiinsight.modules.review.dto.ReviewView;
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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class ReviewQueryService {

    private final ReviewMapper reviewMapper;
    private final ReviewAspectMapper reviewAspectMapper;
    private final ProjectService projectService;
    private final ObjectMapper objectMapper;

    public ReviewQueryService(
            ReviewMapper reviewMapper,
            ReviewAspectMapper reviewAspectMapper,
            ProjectService projectService,
            ObjectMapper objectMapper
    ) {
        this.reviewMapper = reviewMapper;
        this.reviewAspectMapper = reviewAspectMapper;
        this.projectService = projectService;
        this.objectMapper = objectMapper;
    }

    public ProjectOverview overview(Long projectId) {
        return overview(projectId, null);
    }

    public ProjectOverview overview(Long projectId, String month) {
        projectService.requireVisible(projectId);
        return overviewUnchecked(projectId, month);
    }

    public ProjectOverview overviewUnchecked(Long projectId) {
        return overviewUnchecked(projectId, null);
    }

    public ProjectOverview overviewUnchecked(Long projectId, String monthRaw) {
        YearMonth focus = parseMonth(monthRaw);
        long imported = reviewMapper.selectCount(
                new LambdaQueryWrapper<Review>().eq(Review::getProjectId, projectId)
        );
        List<Review> allCounted = reviewMapper.selectList(
                new LambdaQueryWrapper<Review>()
                        .eq(Review::getProjectId, projectId)
                        .eq(Review::getCounted, 1)
        );
        // 按月情感走势始终看全量，方便点月份切换；有效评论/情感/方面跟洞察月份走
        List<Review> counted = focus == null
                ? allCounted
                : allCounted.stream().filter(review -> focus.equals(monthOf(review))).toList();
        long pos = 0;
        long neg = 0;
        long neu = 0;
        long analyzed = 0;
        Set<Long> countedIds = new HashSet<>();
        for (Review review : counted) {
            countedIds.add(review.getId());
            if (!StringUtils.hasText(review.getSentiment())) {
                continue;
            }
            analyzed++;
            if ("pos".equals(review.getSentiment())) {
                pos++;
            } else if ("neg".equals(review.getSentiment())) {
                neg++;
            } else {
                neu++;
            }
        }
        Map<String, long[]> grouped = new HashMap<>();
        if (!countedIds.isEmpty()) {
            List<ReviewAspect> rows = reviewAspectMapper.selectList(
                    new LambdaQueryWrapper<ReviewAspect>().eq(ReviewAspect::getProjectId, projectId)
            );
            for (ReviewAspect row : rows) {
                if (row.getReviewId() == null || !countedIds.contains(row.getReviewId()) || !StringUtils.hasText(row.getAspectName())) {
                    continue;
                }
                long[] counts = grouped.computeIfAbsent(row.getAspectName(), key -> new long[3]);
                if ("pos".equals(row.getSentiment())) {
                    counts[0]++;
                } else if ("neg".equals(row.getSentiment())) {
                    counts[1]++;
                } else {
                    counts[2]++;
                }
            }
        }
        List<ProjectOverview.AspectItem> aspects = new ArrayList<>();
        for (Map.Entry<String, long[]> entry : grouped.entrySet()) {
            long[] counts = entry.getValue();
            aspects.add(ProjectOverview.AspectItem.builder()
                    .name(entry.getKey())
                    .pos(counts[0])
                    .neg(counts[1])
                    .neu(counts[2])
                    .total(counts[0] + counts[1] + counts[2])
                    .build());
        }
        aspects.sort(Comparator.comparingLong(ProjectOverview.AspectItem::getTotal).reversed());
        List<ProjectOverview.MonthItem> months = new ArrayList<>();
        Map<String, long[]> byMonth = new java.util.TreeMap<>();
        for (Review review : allCounted) {
            if (review.getReviewTime() == null || !StringUtils.hasText(review.getSentiment())) {
                continue;
            }
            String key = YearMonth.from(review.getReviewTime()).toString();
            long[] bucket = byMonth.computeIfAbsent(key, ignored -> new long[3]);
            if ("pos".equals(review.getSentiment())) {
                bucket[0]++;
            } else if ("neg".equals(review.getSentiment())) {
                bucket[1]++;
            } else {
                bucket[2]++;
            }
        }
        for (Map.Entry<String, long[]> entry : byMonth.entrySet()) {
            long[] bucket = entry.getValue();
            months.add(ProjectOverview.MonthItem.builder()
                    .label(entry.getKey())
                    .pos(bucket[0])
                    .neg(bucket[1])
                    .neu(bucket[2])
                    .build());
        }
        return ProjectOverview.builder()
                .imported(imported)
                .countedAll(allCounted.size())
                .counted(counted.size())
                .analyzed(analyzed)
                .pos(pos)
                .neg(neg)
                .neu(neu)
                .aspects(aspects)
                .months(months)
                .build();
    }

    private static YearMonth parseMonth(String monthRaw) {
        if (!StringUtils.hasText(monthRaw)) {
            return null;
        }
        try {
            return YearMonth.parse(monthRaw.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static YearMonth monthOf(Review review) {
        if (review == null || review.getReviewTime() == null) {
            return null;
        }
        return YearMonth.from(review.getReviewTime());
    }

    public Page<ReviewView> page(
            Long projectId,
            long page,
            long size,
            String platform,
            String keyword,
            Integer counted,
            String aspect,
            String sentiment,
            String month,
            String party
    ) {
        Project project = projectService.requireVisible(projectId);
        LambdaQueryWrapper<Review> q = new LambdaQueryWrapper<Review>()
                .eq(Review::getProjectId, projectId)
                .eq(StringUtils.hasText(platform), Review::getPlatform, platform)
                .like(StringUtils.hasText(keyword), Review::getContent, keyword)
                .eq(counted != null, Review::getCounted, counted)
                .eq(StringUtils.hasText(sentiment), Review::getSentiment, sentiment)
                .orderByDesc(Review::getId);
        applyMonth(q, month);
        Set<Long> idFilter = null;
        if (StringUtils.hasText(aspect)) {
            List<ReviewAspect> hits = reviewAspectMapper.selectList(
                    new LambdaQueryWrapper<ReviewAspect>()
                            .eq(ReviewAspect::getProjectId, projectId)
                            .eq(ReviewAspect::getAspectName, aspect)
            );
            idFilter = new HashSet<>();
            for (ReviewAspect hit : hits) {
                if (hit.getReviewId() != null) {
                    idFilter.add(hit.getReviewId());
                }
            }
            if (idFilter.isEmpty()) {
                return emptyPage(page, size);
            }
            if (counted == null) {
                q.eq(Review::getCounted, 1);
            }
        }
        if (StringUtils.hasText(party)) {
            Set<Long> partyIds = partyIds(project, party);
            if (partyIds.isEmpty()) {
                return emptyPage(page, size);
            }
            if (idFilter == null) {
                idFilter = partyIds;
            } else {
                idFilter.retainAll(partyIds);
                if (idFilter.isEmpty()) {
                    return emptyPage(page, size);
                }
            }
        }
        if (idFilter != null) {
            q.in(Review::getId, idFilter);
        }
        Page<Review> raw = reviewMapper.selectPage(new Page<>(page, size), q);
        List<ReviewView> views = raw.getRecords().stream().map(this::toView).toList();
        fillAspects(views);
        Page<ReviewView> out = new Page<>(raw.getCurrent(), raw.getSize(), raw.getTotal());
        out.setRecords(views);
        return out;
    }

    public boolean matchesFilters(ReviewView view, String platform, String aspect, String sentiment, String month, String party, Project project) {
        if (view == null) {
            return false;
        }
        if (StringUtils.hasText(platform) && !platform.equals(view.getPlatform())) {
            return false;
        }
        if (StringUtils.hasText(sentiment) && !sentiment.equals(view.getSentiment())) {
            return false;
        }
        if (StringUtils.hasText(aspect) && !hasAspectName(view, aspect)) {
            return false;
        }
        if (StringUtils.hasText(month)) {
            if (view.getReviewTime() == null) {
                return false;
            }
            try {
                if (!YearMonth.from(view.getReviewTime()).equals(YearMonth.parse(month.trim()))) {
                    return false;
                }
            } catch (Exception e) {
                return false;
            }
        }
        if (StringUtils.hasText(party)) {
            return matchesParty(view.getProductName(), party.trim(), project);
        }
        return true;
    }

    private Set<Long> partyIds(Project project, String party) {
        List<Review> rows = reviewMapper.selectList(
                new LambdaQueryWrapper<Review>()
                        .eq(Review::getProjectId, project.getId())
                        .select(Review::getId, Review::getProductName)
        );
        Set<Long> ids = new HashSet<>();
        for (Review row : rows) {
            if (row.getId() != null && matchesParty(row.getProductName(), party, project)) {
                ids.add(row.getId());
            }
        }
        return ids;
    }

    private boolean matchesParty(String productName, String party, Project project) {
        if (!StringUtils.hasText(party)) {
            return true;
        }
        List<String> rivals = competitorsOf(project);
        if ("own".equalsIgnoreCase(party)) {
            if (firstMatch(productName, rivals) != null) {
                return false;
            }
            if (!StringUtils.hasText(productName)) {
                return true;
            }
            return firstMatch(productName, ownNames(project)) != null;
        }
        return firstMatch(productName, List.of(party)) != null;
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

    private static List<String> ownNames(Project project) {
        List<String> names = new ArrayList<>();
        if (project == null) {
            return names;
        }
        if (StringUtils.hasText(project.getMainModel())) {
            names.add(project.getMainModel().trim());
        }
        if (StringUtils.hasText(project.getBrand())) {
            names.add(project.getBrand().trim());
        }
        if (StringUtils.hasText(project.getName())) {
            names.add(project.getName().trim());
        }
        return names;
    }

    private static String firstMatch(String product, List<String> names) {
        if (!StringUtils.hasText(product) || names == null || names.isEmpty()) {
            return null;
        }
        String haystack = product.toLowerCase(Locale.ROOT);
        for (String name : names) {
            if (StringUtils.hasText(name) && haystack.contains(name.toLowerCase(Locale.ROOT))) {
                return name;
            }
        }
        return null;
    }

    private static void applyMonth(LambdaQueryWrapper<Review> q, String month) {
        if (!StringUtils.hasText(month)) {
            return;
        }
        try {
            YearMonth ym = YearMonth.parse(month.trim());
            LocalDateTime start = ym.atDay(1).atStartOfDay();
            LocalDateTime end = ym.plusMonths(1).atDay(1).atStartOfDay();
            q.ge(Review::getReviewTime, start).lt(Review::getReviewTime, end);
        } catch (Exception ignored) {
            q.apply("1 = 0");
        }
    }

    private static boolean hasAspectName(ReviewView view, String aspect) {
        if (view.getAspects() != null) {
            return view.getAspects().stream().anyMatch(item -> aspect.equals(item.getName()));
        }
        return StringUtils.hasText(view.getAspectHits()) && view.getAspectHits().contains(aspect);
    }

    private static Page<ReviewView> emptyPage(long page, long size) {
        Page<ReviewView> empty = new Page<>(page, size, 0);
        empty.setRecords(List.of());
        return empty;
    }

    public List<ReviewView> viewsInOrder(Long projectId, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Review> rows = reviewMapper.selectList(
                new LambdaQueryWrapper<Review>()
                        .eq(Review::getProjectId, projectId)
                        .eq(Review::getCounted, 1)
                        .in(Review::getId, ids)
        );
        Map<Long, Review> byId = new HashMap<>();
        for (Review row : rows) {
            byId.put(row.getId(), row);
        }
        List<ReviewView> views = new ArrayList<>();
        for (Long id : ids) {
            Review row = byId.get(id);
            if (row != null) {
                views.add(toView(row));
            }
        }
        fillAspects(views);
        return views;
    }

    private void fillAspects(List<ReviewView> views) {
        if (views.isEmpty()) {
            return;
        }
        List<Long> ids = views.stream().map(ReviewView::getId).toList();
        List<ReviewAspect> rows = reviewAspectMapper.selectList(
                new LambdaQueryWrapper<ReviewAspect>().in(ReviewAspect::getReviewId, ids)
        );
        Map<Long, List<ReviewAspectView>> grouped = new HashMap<>();
        for (ReviewAspect row : rows) {
            grouped.computeIfAbsent(row.getReviewId(), key -> new ArrayList<>()).add(
                    ReviewAspectView.builder()
                            .name(row.getAspectName())
                            .sentiment(row.getSentiment())
                            .reason(row.getReason())
                            .confidence(row.getConfidence())
                            .source(row.getSource())
                            .build()
            );
        }
        for (ReviewView view : views) {
            view.setAspects(grouped.getOrDefault(view.getId(), List.of()));
        }
    }

    private ReviewView toView(Review r) {
        return ReviewView.builder()
                .id(r.getId())
                .platform(r.getPlatform())
                .productId(r.getProductId())
                .reviewId(r.getReviewId())
                .content(MaskingUtil.maskReview(r.getContent()))
                .reviewTime(r.getReviewTime())
                .likeCount(r.getLikeCount())
                .productName(r.getProductName())
                .sourceUrl(r.getSourceUrl())
                .cleanTags(r.getCleanTags())
                .cleanReason(r.getCleanReason())
                .aspectHits(r.getAspectHits())
                .counted(r.getCounted())
                .sentiment(r.getSentiment())
                .sentimentReason(r.getSentimentReason())
                .sentimentConfidence(r.getSentimentConfidence())
                .analyzeSource(r.getAnalyzeSource())
                .build();
    }
}
