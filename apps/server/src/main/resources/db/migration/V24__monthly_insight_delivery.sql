-- 按月卖：报告按月一份；项目可勾选品类包与海外档（不做支付）
SET NAMES utf8mb4;

SET @lumi_col := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'report' AND COLUMN_NAME = 'period_ym'
);
SET @lumi_sql := IF(
    @lumi_col = 0,
    'ALTER TABLE report ADD COLUMN period_ym VARCHAR(7) NULL COMMENT ''洞察月份 YYYY-MM'' AFTER project_id',
    'SELECT 1'
);
PREPARE lumi_stmt FROM @lumi_sql;
EXECUTE lumi_stmt;
DEALLOCATE PREPARE lumi_stmt;

SET @lumi_idx := (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'report' AND INDEX_NAME = 'idx_report_project_period'
);
SET @lumi_sql := IF(
    @lumi_idx = 0,
    'ALTER TABLE report ADD KEY idx_report_project_period (project_id, period_ym)',
    'SELECT 1'
);
PREPARE lumi_stmt FROM @lumi_sql;
EXECUTE lumi_stmt;
DEALLOCATE PREPARE lumi_stmt;

SET @lumi_col2 := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'project' AND COLUMN_NAME = 'delivery_json'
);
SET @lumi_sql := IF(
    @lumi_col2 = 0,
    'ALTER TABLE project ADD COLUMN delivery_json TEXT NULL COMMENT ''交付档：品类包与海外档 {"packs":["lighting"],"overseas":false}'' AFTER aspect_pack_id',
    'SELECT 1'
);
PREPARE lumi_stmt FROM @lumi_sql;
EXECUTE lumi_stmt;
DEALLOCATE PREPARE lumi_stmt;

UPDATE project
SET delivery_json = '{"packs":["lighting"],"overseas":false}'
WHERE delivery_json IS NULL OR delivery_json = '';
