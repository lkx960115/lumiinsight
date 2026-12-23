-- 亚马逊评论时间改用标准日期，避免英文句子写入时整页丢掉
UPDATE data_source_channel
SET review_mapping = REPLACE(
        REPLACE(review_mapping, '"reviewTime":"$.review_date"', '"reviewTime":"$.review_date_iso"'),
        '"reviewTime": "$.review_date"',
        '"reviewTime": "$.review_date_iso"'
    )
WHERE platform = 'amazon'
  AND review_mapping LIKE '%reviewTime%'
  AND review_mapping LIKE '%$.review_date%'
  AND review_mapping NOT LIKE '%review_date_iso%';
