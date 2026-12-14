-- 月度洞察生成时缓存差评归并，本月判断打开可直接用，不必再调模型
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS project_brief_attr (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    project_id  BIGINT       NOT NULL,
    period_ym   VARCHAR(7)   NOT NULL COMMENT '洞察月份 YYYY-MM',
    body_json   JSON         NOT NULL COMMENT 'AspectAttribution 列表',
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_project_period (project_id, period_ym),
    KEY idx_brief_attr_project (project_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='本月判断用的差评归并缓存';
