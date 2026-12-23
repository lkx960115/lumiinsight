package com.lumiinsight.modules.datasource;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumiinsight.common.exception.BizException;
import com.lumiinsight.common.util.JsonPathLite;
import com.lumiinsight.modules.datasource.dto.ProductHitView;
import com.lumiinsight.modules.datasource.dto.ProductIdParseView;
import com.lumiinsight.modules.datasource.dto.ProductSearchView;
import com.lumiinsight.modules.datasource.entity.DataSourceChannel;
import com.lumiinsight.modules.datasource.entity.DataSourceProvider;
import com.lumiinsight.modules.datasource.entity.DataSourceUsage;
import com.lumiinsight.modules.datasource.entity.ProductSearchCache;
import com.lumiinsight.modules.datasource.mapper.DataSourceChannelMapper;
import com.lumiinsight.modules.datasource.mapper.DataSourceProviderMapper;
import com.lumiinsight.modules.datasource.mapper.DataSourceUsageMapper;
import com.lumiinsight.modules.datasource.mapper.ProductSearchCacheMapper;
import com.lumiinsight.modules.importdata.PlatformNormalizer;
import com.lumiinsight.modules.project.ProjectService;
import com.lumiinsight.modules.project.entity.Project;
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
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ProductIdLookupService {

    private static final Logger log = LoggerFactory.getLogger(ProductIdLookupService.class);
    private static final ZoneId CST = ZoneId.of("Asia/Shanghai");
    private static final int MAX_PAGE = 10;

    private final ProjectService projectService;
    private final DataSourceProviderMapper providerMapper;
    private final DataSourceChannelMapper channelMapper;
    private final DataSourceAdminService adminService;
    private final DataSourceUsageMapper usageMapper;
    private final ProductSearchCacheMapper searchCacheMapper;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public ProductIdLookupService(
            ProjectService projectService,
            DataSourceProviderMapper providerMapper,
            DataSourceChannelMapper channelMapper,
            DataSourceAdminService adminService,
            DataSourceUsageMapper usageMapper,
            ProductSearchCacheMapper searchCacheMapper,
            ObjectMapper objectMapper
    ) {
        this.projectService = projectService;
        this.providerMapper = providerMapper;
        this.channelMapper = channelMapper;
        this.adminService = adminService;
        this.usageMapper = usageMapper;
        this.searchCacheMapper = searchCacheMapper;
        this.objectMapper = objectMapper;
    }

    public ProductSearchView search(Long projectId, String platform, String keyword, Integer page, String searchId) {
        Project project = projectService.requireVisible(projectId);
        String code = requirePlatform(project, platform);
        String word = keyword == null ? "" : keyword.trim();
        if (!StringUtils.hasText(word)) {
            throw BizException.of("VALIDATION_ERROR", "请填写关键词");
        }
        if (word.length() > 80) {
            throw BizException.of("VALIDATION_ERROR", "关键词太长，请缩短后再查");
        }
        if ("shopee".equals(code)) {
            throw BizException.of("VALIDATION_ERROR", "当前先不接 Shopee");
        }
        int pageNo = page == null || page < 1 ? 1 : Math.min(page, MAX_PAGE);
        ProductSearchView cached = readCache(code, word, pageNo);
        if (cached != null) {
            return cached;
        }
        DataSourceProvider provider = requireSearchProvider();
        if (budgetExceeded(provider)) {
            throw BizException.of("DATASOURCE_FETCH_FAILED", "今天额度用完了，已停");
        }
        String token = adminService.decryptToken(provider);
        String url = buildSearchUrl(provider, code, word, pageNo, searchId, token);
        JsonNode root;
        try {
            root = getJson(provider, url, token);
        } catch (BizException e) {
            saveUsage(provider, code, projectId, 0, BigDecimal.ZERO, false, e.getMessage());
            throw e;
        }
        Integer vendorCode = root != null && root.has("code") ? root.path("code").asInt() : null;
        if (vendorCode == null || vendorCode != 0) {
            String message = vendorCode == null ? "返回里没有结果状态" : describeCode(vendorCode);
            saveUsage(provider, code, projectId, 0, BigDecimal.ZERO, false, message);
            throw BizException.of("DATASOURCE_FETCH_FAILED", message);
        }
        ParsedPage parsed = parsePage(code, root, pageNo);
        saveUsage(provider, code, projectId, 1, costOf(provider), true,
                "查找商品ID，看到 " + parsed.items.size() + " 条");
        boolean hasMore = parsed.hasMore && pageNo < MAX_PAGE;
        saveCache(code, word, pageNo, parsed.items, hasMore, parsed.nextSearchId);
        return ProductSearchView.builder()
                .platform(code)
                .page(pageNo)
                .hasMore(hasMore)
                .nextSearchId(parsed.nextSearchId)
                .hint(searchHint(code, false))
                .fromCache(false)
                .items(parsed.items)
                .build();
    }

    public ProductIdParseView parse(Long projectId, String url) {
        projectService.requireVisible(projectId);
        String raw = url == null ? "" : url.trim();
        if (!StringUtils.hasText(raw)) {
            throw BizException.of("VALIDATION_ERROR", "请贴商品详情链接");
        }
        ProductIdParseView hit = parseUrl(raw);
        if (hit == null) {
            throw BizException.of("VALIDATION_ERROR", "这条链接里没有可用的商品ID。请贴详情页地址，不要用优惠站的加密编号。");
        }
        return hit;
    }

    static ProductIdParseView parseUrl(String raw) {
        String text = raw.trim();
        String lower = text.toLowerCase(Locale.ROOT);
        Matcher jd = Pattern.compile("(?:item\\.jd\\.com|item\\.m\\.jd\\.com/product)/(\\d+)").matcher(lower);
        if (jd.find()) {
            return hit("jd", jd.group(1), "已从京东详情链接取出商品ID");
        }
        Matcher jdHtml = Pattern.compile("jd\\.com/(\\d+)\\.html").matcher(lower);
        if (jdHtml.find()) {
            return hit("jd", jdHtml.group(1), "已从京东详情链接取出商品ID");
        }
        if (lower.contains("taobao.com") || lower.contains("tmall.com") || lower.contains("tmall.hk")) {
            Matcher id = Pattern.compile("[?&]id=(\\d+)").matcher(text);
            if (id.find()) {
                return hit("taobao", id.group(1), "已从淘宝详情链接取出商品ID");
            }
        }
        Matcher douyin = Pattern.compile("(?:product_id|productId)=(\\d+)").matcher(text);
        if ((lower.contains("douyin.com") || lower.contains("jinritemai.com")) && douyin.find()) {
            return hit("douyin", douyin.group(1), "已从抖音详情链接取出商品ID");
        }
        Matcher douyinPath = Pattern.compile("/(?:product|goods)/(\\d+)").matcher(lower);
        if ((lower.contains("douyin.com") || lower.contains("jinritemai.com")) && douyinPath.find()) {
            return hit("douyin", douyinPath.group(1), "已从抖音详情链接取出商品ID");
        }
        Matcher note = Pattern.compile("xiaohongshu\\.com/(?:explore|discovery/item)/([0-9a-zA-Z]+)").matcher(text);
        if (note.find()) {
            return hit("xiaohongshu", note.group(1), "已从小红书笔记链接取出笔记号");
        }
        Matcher xhsNote = Pattern.compile("[?&]noteId=([0-9a-zA-Z]+)").matcher(text);
        if (lower.contains("xiaohongshu.com") && xhsNote.find()) {
            return hit("xiaohongshu", xhsNote.group(1), "已从小红书笔记链接取出笔记号");
        }
        Matcher asin = Pattern.compile("/(?:dp|gp/product)/([A-Z0-9]{10})", Pattern.CASE_INSENSITIVE).matcher(text);
        if (lower.contains("amazon.") && asin.find()) {
            return hit("amazon", asin.group(1).toUpperCase(Locale.ROOT), "已从亚马逊详情链接取出商品ID");
        }
        if (lower.contains("shopee.")) {
            throw BizException.of("VALIDATION_ERROR", "当前先不接 Shopee");
        }
        return null;
    }

    private ProductSearchView readCache(String platform, String keyword, int pageNo) {
        ProductSearchCache row = searchCacheMapper.selectOne(new LambdaQueryWrapper<ProductSearchCache>()
                .eq(ProductSearchCache::getPlatform, platform)
                .eq(ProductSearchCache::getKeyword, keyword)
                .eq(ProductSearchCache::getPageNo, pageNo)
                .last("LIMIT 1"));
        if (row == null || !StringUtils.hasText(row.getItemsJson())) {
            return null;
        }
        try {
            List<ProductHitView> items = objectMapper.readValue(row.getItemsJson(), new TypeReference<>() {
            });
            return ProductSearchView.builder()
                    .platform(platform)
                    .page(pageNo)
                    .hasMore(row.getHasMore() != null && row.getHasMore() == 1)
                    .nextSearchId(row.getNextSearchId())
                    .hint(searchHint(platform, true))
                    .fromCache(true)
                    .items(items == null ? List.of() : items)
                    .build();
        } catch (Exception e) {
            log.warn("读取本地商品查找结果失败：{}", e.getMessage());
            return null;
        }
    }

    private void saveCache(
            String platform,
            String keyword,
            int pageNo,
            List<ProductHitView> items,
            boolean hasMore,
            String nextSearchId
    ) {
        try {
            String json = objectMapper.writeValueAsString(items == null ? List.of() : items);
            ProductSearchCache existing = searchCacheMapper.selectOne(new LambdaQueryWrapper<ProductSearchCache>()
                    .eq(ProductSearchCache::getPlatform, platform)
                    .eq(ProductSearchCache::getKeyword, keyword)
                    .eq(ProductSearchCache::getPageNo, pageNo)
                    .last("LIMIT 1"));
            LocalDateTime now = LocalDateTime.now(CST);
            if (existing == null) {
                ProductSearchCache row = new ProductSearchCache();
                row.setPlatform(platform);
                row.setKeyword(keyword);
                row.setPageNo(pageNo);
                row.setItemsJson(json);
                row.setHasMore(hasMore ? 1 : 0);
                row.setNextSearchId(nextSearchId);
                row.setItemCount(items == null ? 0 : items.size());
                row.setCreatedAt(now);
                row.setUpdatedAt(now);
                searchCacheMapper.insert(row);
                return;
            }
            existing.setItemsJson(json);
            existing.setHasMore(hasMore ? 1 : 0);
            existing.setNextSearchId(nextSearchId);
            existing.setItemCount(items == null ? 0 : items.size());
            existing.setUpdatedAt(now);
            searchCacheMapper.updateById(existing);
        } catch (Exception e) {
            log.warn("保存本地商品查找结果失败：{}", e.getMessage());
        }
    }

    private static String searchHint(String platform, boolean fromCache) {
        String base = "xiaohongshu".equals(platform)
                ? "小红书这里是笔记号，用来拉笔记评论。请核对标题后再填入，不要直接用第一条。"
                : "amazon".equals(platform)
                ? "亚马逊按美国站查找。请核对标题后再填入，不要直接用第一条。"
                : "请核对标题和店铺后再填入，不要直接用第一条。客厅单灯和套装不要混用。";
        if (fromCache) {
            return "这次用的是本地已保存的查找结果，没有再调用数据服务。" + base;
        }
        return base;
    }

    private String requirePlatform(Project project, String platform) {
        String code = PlatformNormalizer.normalize(platform);
        if (!StringUtils.hasText(code)) {
            throw BizException.of("VALIDATION_ERROR", "请选择平台");
        }
        return code;
    }

    private DataSourceProvider requireSearchProvider() {
        List<DataSourceProvider> providers = providerMapper.selectList(
                new LambdaQueryWrapper<DataSourceProvider>()
                        .eq(DataSourceProvider::getEnabled, 1)
                        .orderByAsc(DataSourceProvider::getId)
        );
        DataSourceProvider fallback = null;
        for (DataSourceProvider provider : providers) {
            if (!StringUtils.hasText(provider.getApiKeyCipher())) {
                continue;
            }
            String base = provider.getBaseUrl() == null ? "" : provider.getBaseUrl().toLowerCase(Locale.ROOT);
            if (base.contains("justoneapi.com")) {
                return provider;
            }
            if (fallback == null) {
                fallback = provider;
            }
        }
        if (fallback != null) {
            throw BizException.of("VALIDATION_ERROR", "当前数据服务还不能按关键词查找，请使用 Just One");
        }
        throw BizException.of("VALIDATION_ERROR", "请先在系统管理配好数据服务并填入 Token");
    }

    private String buildSearchUrl(
            DataSourceProvider provider,
            String platform,
            String keyword,
            int page,
            String searchId,
            String token
    ) {
        String path;
        String extra;
        switch (platform) {
            case "jd" -> {
                path = "/api/jd/search-item-list/v1";
                extra = "keyword=" + encode(keyword) + "&page=" + page;
            }
            case "taobao" -> {
                path = "/api/taobao/search-item-list/v1";
                extra = "keyword=" + encode(keyword) + "&page=" + page;
            }
            case "douyin" -> {
                path = "/api/douyin-ec/search-item-list/v1";
                extra = "keyword=" + encode(keyword) + "&page=" + page;
                if (page > 1 && StringUtils.hasText(searchId)) {
                    extra += "&searchId=" + encode(searchId.trim());
                }
            }
            case "xiaohongshu" -> {
                path = "/api/xiaohongshu/search-note/v6";
                extra = "keyword=" + encode(keyword) + "&page=" + page;
            }
            case "amazon" -> {
                path = "/api/amazon/search-products/v1";
                extra = "keyword=" + encode(keyword) + "&country=US&page=" + page;
            }
            default -> throw BizException.of("VALIDATION_ERROR", "这个平台暂不支持按关键词查找");
        }
        String base = provider.getBaseUrl();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + path + "?" + extra + "&token=" + encode(token);
    }

    private JsonNode getJson(DataSourceProvider provider, String url, String token) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(provider.getTimeoutMs() == null ? 120000 : provider.getTimeoutMs()))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw BizException.of("DATASOURCE_FETCH_FAILED", "数据服务返回 " + response.statusCode());
            }
            try {
                return objectMapper.readTree(response.body());
            } catch (Exception e) {
                throw BizException.of("DATASOURCE_FETCH_FAILED", "返回的不是 JSON");
            }
        } catch (BizException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw BizException.of("DATASOURCE_FETCH_FAILED", "接口地址不合法");
        } catch (Exception e) {
            log.warn("查找商品ID请求失败：{}", mask(e.getMessage(), token));
            throw BizException.of("DATASOURCE_FETCH_FAILED", "请求没发出去");
        }
    }

    private ParsedPage parsePage(String platform, JsonNode root, int page) {
        return switch (platform) {
            case "jd" -> parseJd(root, page);
            case "taobao" -> parseTaobao(root, page);
            case "douyin" -> parseDouyin(root);
            case "xiaohongshu" -> parseXiaohongshu(root);
            case "amazon" -> parseAmazon(root);
            default -> new ParsedPage(List.of(), false, null);
        };
    }

    private ParsedPage parseJd(JsonNode root, int page) {
        List<ProductHitView> items = new ArrayList<>();
        JsonNode products = JsonPathLite.read(root, "$.data.products");
        if (products != null && products.isArray()) {
            for (JsonNode item : products) {
                addHit(items, text(item, "id"), firstText(item, "title", "shortTitle"),
                        text(item, "shopName"), text(item, "price"), text(item, "landUrl"));
            }
        }
        int totalPages = intOf(JsonPathLite.read(root, "$.data.totalPages"));
        boolean hasMore = totalPages > page || (totalPages <= 0 && !items.isEmpty());
        return new ParsedPage(items, hasMore, null);
    }

    private ParsedPage parseTaobao(JsonNode root, int page) {
        JsonNode v1Items = JsonPathLite.read(root, "$.data.model.itemList");
        if (v1Items != null && v1Items.isArray()) {
            List<ProductHitView> items = new ArrayList<>();
            for (JsonNode item : v1Items) {
                String id = firstText(item, "itemId", "item_id");
                String title = firstText(item, "itemName", "title");
                String shop = firstText(item, "shopName");
                if (!StringUtils.hasText(shop)) {
                    shop = JsonPathLite.text(item, "$.shopInfo.title");
                }
                String price = firstText(item, "priceZKYuanDouble", "discntPriceYuan", "priceYuanDouble", "price");
                String landUrl = text(item, "auctionURL");
                if (!StringUtils.hasText(landUrl) && StringUtils.hasText(id)) {
                    landUrl = "https://item.taobao.com/item.htm?id=" + id.trim();
                }
                addHit(items, id, title, shop, price, landUrl);
            }
            int totalPages = intOf(JsonPathLite.read(root, "$.data.model.page.totalPages"));
            boolean hasMore = totalPages > page || (totalPages <= 0 && !items.isEmpty());
            return new ParsedPage(items, hasMore, null);
        }
        List<ProductHitView> items = new ArrayList<>();
        JsonNode cards = JsonPathLite.read(root, "$.data.itemsArray");
        if (cards != null && cards.isArray()) {
            for (JsonNode item : cards) {
                String id = firstText(item, "item_id", "itemId");
                String shop = JsonPathLite.text(item, "$.shopInfo.title");
                if (!StringUtils.hasText(shop)) {
                    shop = text(item, "nick");
                }
                String price = JsonPathLite.text(item, "$.priceShow.price");
                if (!StringUtils.hasText(price)) {
                    price = text(item, "price");
                }
                addHit(items, id, text(item, "title"), shop, price, text(item, "auctionURL"));
            }
        }
        int totalPages = intOf(JsonPathLite.read(root, "$.data.mainInfo.totalPage"));
        boolean hasMore = totalPages > page || (totalPages <= 0 && !items.isEmpty());
        return new ParsedPage(items, hasMore, null);
    }

    private ParsedPage parseDouyin(JsonNode root) {
        List<ProductHitView> items = new ArrayList<>();
        JsonNode promotions = JsonPathLite.read(root, "$.data.summary_promotions");
        if (promotions == null || !promotions.isArray() || promotions.isEmpty()) {
            promotions = JsonPathLite.read(root, "$.data.promotions");
        }
        if (promotions != null && promotions.isArray()) {
            for (JsonNode item : promotions) {
                String title = JsonPathLite.text(item, "$.base_model.product_info.name");
                String shop = JsonPathLite.text(item, "$.base_model.shop_info.shop_name");
                String price = JsonPathLite.text(item, "$.base_model.marketing_info.price_desc.price_text");
                if (!StringUtils.hasText(price)) {
                    String integer = JsonPathLite.text(item, "$.base_model.marketing_info.price_desc.price.integer");
                    String decimal = JsonPathLite.text(item, "$.base_model.marketing_info.price_desc.price.decimal");
                    if (StringUtils.hasText(integer)) {
                        price = StringUtils.hasText(decimal) ? integer + "." + decimal : integer;
                    }
                }
                addHit(items, text(item, "product_id"), title, shop, price, null);
            }
        }
        boolean hasMore = boolOf(JsonPathLite.read(root, "$.data.has_more"));
        String next = JsonPathLite.text(root, "$.data.extra.search_id");
        return new ParsedPage(items, hasMore, next);
    }

    private ParsedPage parseXiaohongshu(JsonNode root) {
        List<ProductHitView> items = new ArrayList<>();
        JsonNode rows = JsonPathLite.read(root, "$.data.items");
        if (rows != null && rows.isArray()) {
            for (JsonNode row : rows) {
                JsonNode note = row.get("note");
                if (note == null || note.isNull()) {
                    note = JsonPathLite.read(row, "$.ads.note");
                }
                if (note == null || note.isNull()) {
                    continue;
                }
                String title = firstText(note, "title", "desc");
                String author = JsonPathLite.text(note, "$.user.nickname");
                addHit(items, text(note, "id"), title, author, null, null);
            }
        }
        return new ParsedPage(items, !items.isEmpty(), null);
    }

    private ParsedPage parseAmazon(JsonNode root) {
        List<ProductHitView> items = new ArrayList<>();
        JsonNode products = JsonPathLite.read(root, "$.data.products");
        if (products != null && products.isArray()) {
            for (JsonNode item : products) {
                String price = firstText(item, "product_price", "product_minimum_offer_price");
                addHit(items, text(item, "asin"), text(item, "product_title"),
                        text(item, "product_byline"), price, text(item, "product_url"));
            }
        }
        return new ParsedPage(items, !items.isEmpty(), null);
    }

    private void addHit(
            List<ProductHitView> items,
            String productId,
            String title,
            String shopName,
            String price,
            String landUrl
    ) {
        if (!StringUtils.hasText(productId)) {
            return;
        }
        String id = productId.trim();
        for (ProductHitView existing : items) {
            if (id.equals(existing.getProductId())) {
                return;
            }
        }
        items.add(ProductHitView.builder()
                .productId(id)
                .title(StringUtils.hasText(title) ? title.trim() : "未命名商品")
                .shopName(StringUtils.hasText(shopName) ? shopName.trim() : "—")
                .price(StringUtils.hasText(price) ? price.trim() : "—")
                .landUrl(landUrl)
                .build());
    }

    private boolean budgetExceeded(DataSourceProvider provider) {
        DataSourceAdminService.UsageSnapshot used = adminService.todayUsage(provider.getId());
        if (provider.getDailyBudgetYuan() != null && provider.getDailyBudgetYuan().compareTo(BigDecimal.ZERO) > 0
                && used.costYuan().compareTo(provider.getDailyBudgetYuan()) >= 0) {
            return true;
        }
        return provider.getDailyItemLimit() != null && provider.getDailyItemLimit() > 0
                && used.itemCount() >= provider.getDailyItemLimit();
    }

    private void saveUsage(
            DataSourceProvider provider,
            String platform,
            Long projectId,
            int itemCount,
            BigDecimal cost,
            boolean ok,
            String detail
    ) {
        DataSourceChannel channel = channelMapper.selectOne(new LambdaQueryWrapper<DataSourceChannel>()
                .eq(DataSourceChannel::getProviderId, provider.getId())
                .eq(DataSourceChannel::getPlatform, platform)
                .last("LIMIT 1"));
        DataSourceUsage usage = new DataSourceUsage();
        usage.setProviderId(provider.getId());
        usage.setChannelId(channel == null ? null : channel.getId());
        usage.setProjectId(projectId);
        usage.setPlatform(platform);
        usage.setRequestCount(1);
        usage.setItemCount(ok ? itemCount : 0);
        usage.setCostYuan(ok ? cost : BigDecimal.ZERO);
        usage.setSuccess(ok ? 1 : 0);
        usage.setDetail(truncate(detail, 255));
        usage.setCreatedAt(LocalDateTime.now(CST));
        usageMapper.insert(usage);
    }

    private static BigDecimal costOf(DataSourceProvider provider) {
        if (provider.getPricePerItem() == null) {
            return BigDecimal.ZERO;
        }
        return provider.getPricePerItem().setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private static String describeCode(int code) {
        return switch (code) {
            case 100 -> "Token 无效或已失效";
            case 300 -> "这个接口当前不可用";
            case 301 -> "供应商没采到，稍后重试";
            case 302 -> "供应商限流了，稍后再试";
            case 303 -> "超出每日配额";
            case 400 -> "参数不对，检查关键词";
            case 600 -> "该接口没有权限";
            case 601 -> "供应商账户余额不足";
            case 602 -> "该 Token 已达消费上限";
            default -> "供应商返回 code=" + code;
        };
    }

    private static ProductIdParseView hit(String platform, String productId, String note) {
        return ProductIdParseView.builder().platform(platform).productId(productId).note(note).build();
    }

    private static String firstGroup(Matcher matcher) {
        for (int i = 1; i <= matcher.groupCount(); i++) {
            if (StringUtils.hasText(matcher.group(i))) {
                return matcher.group(i);
            }
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        String value = node.get(field).asText();
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = text(node, field);
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return null;
    }

    private static int intOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return 0;
        }
        if (node.isNumber()) {
            return node.asInt();
        }
        try {
            return Integer.parseInt(node.asText().trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static boolean boolOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return false;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        String raw = node.asText("").trim().toLowerCase(Locale.ROOT);
        return "true".equals(raw) || "1".equals(raw) || "yes".equals(raw);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String mask(String text, String token) {
        if (text == null) {
            return null;
        }
        if (StringUtils.hasText(token)) {
            return text.replace(token, "****");
        }
        return text;
    }

    private static String truncate(String text, int limit) {
        if (text == null) {
            return null;
        }
        return text.length() <= limit ? text : text.substring(0, limit) + "…";
    }

    private record ParsedPage(List<ProductHitView> items, boolean hasMore, String nextSearchId) {
    }
}
