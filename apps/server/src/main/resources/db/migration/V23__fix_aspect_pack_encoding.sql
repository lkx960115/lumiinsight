-- 修复品类包中文名乱码，并去掉家电/个护方面的重复乱码行
SET NAMES utf8mb4;

UPDATE aspect_dict_pack SET name = '灯具' WHERE code = 'lighting' AND name <> '灯具';
UPDATE aspect_dict_pack SET name = '家电' WHERE code = 'appliance' AND name <> '家电';
UPDATE aspect_dict_pack SET name = '个护' WHERE code = 'personal_care' AND name <> '个护';

DELETE d
FROM aspect_dict d
INNER JOIN aspect_dict_pack p ON p.id = d.pack_id
WHERE p.code = 'appliance'
  AND d.name NOT IN (
      '噪音', '能耗', '清洗', '制冷制热', '容量', '材质', '安装',
      '质量', '售后', '价格', '物流', '智能', '包装', '其它'
  );

DELETE d
FROM aspect_dict d
INNER JOIN aspect_dict_pack p ON p.id = d.pack_id
WHERE p.code = 'personal_care'
  AND d.name NOT IN (
      '功效', '肤感', '香味', '刺激', '成分', '使用感受', '包装',
      '保质', '价格', '物流', '售后', '其它'
  );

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
