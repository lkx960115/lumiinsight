package com.lumiinsight.modules.importdata;

import com.lumiinsight.common.exception.BizException;

import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class PlatformNormalizer {

    public static final List<String> ALL_CODES = List.of(
            "jd", "taobao", "douyin", "xiaohongshu", "amazon", "shopee"
    );

    private static final Map<String, String> ALIAS = Map.ofEntries(
            Map.entry("xiaohongshu", "xiaohongshu"),
            Map.entry("xhs", "xiaohongshu"),
            Map.entry("小红书", "xiaohongshu"),
            Map.entry("小紅書", "xiaohongshu"),
            Map.entry("jd", "jd"),
            Map.entry("京东", "jd"),
            Map.entry("京東", "jd"),
            Map.entry("京东商城", "jd"),
            Map.entry("taobao", "taobao"),
            Map.entry("淘宝", "taobao"),
            Map.entry("淘寶", "taobao"),
            Map.entry("天猫", "taobao"),
            Map.entry("天貓", "taobao"),
            Map.entry("tmall", "taobao"),
            Map.entry("douyin", "douyin"),
            Map.entry("抖音", "douyin"),
            Map.entry("抖店", "douyin"),
            Map.entry("amazon", "amazon"),
            Map.entry("amz", "amazon"),
            Map.entry("亚马逊", "amazon"),
            Map.entry("亞馬遜", "amazon"),
            Map.entry("shopee", "shopee"),
            Map.entry("虾皮", "shopee"),
            Map.entry("蝦皮", "shopee")
    );

    private PlatformNormalizer() {
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            throw BizException.of("IMPORT_INVALID", ImportColumnMapper.missingPlatformMessage());
        }
        String key = raw.trim().toLowerCase(Locale.ROOT);
        String mapped = ALIAS.get(key);
        if (mapped == null) {
            mapped = ALIAS.get(raw.trim());
        }
        if (mapped == null) {
            throw BizException.of("IMPORT_INVALID",
                    "平台「" + raw + "」无法识别。请填京东、淘宝、小红书、抖音、亚马逊或 Shopee");
        }
        return mapped;
    }

    public static boolean isKnown(String raw) {
        try {
            normalize(raw);
            return true;
        } catch (BizException e) {
            return false;
        }
    }

    /** 月份按当地时间：海外站用当地时区墙钟；国内默认上海 */
    public static ZoneId zoneOf(String platform) {
        String code;
        try {
            code = normalize(platform);
        } catch (BizException e) {
            return ZoneId.of("Asia/Shanghai");
        }
        return switch (code) {
            case "amazon" -> ZoneId.of("America/Los_Angeles");
            case "shopee" -> ZoneId.of("Asia/Singapore");
            default -> ZoneId.of("Asia/Shanghai");
        };
    }

    public static String labelOf(String platform) {
        return switch (platform == null ? "" : platform) {
            case "jd" -> "京东";
            case "taobao" -> "淘宝";
            case "douyin" -> "抖音";
            case "xiaohongshu" -> "小红书";
            case "amazon" -> "亚马逊";
            case "shopee" -> "Shopee";
            default -> platform == null ? "" : platform;
        };
    }
}
