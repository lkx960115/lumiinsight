-- 品类词典包：换一套方面词典就是另一个品类（可重复）

CREATE TABLE IF NOT EXISTS aspect_dict_pack (
    id         BIGINT PRIMARY KEY AUTO_INCREMENT,
    code       VARCHAR(32)  NOT NULL,
    name       VARCHAR(64)  NOT NULL,
    sort_no    INT          NOT NULL DEFAULT 0,
    enabled    TINYINT      NOT NULL DEFAULT 1,
    created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted    TINYINT      NOT NULL DEFAULT 0,
    UNIQUE KEY uk_aspect_dict_pack_code (code),
    UNIQUE KEY uk_aspect_dict_pack_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='方面词典品类包';

INSERT INTO aspect_dict_pack (code, name, sort_no, enabled)
SELECT v.code, v.name, v.sort_no, 1
FROM (
    SELECT 'lighting' AS code, '灯具' AS name, 1 AS sort_no UNION ALL
    SELECT 'appliance', '家电', 2 UNION ALL
    SELECT 'personal_care', '个护', 3
) v
WHERE NOT EXISTS (SELECT 1 FROM aspect_dict_pack p WHERE p.code = v.code);

SET @lumi_pack_col := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'aspect_dict' AND COLUMN_NAME = 'pack_id'
);
SET @lumi_sql := IF(
    @lumi_pack_col = 0,
    'ALTER TABLE aspect_dict ADD COLUMN pack_id BIGINT NULL COMMENT ''所属品类词典包'' AFTER id',
    'SELECT 1'
);
PREPARE lumi_stmt FROM @lumi_sql;
EXECUTE lumi_stmt;
DEALLOCATE PREPARE lumi_stmt;

UPDATE aspect_dict d
    INNER JOIN aspect_dict_pack p ON p.code = 'lighting'
SET d.pack_id = p.id
WHERE d.pack_id IS NULL;

UPDATE aspect_dict d
    INNER JOIN aspect_dict_pack p ON p.code = 'lighting'
SET d.pack_id = p.id
WHERE d.pack_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM aspect_dict_pack x WHERE x.id = d.pack_id);

ALTER TABLE aspect_dict
    MODIFY COLUMN pack_id BIGINT NOT NULL COMMENT '所属品类词典包';

SET @lumi_uk := (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'aspect_dict' AND INDEX_NAME = 'uk_aspect_dict_name'
);
SET @lumi_sql := IF(
    @lumi_uk > 0,
    'ALTER TABLE aspect_dict DROP INDEX uk_aspect_dict_name',
    'SELECT 1'
);
PREPARE lumi_stmt FROM @lumi_sql;
EXECUTE lumi_stmt;
DEALLOCATE PREPARE lumi_stmt;

SET @lumi_uk2 := (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'aspect_dict' AND INDEX_NAME = 'uk_aspect_dict_pack_name'
);
SET @lumi_sql := IF(
    @lumi_uk2 = 0,
    'ALTER TABLE aspect_dict ADD UNIQUE KEY uk_aspect_dict_pack_name (pack_id, name)',
    'SELECT 1'
);
PREPARE lumi_stmt FROM @lumi_sql;
EXECUTE lumi_stmt;
DEALLOCATE PREPARE lumi_stmt;

SET @lumi_proj_col := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'project' AND COLUMN_NAME = 'aspect_pack_id'
);
SET @lumi_sql := IF(
    @lumi_proj_col = 0,
    'ALTER TABLE project ADD COLUMN aspect_pack_id BIGINT NULL COMMENT ''分析用的方面词典品类包'' AFTER category',
    'SELECT 1'
);
PREPARE lumi_stmt FROM @lumi_sql;
EXECUTE lumi_stmt;
DEALLOCATE PREPARE lumi_stmt;

UPDATE project p
    INNER JOIN aspect_dict_pack pack ON pack.code = 'lighting'
SET p.aspect_pack_id = pack.id
WHERE p.aspect_pack_id IS NULL;

INSERT INTO aspect_dict (pack_id, name, keywords, sort_no, enabled)
SELECT p.id, v.name, v.keywords, v.sort_no, 1
FROM aspect_dict_pack p
JOIN (
    SELECT '噪音' AS name, '噪音,异响,嗡嗡,吵' AS keywords, 1 AS sort_no UNION ALL
    SELECT '能耗', '能耗,耗电,费电,省电,电费', 2 UNION ALL
    SELECT '清洗', '清洗,清洁,难洗,好洗,油污', 3 UNION ALL
    SELECT '制冷制热', '制冷,制热,不凉,不热,冷气,暖气', 4 UNION ALL
    SELECT '容量', '容量,空间,装得下,太小', 5 UNION ALL
    SELECT '材质', '材质,做工,面板,塑料感', 6 UNION ALL
    SELECT '安装', '安装,安装师傅,装不上', 7 UNION ALL
    SELECT '质量', '质量,坏了,故障,耐用', 8 UNION ALL
    SELECT '售后', '售后,客服,退换,保修', 9 UNION ALL
    SELECT '价格', '价格,贵,便宜,性价比', 10 UNION ALL
    SELECT '物流', '物流,快递,包装破损,送货', 11 UNION ALL
    SELECT '智能', '智能,APP,联网,语音', 12 UNION ALL
    SELECT '包装', '包装,盒,泡沫', 13 UNION ALL
    SELECT '其它', '', 99
) v
WHERE p.code = 'appliance'
  AND NOT EXISTS (
      SELECT 1 FROM aspect_dict d WHERE d.pack_id = p.id AND d.name = v.name AND d.deleted = 0
  );

INSERT INTO aspect_dict (pack_id, name, keywords, sort_no, enabled)
SELECT p.id, v.name, v.keywords, v.sort_no, 1
FROM aspect_dict_pack p
JOIN (
    SELECT '功效' AS name, '功效,效果,有用,没用,见效' AS keywords, 1 AS sort_no UNION ALL
    SELECT '肤感', '肤感,清爽,油腻,厚重,水润', 2 UNION ALL
    SELECT '香味', '香味,味道,香,刺鼻,无味', 3 UNION ALL
    SELECT '刺激', '刺激,过敏,刺痛,红肿,温和', 4 UNION ALL
    SELECT '成分', '成分,配方,添加剂,酒精', 5 UNION ALL
    SELECT '使用感受', '好用,难用,方便,挤不出', 6 UNION ALL
    SELECT '包装', '包装,瓶,泵头,漏', 7 UNION ALL
    SELECT '保质', '保质期,过期,新鲜', 8 UNION ALL
    SELECT '价格', '价格,贵,便宜,性价比', 9 UNION ALL
    SELECT '物流', '物流,快递,包装破损', 10 UNION ALL
    SELECT '售后', '售后,客服,退换', 11 UNION ALL
    SELECT '其它', '', 99
) v
WHERE p.code = 'personal_care'
  AND NOT EXISTS (
      SELECT 1 FROM aspect_dict d WHERE d.pack_id = p.id AND d.name = v.name AND d.deleted = 0
  );
