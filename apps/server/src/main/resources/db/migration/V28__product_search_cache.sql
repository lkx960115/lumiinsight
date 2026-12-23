-- 商品关键词查找结果本地保存，同一平台同一词再查不再调用供应商
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS product_search_cache (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    platform        VARCHAR(16)  NOT NULL,
    keyword         VARCHAR(80)  NOT NULL,
    page_no         INT          NOT NULL,
    items_json      JSON         NOT NULL,
    has_more        TINYINT      NOT NULL DEFAULT 0,
    next_search_id  VARCHAR(128) NULL,
    item_count      INT          NOT NULL DEFAULT 0,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_platform_keyword_page (platform, keyword, page_no),
    KEY idx_search_cache_keyword (keyword)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品关键词查找本地缓存';
