package com.lumiinsight.modules.review;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lumiinsight.common.util.MaskingUtil;
import com.lumiinsight.modules.evidence.QdrantClient;
import com.lumiinsight.modules.llm.LlmRuntimeService;
import com.lumiinsight.modules.llm.LlmUsageService;
import com.lumiinsight.modules.pipeline.WorkerClient;
import com.lumiinsight.modules.review.dto.AspectAttribution;
import com.lumiinsight.modules.review.entity.Review;
import com.lumiinsight.modules.review.entity.ReviewAspect;
import com.lumiinsight.modules.review.mapper.ReviewAspectMapper;
import com.lumiinsight.modules.review.mapper.ReviewMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
public class AttributionService {

    private static final Logger log = LoggerFactory.getLogger(AttributionService.class);
    private static final int TOP_ASPECTS = 5;
    private static final int MIN_NEG = 2;

    private final ReviewMapper reviewMapper;
    private final ReviewAspectMapper reviewAspectMapper;
    private final QdrantClient qdrantClient;
    private final WorkerClient workerClient;
    private final LlmRuntimeService llmRuntimeService;
    private final LlmUsageService llmUsageService;

    public AttributionService(
            ReviewMapper reviewMapper,
            ReviewAspectMapper reviewAspectMapper,
            QdrantClient qdrantClient,
            WorkerClient workerClient,
            LlmRuntimeService llmRuntimeService,
            LlmUsageService llmUsageService
    ) {
        this.reviewMapper = reviewMapper;
        this.reviewAspectMapper = reviewAspectMapper;
        this.qdrantClient = qdrantClient;
        this.workerClient = workerClient;
        this.llmRuntimeService = llmRuntimeService;
        this.llmUsageService = llmUsageService;
    }

    /**
     * 把各方面差评收成几类。失败返回空列表，不抛错。
     * nameWithLlm=true 时用「差评归并」用途起中文类名；未配或失败时 Worker 会用原评摘录命名。
     */
    public List<AspectAttribution> forProject(Long projectId, boolean nameWithLlm) {
        return forProject(projectId, nameWithLlm, null);
    }

    /**
     * @param period 非空时只归并该月有效评论（月度洞察用）；空则看全部有效评论
     */
    public List<AspectAttribution> forProject(Long projectId, boolean nameWithLlm, YearMonth period) {
        if (projectId == null) {
            return List.of();
        }
        try {
            List<Review> counted = reviewMapper.selectList(
                    new LambdaQueryWrapper<Review>()
                            .eq(Review::getProjectId, projectId)
                            .eq(Review::getCounted, 1)
            );
            Map<Long, Review> byId = new HashMap<>();
            for (Review review : counted) {
                if (review.getId() == null) {
                    continue;
                }
                if (period != null && !period.equals(monthOf(review))) {
                    continue;
                }
                byId.put(review.getId(), review);
            }
            if (byId.isEmpty()) {
                return List.of();
            }
            Map<String, List<Review>> negByAspect = new LinkedHashMap<>();
            List<ReviewAspect> rows = reviewAspectMapper.selectList(
                    new LambdaQueryWrapper<ReviewAspect>().eq(ReviewAspect::getProjectId, projectId)
            );
            for (ReviewAspect row : rows) {
                if (row.getReviewId() == null || !StringUtils.hasText(row.getAspectName())) {
                    continue;
                }
                if (!"neg".equals(row.getSentiment())) {
                    continue;
                }
                Review review = byId.get(row.getReviewId());
                if (review == null || !StringUtils.hasText(review.getContent())) {
                    continue;
                }
                String aspect = row.getAspectName().trim();
                negByAspect.computeIfAbsent(aspect, key -> new ArrayList<>()).add(review);
            }
            List<Map.Entry<String, List<Review>>> ranked = negByAspect.entrySet().stream()
                    .filter(entry -> entry.getValue().size() >= MIN_NEG)
                    .sorted(Comparator.<Map.Entry<String, List<Review>>>comparingInt(entry -> entry.getValue().size()).reversed())
                    .limit(TOP_ASPECTS)
                    .toList();
            if (ranked.isEmpty()) {
                return List.of();
            }
            List<Long> allIds = new ArrayList<>();
            for (Map.Entry<String, List<Review>> entry : ranked) {
                for (Review review : entry.getValue()) {
                    if (!allIds.contains(review.getId())) {
                        allIds.add(review.getId());
                    }
                }
            }
            Map<Long, List<Double>> vectors = qdrantClient.retrieveVectors(allIds);
            if (vectors.isEmpty()) {
                log.info("差评归并跳过 projectId={}：向量库没有可读取量", projectId);
                return List.of();
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (Map.Entry<String, List<Review>> entry : ranked) {
                List<Map<String, Object>> reviews = new ArrayList<>();
                List<List<Double>> itemVectors = new ArrayList<>();
                for (Review review : entry.getValue()) {
                    List<Double> vector = vectors.get(review.getId());
                    if (vector == null || vector.isEmpty()) {
                        continue;
                    }
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", review.getId());
                    row.put("content", MaskingUtil.maskReview(review.getContent()));
                    reviews.add(row);
                    itemVectors.add(vector);
                }
                if (reviews.size() < MIN_NEG) {
                    continue;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("aspect", entry.getKey());
                item.put("reviews", reviews);
                item.put("vectors", itemVectors);
                items.add(item);
            }
            if (items.isEmpty()) {
                return List.of();
            }
            Map<String, Object> spec = nameWithLlm ? llmRuntimeService.workerSpec("attribute") : null;
            Map<String, Object> result = workerClient.attribute(projectId, items, spec);
            boolean ok = result != null && result.get("items") instanceof List<?> list && !list.isEmpty();
            if (spec != null) {
                llmUsageService.record(null, projectId, spec, result, ok, ok ? "ok" : "归并无结果");
            }
            if (!ok) {
                return List.of();
            }
            return parse(result, byId);
        } catch (Exception e) {
            log.info("差评归并失败 projectId={}：{}", projectId, e.getMessage());
            if (nameWithLlm) {
                Map<String, Object> spec = llmRuntimeService.workerSpec("attribute");
                if (spec != null) {
                    llmUsageService.record(null, projectId, spec, null, false, "超时或调用失败");
                }
            }
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static List<AspectAttribution> parse(Map<String, Object> result, Map<Long, Review> byId) {
        Object raw = result.get("items");
        if (!(raw instanceof List<?> rows)) {
            return List.of();
        }
        List<AspectAttribution> out = new ArrayList<>();
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> map)) {
                continue;
            }
            String aspect = String.valueOf(map.get("aspect") == null ? "" : map.get("aspect")).trim();
            if (!StringUtils.hasText(aspect)) {
                continue;
            }
            boolean unavailable = Boolean.TRUE.equals(map.get("unavailable"));
            String reason = map.get("reason") == null ? "" : String.valueOf(map.get("reason"));
            long total = asLong(map.get("total"));
            List<AspectAttribution.Cluster> clusters = new ArrayList<>();
            Object clusterRaw = map.get("clusters");
            if (clusterRaw instanceof List<?> clusterRows) {
                for (Object clusterRow : clusterRows) {
                    if (!(clusterRow instanceof Map<?, ?> clusterMap)) {
                        continue;
                    }
                    List<Long> reviewIds = readIds(clusterMap.get("evidenceIds"));
                    if (reviewIds.isEmpty()) {
                        continue;
                    }
                    String name = text(clusterMap.get("name"));
                    if (!StringUtils.hasText(name)) {
                        continue;
                    }
                    String quote = firstQuote(reviewIds, byId);
                    if (!StringUtils.hasText(quote) && clusterMap.get("samples") instanceof List<?> samples && !samples.isEmpty()) {
                        quote = clip(String.valueOf(samples.get(0)));
                    }
                    clusters.add(AspectAttribution.Cluster.builder()
                            .groupId(text(clusterMap.get("groupId")))
                            .name(name)
                            .summary(text(clusterMap.get("summary")))
                            .count(Math.max(asLong(clusterMap.get("count")), reviewIds.size()))
                            .reviewIds(reviewIds)
                            .quote(quote)
                            .source(text(clusterMap.get("source")))
                            .build());
                }
            }
            clusters.sort(Comparator.comparingLong(AspectAttribution.Cluster::getCount).reversed());
            out.add(AspectAttribution.builder()
                    .aspect(aspect)
                    .unavailable(unavailable)
                    .reason(reason)
                    .total(total)
                    .clusters(clusters)
                    .build());
        }
        return out;
    }

    private static String firstQuote(List<Long> reviewIds, Map<Long, Review> byId) {
        for (Long id : reviewIds) {
            Review review = byId.get(id);
            if (review != null && StringUtils.hasText(review.getContent())) {
                return clip(MaskingUtil.maskReview(review.getContent()));
            }
        }
        return "";
    }

    private static String clip(String raw) {
        String text = raw == null ? "" : raw.replaceAll("\\s+", " ").trim();
        if (text.length() <= 42) {
            return text;
        }
        return text.substring(0, 42) + "…";
    }

    private static String text(Object raw) {
        return raw == null ? "" : String.valueOf(raw).trim();
    }

    private static long asLong(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(raw));
        } catch (Exception e) {
            return 0L;
        }
    }

    private static List<Long> readIds(Object raw) {
        if (!(raw instanceof List<?> rows)) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (Object row : rows) {
            long id = asLong(row);
            if (id > 0 && !ids.contains(id)) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static YearMonth monthOf(Review review) {
        if (review == null || review.getReviewTime() == null) {
            return null;
        }
        return YearMonth.from(review.getReviewTime());
    }
}
