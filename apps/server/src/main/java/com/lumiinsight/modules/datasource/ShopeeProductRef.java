package com.lumiinsight.modules.datasource;

import org.springframework.util.StringUtils;

/** Shopee 拉评论需要站点、店铺号和商品号。详情链接取出后存成 TW:店铺号:商品号。 */
public final class ShopeeProductRef {

    private final String site;
    private final String shopId;
    private final String itemId;

    private ShopeeProductRef(String site, String shopId, String itemId) {
        this.site = site;
        this.shopId = shopId;
        this.itemId = itemId;
    }

    public static ShopeeProductRef parse(String raw) {
        if (!StringUtils.hasText(raw)) {
            return new ShopeeProductRef("TW", "", "");
        }
        String text = raw.trim();
        String[] parts = text.split(":");
        if (parts.length >= 3 && parts[0].length() <= 3) {
            return new ShopeeProductRef(normalizeSite(parts[0]), parts[1].trim(), parts[2].trim());
        }
        if (parts.length == 2) {
            return new ShopeeProductRef("TW", parts[0].trim(), parts[1].trim());
        }
        return new ShopeeProductRef("TW", "", text);
    }

    public static String store(String site, String shopId, String itemId) {
        if (!StringUtils.hasText(itemId)) {
            return "";
        }
        if (!StringUtils.hasText(shopId)) {
            return itemId.trim();
        }
        return normalizeSite(site) + ":" + shopId.trim() + ":" + itemId.trim();
    }

    public static String siteOfHost(String lowerUrl) {
        if (lowerUrl == null) {
            return "TW";
        }
        if (lowerUrl.contains("shopee.co.id") || lowerUrl.contains("shopee.id")) {
            return "ID";
        }
        if (lowerUrl.contains("shopee.co.th") || lowerUrl.contains("shopee.th")) {
            return "TH";
        }
        return "TW";
    }

    public String site() {
        return site;
    }

    public String shopId() {
        return shopId;
    }

    public String itemId() {
        return itemId;
    }

    public boolean ready() {
        return StringUtils.hasText(site) && StringUtils.hasText(shopId) && StringUtils.hasText(itemId);
    }

    private static String normalizeSite(String site) {
        if (!StringUtils.hasText(site)) {
            return "TW";
        }
        String code = site.trim().toUpperCase();
        if ("ID".equals(code) || "TH".equals(code) || "TW".equals(code)) {
            return code;
        }
        return "TW";
    }
}
