package com.lumiinsight.modules.review;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lumiinsight.common.util.MaskingUtil;
import com.lumiinsight.modules.project.ProjectService;
import com.lumiinsight.modules.review.dto.MoodTimeline;
import com.lumiinsight.modules.review.entity.Review;
import com.lumiinsight.modules.review.entity.ReviewAspect;
import com.lumiinsight.modules.review.mapper.ReviewAspectMapper;
import com.lumiinsight.modules.review.mapper.ReviewMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class MoodTimelineService {

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MIN_BURST_NEG = 4;

    private final ProjectService projectService;
    private final ReviewMapper reviewMapper;
    private final ReviewAspectMapper reviewAspectMapper;

    public MoodTimelineService(
            ProjectService projectService,
            ReviewMapper reviewMapper,
            ReviewAspectMapper reviewAspectMapper
    ) {
        this.projectService = projectService;
        this.reviewMapper = reviewMapper;
        this.reviewAspectMapper = reviewAspectMapper;
    }

    public MoodTimeline timeline(Long projectId) {
        projectService.requireVisible(projectId);
        return timelineUnchecked(projectId);
    }

    public MoodTimeline timelineUnchecked(Long projectId) {
        List<Review> counted = reviewMapper.selectList(
                new LambdaQueryWrapper<Review>()
                        .eq(Review::getProjectId, projectId)
                        .eq(Review::getCounted, 1)
        );
        Map<Long, Review> byId = new HashMap<>();
        Map<YearMonth, MonthBucket> months = new LinkedHashMap<>();
        for (Review review : counted) {
            if (review.getId() == null) {
                continue;
            }
            byId.put(review.getId(), review);
            YearMonth month = monthOf(review);
            if (month == null) {
                continue;
            }
            MonthBucket bucket = months.computeIfAbsent(month, key -> new MonthBucket());
            bucket.volume++;
            if ("neg".equals(review.getSentiment())) {
                bucket.neg++;
                bucket.negReviews.add(review);
            } else if ("pos".equals(review.getSentiment())) {
                bucket.pos++;
            }
        }
        if (months.isEmpty()) {
            return MoodTimeline.builder()
                    .message("评论没有时间，无法沿月份看舆情。同步或导入带时间的评价后再看。")
                    .points(List.of())
                    .build();
        }
        Map<YearMonth, Map<String, AspectNeg>> aspectNeg = new HashMap<>();
        if (!byId.isEmpty()) {
            List<ReviewAspect> rows = reviewAspectMapper.selectList(
                    new LambdaQueryWrapper<ReviewAspect>().eq(ReviewAspect::getProjectId, projectId)
            );
            for (ReviewAspect row : rows) {
                if (!"neg".equals(row.getSentiment()) || row.getReviewId() == null || !StringUtils.hasText(row.getAspectName())) {
                    continue;
                }
                Review review = byId.get(row.getReviewId());
                YearMonth month = monthOf(review);
                if (month == null || !months.containsKey(month)) {
                    continue;
                }
                String aspect = row.getAspectName().trim();
                AspectNeg slot = aspectNeg
                        .computeIfAbsent(month, key -> new HashMap<>())
                        .computeIfAbsent(aspect, AspectNeg::new);
                slot.count++;
                if (slot.quote == null || newer(review, slot.quote)) {
                    slot.quote = review;
                }
            }
        }
        List<YearMonth> ordered = months.keySet().stream().sorted().toList();
        List<MoodTimeline.Point> points = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i++) {
            YearMonth month = ordered.get(i);
            MonthBucket bucket = months.get(month);
            long prevNeg = i == 0 ? 0L : months.get(ordered.get(i - 1)).neg;
            boolean burst = bucket.neg >= MIN_BURST_NEG && bucket.neg >= Math.max(1L, prevNeg) * 2;
            AspectNeg top = topAspect(aspectNeg.get(month));
            String aspect = top == null ? "" : top.aspect;
            Review quoteReview = top != null && top.quote != null
                    ? top.quote
                    : bucket.negReviews.stream().max(Comparator.comparing(Review::getReviewTime, Comparator.nullsLast(Comparator.naturalOrder()))).orElse(null);
            String title;
            if (burst && StringUtils.hasText(aspect)) {
                title = month.getMonthValue() + " 月 · " + aspect + "负向突然变多";
            } else if (burst) {
                title = month.getMonthValue() + " 月 · 负向突然变多";
            } else if (StringUtils.hasText(aspect) && bucket.neg > 0) {
                title = month.getMonthValue() + " 月 · " + aspect + "差评较多";
            } else if (bucket.volume > 0) {
                title = month.getMonthValue() + " 月 · 声量 " + bucket.volume;
            } else {
                title = month.getMonthValue() + " 月";
            }
            points.add(MoodTimeline.Point.builder()
                    .key(month.toString())
                    .label(month.getMonthValue() + " 月")
                    .title(title)
                    .volume(bucket.volume)
                    .neg(bucket.neg)
                    .pos(bucket.pos)
                    .burst(burst)
                    .aspect(aspect)
                    .quote(quoteOf(quoteReview))
                    .reviewId(quoteReview == null ? null : quoteReview.getId())
                    .quotes(quotesOf(bucket.negReviews, aspect, top == null ? null : top.quote))
                    .build());
        }
        points.sort(Comparator.comparing(MoodTimeline.Point::getKey).reversed());
        return MoodTimeline.builder().message("").points(points).build();
    }

    private static List<MoodTimeline.Quote> quotesOf(List<Review> negReviews, String aspect, Review preferred) {
        List<Review> ordered = new ArrayList<>();
        if (preferred != null) {
            ordered.add(preferred);
        }
        negReviews.stream()
                .sorted(Comparator.comparing(Review::getReviewTime, Comparator.nullsLast(Comparator.naturalOrder())).reversed())
                .forEach(review -> {
                    if (ordered.stream().noneMatch(row -> row.getId().equals(review.getId()))) {
                        ordered.add(review);
                    }
                });
        List<MoodTimeline.Quote> out = new ArrayList<>();
        for (Review review : ordered) {
            if (!StringUtils.hasText(review.getContent())) {
                continue;
            }
            out.add(MoodTimeline.Quote.builder()
                    .reviewId(review.getId())
                    .platform(review.getPlatform())
                    .reviewTime(review.getReviewTime() == null ? null : review.getReviewTime().format(CLOCK))
                    .sentiment("neg")
                    .aspectName(aspect)
                    .content(MaskingUtil.maskReview(review.getContent()))
                    .build());
            if (out.size() >= 3) {
                break;
            }
        }
        return out;
    }

    private static AspectNeg topAspect(Map<String, AspectNeg> byAspect) {
        if (byAspect == null || byAspect.isEmpty()) {
            return null;
        }
        return byAspect.values().stream()
                .max(Comparator.comparingLong((AspectNeg row) -> row.count))
                .orElse(null);
    }

    private static YearMonth monthOf(Review review) {
        if (review == null || review.getReviewTime() == null) {
            return null;
        }
        return YearMonth.from(review.getReviewTime());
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

    private static final class MonthBucket {
        private long volume;
        private long neg;
        private long pos;
        private final List<Review> negReviews = new ArrayList<>();
    }

    private static final class AspectNeg {
        private final String aspect;
        private long count;
        private Review quote;

        private AspectNeg(String aspect) {
            this.aspect = aspect;
        }
    }
}
