package com.lumiinsight.modules.datasource;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumiinsight.common.exception.BizException;
import com.lumiinsight.common.util.JsonPathLite;
import com.lumiinsight.modules.datasource.entity.DataSourceChannel;
import com.lumiinsight.modules.datasource.entity.DataSourceProvider;
import com.lumiinsight.modules.datasource.entity.DataSourceUsage;
import com.lumiinsight.modules.datasource.mapper.DataSourceChannelMapper;
import com.lumiinsight.modules.datasource.mapper.DataSourceProviderMapper;
import com.lumiinsight.modules.datasource.mapper.DataSourceUsageMapper;
import com.lumiinsight.modules.importdata.PlatformNormalizer;
import com.lumiinsight.modules.importdata.ReviewImportRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class DataSourceFetchService {

    private static final Logger log = LoggerFactory.getLogger(DataSourceFetchService.class);
    private static final ZoneId CST = ZoneId.of("Asia/Shanghai");

    private final DataSourceProviderMapper providerMapper;
    private final DataSourceChannelMapper channelMapper;
    private final DataSourceAdminService adminService;
    private final DataSourceUsageMapper usageMapper;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public DataSourceFetchService(
            DataSourceProviderMapper providerMapper,
            DataSourceChannelMapper channelMapper,
            DataSourceAdminService adminService,
            DataSourceUsageMapper usageMapper,
            ObjectMapper objectMapper
    ) {
        this.providerMapper = providerMapper;
        this.channelMapper = channelMapper;
        this.adminService = adminService;
        this.usageMapper = usageMapper;
        this.objectMapper = objectMapper;
    }

    public Optional<Route> liveRoute(String platform) {
        String code = PlatformNormalizer.normalize(platform);
        if (!StringUtils.hasText(code)) {
            return Optional.empty();
        }
        List<DataSourceProvider> providers = providerMapper.selectList(
                new LambdaQueryWrapper<DataSourceProvider>()
                        .eq(DataSourceProvider::getEnabled, 1)
                        .orderByAsc(DataSourceProvider::getId)
        );
        for (DataSourceProvider provider : providers) {
            if (!StringUtils.hasText(provider.getApiKeyCipher())) {
                continue;
            }
            DataSourceChannel channel = channelMapper.selectOne(new LambdaQueryWrapper<DataSourceChannel>()
                    .eq(DataSourceChannel::getProviderId, provider.getId())
                    .eq(DataSourceChannel::getPlatform, code)
                    .eq(DataSourceChannel::getEnabled, 1)
                    .last("LIMIT 1"));
            if (channel == null || !"GET".equalsIgnoreCase(channel.getHttpMethod())) {
                continue;
            }
            return Optional.of(new Route(provider, channel));
        }
        return Optional.empty();
    }

    public boolean anyLiveRoute() {
        for (String platform : PlatformNormalizer.ALL_CODES) {
            if (liveRoute(platform).isPresent()) {
                return true;
            }
        }
        return false;
    }

    public List<ReviewImportRow> pull(
            Route route,
            String productId,
            String productName,
            Long projectId,
            Long runId
    ) {
        if (route == null || !StringUtils.hasText(productId)) {
            return List.of();
        }
        DataSourceProvider provider = route.provider();
        DataSourceChannel channel = route.channel();
        String token = adminService.decryptToken(provider);
        Map<String, String> mapping = readMapping(channel.getReviewMapping());
        int maxPages = provider.getMaxPagesPerRun() == null || provider.getMaxPagesPerRun() <= 0
                ? 20
                : provider.getMaxPagesPerRun();
        List<ReviewImportRow> out = new ArrayList<>();
        int pages = 0;
        int requests = 0;
        int billedItems = 0;
        String stopReason = null;
        boolean cursorMode = usesCursor(channel);
        String cursor = "";
        try {
            for (int page = 1; page <= maxPages; page++) {
                if (budgetExceeded(provider)) {
                    stopReason = "今天额度用完了，已停";
                    break;
                }
                PageResult pageResult = fetchPage(provider, channel, token, productId.trim(), page, cursor, mapping);
                requests++;
                if (!pageResult.ok()) {
                    stopReason = pageResult.message();
                    if (page == 1) {
                        saveUsage(provider, channel, projectId, runId, requests, 0, BigDecimal.ZERO, false, stopReason);
                        throw BizException.of("DATASOURCE_FETCH_FAILED", stopReason);
                    }
                    break;
                }
                billedItems += pageResult.items().size();
                for (ReviewImportRow row : pageResult.items()) {
                    row.setPlatform(channel.getPlatform());
                    if (!StringUtils.hasText(row.getProductId())) {
                        row.setProductId(productId.trim());
                    }
                    if (!StringUtils.hasText(row.getProductName()) && StringUtils.hasText(productName)) {
                        row.setProductName(productName);
                    }
                    out.add(row);
                }
                pages++;
                if (pageResult.items().isEmpty()) {
                    break;
                }
                if (cursorMode) {
                    if (!pageResult.hasMore()) {
                        break;
                    }
                    String next = pageResult.nextCursor();
                    if (!StringUtils.hasText(next) || next.equals(cursor)) {
                        break;
                    }
                    cursor = next;
                    continue;
                }
                if (StringUtils.hasText(channel.getHasMorePath()) && !pageResult.hasMore()) {
                    break;
                }
                if (pageResult.items().size() < Math.max(1, channel.getPageSize() == null ? 1 : channel.getPageSize())) {
                    break;
                }
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("数据服务拉取失败 platform={}：{}", channel.getPlatform(), e.getMessage());
            saveUsage(provider, channel, projectId, runId, Math.max(requests, 1), 0, BigDecimal.ZERO, false, "拉取失败");
            throw BizException.of("DATASOURCE_FETCH_FAILED", "数据服务拉取失败，请稍后重试");
        }
        BigDecimal cost = costOf(provider, billedItems);
        String detail = stopReason != null
                ? ("拉取 " + pages + " 页，" + billedItems + " 条。" + stopReason)
                : ("拉取 " + pages + " 页，" + billedItems + " 条");
        saveUsage(provider, channel, projectId, runId, requests, billedItems, cost, true, detail);
        return out;
    }

    private PageResult fetchPage(
            DataSourceProvider provider,
            DataSourceChannel channel,
            String token,
            String productId,
            int page,
            String cursor,
            Map<String, String> mapping
    ) {
        String url = buildUrl(provider, channel, token, productId, page, cursor);
        String body;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(provider.getTimeoutMs() == null ? 120000 : provider.getTimeoutMs()))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            body = response.body();
            if (response.statusCode() >= 400) {
                return PageResult.fail("数据服务返回 " + response.statusCode());
            }
        } catch (IllegalArgumentException e) {
            return PageResult.fail("接口地址不合法");
        } catch (Exception e) {
            return PageResult.fail("请求没发出去");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception e) {
            return PageResult.fail("返回的不是 JSON");
        }
        Integer code = root != null && root.has("code") ? root.path("code").asInt() : null;
        if (code != null && code != 0) {
            return PageResult.fail(describeCode(code));
        }
        JsonNode items = JsonPathLite.read(root, channel.getItemsPath());
        if (items == null || !items.isArray()) {
            return PageResult.fail("返回里没找到列表，检查列表路径");
        }
        List<ReviewImportRow> rows = new ArrayList<>();
        for (JsonNode item : items) {
            ReviewImportRow row = mapRow(item, mapping);
            if (row == null) {
                continue;
            }
            rows.add(row);
        }
        String nextCursor = StringUtils.hasText(channel.getNextCursorPath())
                ? JsonPathLite.text(root, channel.getNextCursorPath())
                : null;
        boolean hasMore = resolveHasMore(root, channel, rows.size(), nextCursor);
        return PageResult.ok(rows, nextCursor, hasMore);
    }

    private static boolean usesCursor(DataSourceChannel channel) {
        if (channel == null) {
            return false;
        }
        if (StringUtils.hasText(channel.getNextCursorPath())) {
            return true;
        }
        String template = channel.getRequestTemplate();
        return StringUtils.hasText(template) && template.contains("${cursor}");
    }

    private static boolean resolveHasMore(
            JsonNode root,
            DataSourceChannel channel,
            int itemCount,
            String nextCursor
    ) {
        if (StringUtils.hasText(channel.getHasMorePath())) {
            String raw = JsonPathLite.text(root, channel.getHasMorePath());
            if (StringUtils.hasText(raw)) {
                String normalized = raw.trim().toLowerCase();
                if ("false".equals(normalized) || "0".equals(normalized) || "no".equals(normalized)) {
                    return false;
                }
                if ("true".equals(normalized) || "1".equals(normalized) || "yes".equals(normalized)) {
                    return true;
                }
            }
            JsonNode node = JsonPathLite.read(root, channel.getHasMorePath());
            if (node != null && node.isBoolean()) {
                return node.asBoolean();
            }
            if (node != null && node.isNumber()) {
                return node.asInt() != 0;
            }
        }
        if (usesCursor(channel)) {
            return StringUtils.hasText(nextCursor);
        }
        int pageSize = channel.getPageSize() == null ? 0 : channel.getPageSize();
        return pageSize <= 0 || itemCount >= pageSize;
    }

    private ReviewImportRow mapRow(JsonNode item, Map<String, String> mapping) {
        String reviewId = text(item, mapping.get("reviewId"));
        String content = text(item, mapping.get("content"));
        if (!StringUtils.hasText(reviewId) || !StringUtils.hasText(content)) {
            return null;
        }
        ReviewImportRow row = new ReviewImportRow();
        row.setReviewId(reviewId.trim());
        row.setContent(content.trim());
        row.setReviewTime(text(item, mapping.get("reviewTime")));
        row.setProductId(text(item, mapping.get("productId")));
        row.setProductName(text(item, mapping.get("productName")));
        row.setLikeCount(text(item, mapping.get("likeCount")));
        row.setAuthorHash(text(item, mapping.get("authorHash")));
        row.setSourceUrl(text(item, mapping.get("sourceUrl")));
        return row;
    }

    private boolean budgetExceeded(DataSourceProvider provider) {
        DataSourceAdminService.UsageSnapshot used = adminService.todayUsage(provider.getId());
        if (provider.getDailyBudgetYuan() != null && provider.getDailyBudgetYuan().compareTo(BigDecimal.ZERO) > 0
                && used.costYuan().compareTo(provider.getDailyBudgetYuan()) >= 0) {
            return true;
        }
        if (provider.getDailyItemLimit() != null && provider.getDailyItemLimit() > 0
                && used.itemCount() >= provider.getDailyItemLimit()) {
            return true;
        }
        return false;
    }

    private void saveUsage(
            DataSourceProvider provider,
            DataSourceChannel channel,
            Long projectId,
            Long runId,
            int requestCount,
            int itemCount,
            BigDecimal cost,
            boolean ok,
            String detail
    ) {
        DataSourceUsage usage = new DataSourceUsage();
        usage.setProviderId(provider.getId());
        usage.setChannelId(channel.getId());
        usage.setProjectId(projectId);
        usage.setPlatform(channel.getPlatform());
        usage.setRunId(runId);
        usage.setRequestCount(Math.max(requestCount, 0));
        usage.setItemCount(ok ? itemCount : 0);
        usage.setCostYuan(ok ? cost : BigDecimal.ZERO);
        usage.setSuccess(ok ? 1 : 0);
        usage.setDetail(truncate(detail, 255));
        usage.setCreatedAt(LocalDateTime.now(CST));
        usageMapper.insert(usage);
    }

    private Map<String, String> readMapping(String json) {
        if (!StringUtils.hasText(json)) {
            throw BizException.of("VALIDATION_ERROR", "字段映射不能为空");
        }
        try {
            Map<String, String> raw = objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {
            });
            return raw == null ? Map.of() : raw;
        } catch (Exception e) {
            throw BizException.of("VALIDATION_ERROR", "字段映射不是合法 JSON");
        }
    }

    static String buildUrl(DataSourceProvider provider, DataSourceChannel channel, String token, String productId, int page) {
        return buildUrl(provider, channel, token, productId, page, "");
    }

    static String buildUrl(
            DataSourceProvider provider,
            DataSourceChannel channel,
            String token,
            String productId,
            int page,
            String cursor
    ) {
        StringBuilder sb = new StringBuilder(provider.getBaseUrl()).append(channel.getEndpointPath());
        String template = channel.getRequestTemplate();
        String extra = "";
        if (StringUtils.hasText(template)) {
            extra = template
                    .replace("${productId}", encode(productId))
                    .replace("${page}", String.valueOf(page))
                    .replace("${pageSize}", String.valueOf(channel.getPageSize() == null ? 0 : channel.getPageSize()))
                    .replace("${cursor}", encode(cursor == null ? "" : cursor))
                    .trim();
            while (extra.startsWith("?") || extra.startsWith("&")) {
                extra = extra.substring(1);
            }
        }
        boolean hasQuery = sb.indexOf("?") >= 0;
        if (!extra.isEmpty()) {
            sb.append(hasQuery ? '&' : '?').append(extra);
            hasQuery = true;
        }
        sb.append(hasQuery ? '&' : '?').append("token=").append(encode(token));
        return sb.toString();
    }

    private static BigDecimal costOf(DataSourceProvider provider, int itemCount) {
        if (provider.getPricePerItem() == null || itemCount <= 0) {
            return BigDecimal.ZERO;
        }
        return provider.getPricePerItem().multiply(BigDecimal.valueOf(itemCount))
                .setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private static String describeCode(int code) {
        return switch (code) {
            case 100 -> "Token 无效或已失效";
            case 301 -> "供应商没采到，稍后重试";
            case 302 -> "供应商限流了，稍后再试";
            case 303 -> "超出每日配额";
            case 400 -> "参数不对，检查商品ID和模板";
            case 600 -> "该接口没有权限";
            case 601 -> "供应商账户余额不足";
            case 602 -> "该 Token 已达消费上限";
            default -> "供应商返回 code=" + code;
        };
    }

    private static String text(JsonNode item, String path) {
        if (!StringUtils.hasText(path)) {
            return null;
        }
        return JsonPathLite.text(item, path);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String truncate(String text, int limit) {
        if (text == null) {
            return null;
        }
        return text.length() <= limit ? text : text.substring(0, limit) + "…";
    }

    public record Route(DataSourceProvider provider, DataSourceChannel channel) {
    }

    private record PageResult(
            boolean ok,
            String message,
            List<ReviewImportRow> items,
            String nextCursor,
            boolean hasMore
    ) {
        static PageResult ok(List<ReviewImportRow> items, String nextCursor, boolean hasMore) {
            return new PageResult(true, "", items, nextCursor, hasMore);
        }

        static PageResult fail(String message) {
            return new PageResult(false, message, List.of(), null, false);
        }
    }
}
