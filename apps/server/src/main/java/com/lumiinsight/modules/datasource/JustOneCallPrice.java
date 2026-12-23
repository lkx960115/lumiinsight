package com.lumiinsight.modules.datasource;

import com.lumiinsight.modules.datasource.entity.DataSourceProvider;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Map;

/**
 * Just One 按接口、成功一次扣一次。这里只写入控制台已经对上的实扣单价；
 * 还没对上的接口继续用服务商上填写的单价。
 */
public final class JustOneCallPrice {

    private static final Map<String, BigDecimal> KNOWN = Map.of(
            "/api/amazon/search-products/v1", yuan("0.10"),
            "/api/amazon/get-product-top-reviews/v1", yuan("0.10"),
            "/api/jd/search-item-list/v1", yuan("0.15"),
            "/api/taobao/search-item-list/v1", yuan("0.20"),
            "/api/douyin-ec/search-item-list/v1", yuan("0.25"),
            "/api/xiaohongshu/get-note-comment/v2", yuan("0.15")
    );

    private JustOneCallPrice() {
    }

    public static boolean isJustOne(DataSourceProvider provider) {
        if (provider == null || !StringUtils.hasText(provider.getBaseUrl())) {
            return false;
        }
        return provider.getBaseUrl().toLowerCase(Locale.ROOT).contains("justoneapi.com");
    }

    public static boolean vendorBilled(Integer code) {
        return code != null && code == 0;
    }

    public static String searchPath(String platform) {
        if (platform == null) {
            return "";
        }
        return switch (platform) {
            case "jd" -> "/api/jd/search-item-list/v1";
            case "taobao" -> "/api/taobao/search-item-list/v1";
            case "douyin" -> "/api/douyin-ec/search-item-list/v1";
            case "xiaohongshu" -> "/api/xiaohongshu/search-note/v6";
            case "amazon" -> "/api/amazon/search-products/v1";
            default -> "";
        };
    }

    public static BigDecimal unitPrice(DataSourceProvider provider, String endpointPath) {
        if (isJustOne(provider)) {
            BigDecimal known = KNOWN.get(normalize(endpointPath));
            if (known != null) {
                return known;
            }
        }
        return fallback(provider);
    }

    public static BigDecimal cost(DataSourceProvider provider, String endpointPath, int billedCalls) {
        if (billedCalls <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return unitPrice(provider, endpointPath)
                .multiply(BigDecimal.valueOf(billedCalls))
                .setScale(2, RoundingMode.HALF_UP);
    }

    static String normalize(String endpointPath) {
        if (!StringUtils.hasText(endpointPath)) {
            return "";
        }
        String path = endpointPath.trim();
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        while (path.endsWith("/") && path.length() > 1) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }

    private static BigDecimal fallback(DataSourceProvider provider) {
        if (provider == null || provider.getPricePerItem() == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return provider.getPricePerItem().setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal yuan(String value) {
        return new BigDecimal(value).setScale(2, RoundingMode.HALF_UP);
    }
}
