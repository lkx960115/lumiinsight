-- 数据服务通道：支持游标翻页（如小红书笔记评论）
SET NAMES utf8mb4;

SET @lumi_col := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'data_source_channel' AND COLUMN_NAME = 'next_cursor_path'
);
SET @lumi_sql := IF(
    @lumi_col = 0,
    'ALTER TABLE data_source_channel ADD COLUMN next_cursor_path VARCHAR(255) NULL COMMENT ''下一页游标 JSONPath，如 $.data.cursor'' AFTER items_path',
    'SELECT 1'
);
PREPARE lumi_stmt FROM @lumi_sql;
EXECUTE lumi_stmt;
DEALLOCATE PREPARE lumi_stmt;

SET @lumi_col2 := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'data_source_channel' AND COLUMN_NAME = 'has_more_path'
);
SET @lumi_sql := IF(
    @lumi_col2 = 0,
    'ALTER TABLE data_source_channel ADD COLUMN has_more_path VARCHAR(255) NULL COMMENT ''是否还有下一页 JSONPath，如 $.data.has_more'' AFTER next_cursor_path',
    'SELECT 1'
);
PREPARE lumi_stmt FROM @lumi_sql;
EXECUTE lumi_stmt;
DEALLOCATE PREPARE lumi_stmt;
