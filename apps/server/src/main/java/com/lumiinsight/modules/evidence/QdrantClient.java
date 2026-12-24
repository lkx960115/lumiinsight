package com.lumiinsight.modules.evidence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class QdrantClient {

    private static final Logger log = LoggerFactory.getLogger(QdrantClient.class);
    private static final String COLLECTION = "lumi_reviews";

    private final RestClient restClient;

    public QdrantClient(
            @Value("${lumiinsight.qdrant.host:127.0.0.1}") String host,
            @Value("${lumiinsight.qdrant.port:6333}") int port
    ) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(1));
        factory.setReadTimeout(Duration.ofSeconds(8));
        this.restClient = RestClient.builder()
                .baseUrl("http://" + host + ":" + port)
                .requestFactory(factory)
                .build();
    }

    @SuppressWarnings("unchecked")
    public List<Long> search(List<Double> vector, Long projectId, int limit) {
        if (vector == null || vector.isEmpty() || projectId == null || limit <= 0) {
            return List.of();
        }
        List<Long> filtered = parseHits(postSearch(vector, limit, projectId), projectId);
        if (!filtered.isEmpty()) {
            return filtered;
        }
        return parseHits(postSearch(vector, Math.max(limit * 4, 40), null), projectId).stream().limit(limit).toList();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> postSearch(List<Double> vector, int limit, Long projectId) {
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("vector", vector);
            body.put("limit", limit);
            body.put("with_payload", true);
            if (projectId != null) {
                body.put("filter", Map.of(
                        "must", List.of(Map.of("key", "projectId", "match", Map.of("value", projectId)))
                ));
            }
            Map<String, Object> resp = restClient.post()
                    .uri("/collections/{name}/points/search", COLLECTION)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(Map.class);
            return resp == null ? Map.of() : resp;
        } catch (Exception e) {
            log.warn("检索向量库失败：{}", e.getMessage());
            return Map.of();
        }
    }

    private static List<Long> parseHits(Map<String, Object> resp, Long projectId) {
        Object raw = resp.get("result");
        if (!(raw instanceof List<?> rows)) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> hit)) {
                continue;
            }
            if (projectId != null && !sameProject(hit.get("payload"), projectId)) {
                continue;
            }
            Long id = asLong(hit.get("id"));
            if (id != null && !ids.contains(id)) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static boolean sameProject(Object payload, Long projectId) {
        if (!(payload instanceof Map<?, ?> map)) {
            return false;
        }
        Long found = asLong(map.get("projectId"));
        return projectId.equals(found);
    }

    private static Long asLong(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(raw));
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public Map<Long, List<Double>> retrieveVectors(List<Long> ids) {
        Map<Long, List<Double>> out = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        List<Long> unique = new ArrayList<>();
        for (Long id : ids) {
            if (id != null && !unique.contains(id)) {
                unique.add(id);
            }
        }
        for (int from = 0; from < unique.size(); from += 64) {
            List<Long> chunk = unique.subList(from, Math.min(from + 64, unique.size()));
            try {
                Map<String, Object> resp = restClient.post()
                        .uri("/collections/{name}/points", COLLECTION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of(
                                "ids", chunk,
                                "with_vector", true,
                                "with_payload", false
                        ))
                        .retrieve()
                        .body(Map.class);
                Object raw = resp == null ? null : resp.get("result");
                if (!(raw instanceof List<?> rows)) {
                    continue;
                }
                for (Object row : rows) {
                    if (!(row instanceof Map<?, ?> point)) {
                        continue;
                    }
                    Long id = asLong(point.get("id"));
                    List<Double> vector = asVector(point.get("vector"));
                    if (id != null && vector != null && !vector.isEmpty()) {
                        out.put(id, vector);
                    }
                }
            } catch (Exception e) {
                log.warn("读取向量失败：{}", e.getMessage());
            }
        }
        return out;
    }

    private static List<Double> asVector(Object raw) {
        if (!(raw instanceof List<?> values) || values.isEmpty()) {
            return null;
        }
        List<Double> vector = new ArrayList<>(values.size());
        for (Object value : values) {
            if (!(value instanceof Number number)) {
                return null;
            }
            vector.add(number.doubleValue());
        }
        return vector;
    }

    public void deleteByProject(Long projectId) {
        if (projectId == null) {
            return;
        }
        try {
            restClient.post()
                    .uri("/collections/{name}/points/delete?wait=true", COLLECTION)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "filter", Map.of(
                                    "must", List.of(Map.of("key", "projectId", "match", Map.of("value", projectId)))
                            )
                    ))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            log.warn("删除项目向量失败 projectId={}：{}", projectId, e.getMessage());
        }
    }

    public boolean upsert(int dim, List<Map<String, Object>> points) {
        if (points == null || points.isEmpty()) {
            return true;
        }
        try {
            if (!ensureCollection(dim)) {
                return false;
            }
            restClient.put()
                    .uri("/collections/{name}/points?wait=true", COLLECTION)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("points", points))
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception e) {
            log.warn("写入向量库失败：{}", e.getMessage());
            return false;
        }
    }

    private boolean ensureCollection(int dim) {
        try {
            Map<?, ?> existing = restClient.get()
                    .uri("/collections/{name}", COLLECTION)
                    .retrieve()
                    .body(Map.class);
            if (existing != null) {
                return true;
            }
        } catch (Exception ignored) {
            // 集合不存在时创建
        }
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("vectors", Map.of("size", dim, "distance", "Cosine"));
            restClient.put()
                    .uri("/collections/{name}", COLLECTION)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception e) {
            log.warn("创建向量集合失败：{}", e.getMessage());
            return false;
        }
    }

    public static Map<String, Object> point(long reviewId, List<Double> vector, Long projectId, List<String> aspects) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("projectId", projectId);
        payload.put("aspects", aspects == null ? List.of() : new ArrayList<>(aspects));
        Map<String, Object> point = new HashMap<>();
        point.put("id", reviewId);
        point.put("vector", vector);
        point.put("payload", payload);
        return point;
    }
}
