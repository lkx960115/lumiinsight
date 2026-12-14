-- 可重复：列已存在时跳过（MySQL DDL 可能先落库再被 Flyway 记成失败）
SET @lumi_col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'project'
      AND COLUMN_NAME = 'channel_products'
);
SET @lumi_sql := IF(
    @lumi_col_exists = 0,
    'ALTER TABLE project ADD COLUMN channel_products TEXT NULL COMMENT ''各平台商品ID：{"jd":"…","taobao":"…"}，供数据服务拉取'' AFTER platforms',
    'SELECT 1'
);
PREPARE lumi_stmt FROM @lumi_sql;
EXECUTE lumi_stmt;
DEALLOCATE PREPARE lumi_stmt;
