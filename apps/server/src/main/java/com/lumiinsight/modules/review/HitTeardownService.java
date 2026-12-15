package com.lumiinsight.modules.review;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumiinsight.common.util.MaskingUtil;
import com.lumiinsight.modules.project.ProjectService;
import com.lumiinsight.modules.project.entity.Project;
import com.lumiinsight.modules.project.mapper.ProjectMapper;
import com.lumiinsight.modules.review.dto.HitTeardown;
import com.lumiinsight.modules.review.entity.Review;
import com.lumiinsight.modules.review.entity.ReviewAspect;
import com.lumiinsight.modules.review.mapper.ReviewAspectMapper;
import com.lumiinsight.modules.review.mapper.ReviewMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class HitTeardownService {

    private final ProjectService projectService;
    private final ProjectMapper projectMapper;
    private final ReviewMapper reviewMapper;
    private final ReviewAspectMapper reviewAspectMapper;
    private final ObjectMapper objectMapper;

    public HitTeardownService(
            ProjectService projectService,
            ProjectMapper projectMapper,
            ReviewMapper reviewMapper,
            ReviewAspectMapper reviewAspectMapper,
            ObjectMapper objectMapper
    ) {
        this.projectService = projectService;
        this.projectMapper = projectMapper;
        this.reviewMapper = reviewMapper;
        this.reviewAspectMapper = reviewAspectMapper;
        this.objectMapper = objectMapper;
    }

    public HitTeardown teardown(Long projectId, String rival) {
        return teardown(projectId, rival, null);
    }

    public HitTeardown teardown(Long projectId, String rival, String month) {
        projectService.requireVisible(projectId);
        return teardownUnchecked(projectId, rival, month);
    }

    public HitTeardown teardownUnchecked(Long projectId, String rival) {
        return teardownUnchecked(projectId, rival, null);
    }

    public HitTeardown teardownUnchecked(Long projectId, String rival, String monthRaw) {
        Project project = projectMapper.selectById(projectId);
        List<String> rivals = competitorsOf(project);
        String ownName = ownNameOf(project);
        if (rivals.isEmpty()) {
            return HitTeardown.builder()
                    .rival("")
                    .ownName(ownName)
                    .rivals(List.of())
                    .headline("")
                    .message("还没填写竞品。点编辑补上名称，并导入带对应商品名的评论。")
                    .productNames(List.of())
                    .aspects(List.of())
                    .build();
        }
        YearMonth focus = parseMonth(monthRaw);
        List<Review> counted = reviewMapper.selectList(
                new LambdaQueryWrapper<Review>()
                        .eq(Review::getProjectId, projectId)
                        .eq(Review::getCounted, 1)
        );
        if (focus != null) {
            counted = counted.stream()
                    .filter(review -> focus.equals(monthOf(review)))
                    .toList();
        }
        Map<Long, Review> byId = new HashMap<>();
        List<Review> ownReviews = new ArrayList<>();
        Map<String, List<Review>> rivalReviews = new LinkedHashMap<>();
        Map<String, Long> productCounts = new LinkedHashMap<>();
        for (String name : rivals) {
            rivalReviews.put(name, new ArrayList<>());
        }
        for (Review review : counted) {
            if (review.getId() == null) {
                continue;
            }
            byId.put(review.getId(), review);
            String product = review.getProductName() == null ? "" : review.getProductName().trim();
            if (StringUtils.hasText(product)) {
                productCounts.merge(product, 1L, Long::sum);
            }
            String matched = firstMatch(product, rivals);
            if (matched != null) {
                rivalReviews.get(matched).add(review);
            } else if (isOwnProduct(product, project, ownName)) {
                ownReviews.add(review);
            }
        }
        List<String> productNames = productCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .limit(8)
                .toList();
        List<String> present = rivals.stream().filter(name -> !rivalReviews.get(name).isEmpty()).toList();
        if (present.isEmpty()) {
            if (focus != null && counted.isEmpty()) {
                return HitTeardown.builder()
                        .rival(rivals.get(0))
                        .ownName(ownName)
                        .rivals(rivals)
                        .headline("")
                        .message(focus.getMonthValue() + " 月还没有有效评论可拆。换一个月，或先同步评价并完成清洗并分析。")
                        .productNames(productNames)
                        .aspects(List.of())
                        .build();
            }
            String seen = productNames.isEmpty() ? "还没有带商品名的评论" : ("评论里现在有：" + String.join("、", productNames));
            String monthHint = focus == null ? "" : (focus.getMonthValue() + " 月");
            return HitTeardown.builder()
                    .rival(rivals.get(0))
                    .ownName(ownName)
                    .rivals(rivals)
                    .headline("")
                    .message("竞品「" + rivals.get(0) + "」和" + monthHint + "评论商品名对不上。" + seen + "。把竞品改成其中的名字，或同步/导入带竞品商品名的评论。")
                    .productNames(productNames)
                    .aspects(List.of())
                    .build();
        }
        String selected = firstMatch(rival == null ? "" : rival, present);
        if (selected == null) {
            selected = present.get(0);
        }
        Map<Long, List<ReviewAspect>> aspectsByReview = new HashMap<>();
        if (!byId.isEmpty()) {
            List<ReviewAspect> rows = reviewAspectMapper.selectList(
                    new LambdaQueryWrapper<ReviewAspect>().eq(ReviewAspect::getProjectId, projectId)
            );
            for (ReviewAspect row : rows) {
                if (row.getReviewId() == null || !byId.containsKey(row.getReviewId()) || !StringUtils.hasText(row.getAspectName())) {
                    continue;
                }
                aspectsByReview.computeIfAbsent(row.getReviewId(), key -> new ArrayList<>()).add(row);
            }
        }
        Map<String, AspectBucket> buckets = new LinkedHashMap<>();
        collect(buckets, rivalReviews.get(selected), aspectsByReview, true);
        collect(buckets, ownReviews, aspectsByReview, false);
        List<HitTeardown.AspectHit> aspects = new ArrayList<>();
        for (AspectBucket bucket : buckets.values()) {
            if (bucket.rivalPos == 0 && bucket.ownNeg == 0) {
                continue;
            }
            boolean gap = bucket.rivalPos > 0 && bucket.ownNeg > 0;
            aspects.add(HitTeardown.AspectHit.builder()
                    .aspect(bucket.aspect)
                    .rivalPos(bucket.rivalPos)
                    .ownPos(bucket.ownPos)
                    .ownNeg(bucket.ownNeg)
                    .gap(gap)
                    .rivalQuote(quoteOf(bucket.rivalPosReview))
                    .ownQuote(quoteOf(bucket.ownNegReview))
                    .rivalReviewId(bucket.rivalPosReview == null ? null : bucket.rivalPosReview.getId())
                    .ownReviewId(bucket.ownNegReview == null ? null : bucket.ownNegReview.getId())
                    .build());
        }
        aspects.sort(Comparator
                .comparing((HitTeardown.AspectHit row) -> !row.isGap())
                .thenComparingLong(HitTeardown.AspectHit::getOwnNeg).reversed()
                .thenComparingLong(HitTeardown.AspectHit::getRivalPos).reversed());
        if (aspects.size() > 8) {
            aspects = new ArrayList<>(aspects.subList(0, 8));
        }
        if (aspects.isEmpty()) {
            String emptyMsg = focus == null
                    ? "竞品原评还没有可拆的方面。请先清洗并分析。"
                    : (focus.getMonthValue() + " 月竞品原评还没有可拆的方面。换一个月，或先清洗并分析。");
            return HitTeardown.builder()
                    .rival(selected)
                    .ownName(ownName)
                    .rivals(rivals)
                    .headline("")
                    .message(emptyMsg)
                    .productNames(productNames)
                    .aspects(List.of())
                    .build();
        }
        HitTeardown.AspectHit sell = aspects.stream()
                .filter(row -> row.getRivalPos() > 0)
                .max(Comparator.comparingLong(HitTeardown.AspectHit::getRivalPos))
                .orElse(aspects.get(0));
        HitTeardown.AspectHit gap = aspects.stream()
                .filter(HitTeardown.AspectHit::isGap)
                .max(Comparator.comparingLong(HitTeardown.AspectHit::getOwnNeg))
                .orElse(null);
        String headline;
        if (gap != null) {
            headline = selected + "靠" + sell.getAspect() + "在卖，本品卡在" + gap.getAspect();
        } else {
            headline = selected + "被夸最多的是" + sell.getAspect();
        }
        HitTeardown.AspectHit quoteRow = gap != null ? gap : sell;
        return HitTeardown.builder()
                .rival(selected)
                .ownName(ownName)
                .rivals(rivals)
                .headline(headline)
                .rivalQuote(quoteRow.getRivalQuote())
                .ownQuote(quoteRow.getOwnQuote())
                .rivalReviewId(quoteRow.getRivalReviewId())
                .ownReviewId(quoteRow.getOwnReviewId())
                .message("")
                .productNames(productNames)
                .aspects(aspects)
                .build();
    }

    private static void collect(
            Map<String, AspectBucket> buckets,
            List<Review> reviews,
            Map<Long, List<ReviewAspect>> aspectsByReview,
            boolean rival
    ) {
        if (reviews == null) {
            return;
        }
        for (Review review : reviews) {
            List<ReviewAspect> rows = aspectsByReview.get(review.getId());
            if (rows == null) {
                continue;
            }
            for (ReviewAspect row : rows) {
                String aspect = row.getAspectName().trim();
                AspectBucket bucket = buckets.computeIfAbsent(aspect, AspectBucket::new);
                if (rival) {
                    if ("pos".equals(row.getSentiment())) {
                        bucket.rivalPos++;
                        if (bucket.rivalPosReview == null || newer(review, bucket.rivalPosReview)) {
                            bucket.rivalPosReview = review;
                        }
                    }
                } else {
                    if ("pos".equals(row.getSentiment())) {
                        bucket.ownPos++;
                    } else if ("neg".equals(row.getSentiment())) {
                        bucket.ownNeg++;
                        if (bucket.ownNegReview == null || newer(review, bucket.ownNegReview)) {
                            bucket.ownNegReview = review;
                        }
                    }
                }
            }
        }
    }

    private static boolean newer(Review left, Review right) {
        if (left.getReviewTime() == null) {
            return false;
        }
        if (right.getReviewTime() == null) {
            return true;
        }
        return left.getReviewTime().isAfter(right.getReviewTime());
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

    private static String ownNameOf(Project project) {
        if (project == null) {
            return "本品";
        }
        if (StringUtils.hasText(project.getMainModel())) {
            return project.getMainModel();
        }
        if (StringUtils.hasText(project.getBrand())) {
            return project.getBrand();
        }
        return StringUtils.hasText(project.getName()) ? project.getName() : "本品";
    }

    private static boolean isOwnProduct(String product, Project project, String ownKey) {
        if (!StringUtils.hasText(product)) {
            return true;
        }
        List<String> names = new ArrayList<>();
        if (StringUtils.hasText(ownKey)) {
            names.add(ownKey);
        }
        if (project != null) {
            if (StringUtils.hasText(project.getName())) {
                names.add(project.getName());
            }
            if (StringUtils.hasText(project.getBrand())) {
                names.add(project.getBrand());
            }
            if (StringUtils.hasText(project.getMainModel())) {
                names.add(project.getMainModel());
            }
        }
        return firstMatch(product, names) != null;
    }

    private static String firstMatch(String product, List<String> names) {
        if (!StringUtils.hasText(product) || names == null) {
            return null;
        }
        for (String name : names) {
            if (StringUtils.hasText(name) && product.toLowerCase().contains(name.toLowerCase())) {
                return name;
            }
        }
        return null;
    }

    private static final class AspectBucket {
        private final String aspect;
        private long rivalPos;
        private long ownPos;
        private long ownNeg;
        private Review rivalPosReview;
        private Review ownNegReview;

        private AspectBucket(String aspect) {
            this.aspect = aspect;
        }
    }
}
