-- 今日及以往按统一 0.20 记下的 Just One 成功调用，改回控制台已对上的接口单价。
-- 只改仍是 0.20、且一次请求的成功记录，避免把已经改过的金额再乘一遍。
UPDATE data_source_usage u
JOIN data_source_provider p ON p.id = u.provider_id
SET u.cost_yuan = CASE
    WHEN u.detail LIKE '查找商品ID%' AND u.platform = 'amazon' THEN 0.10
    WHEN u.detail LIKE '查找商品ID%' AND u.platform = 'jd' THEN 0.15
    WHEN u.detail LIKE '查找商品ID%' AND u.platform = 'douyin' THEN 0.25
    WHEN u.detail NOT LIKE '查找商品ID%' AND u.platform = 'amazon' THEN 0.10
    WHEN u.detail NOT LIKE '查找商品ID%' AND u.platform = 'xiaohongshu' THEN 0.15
    ELSE u.cost_yuan
END
WHERE p.base_url LIKE '%justoneapi.com%'
  AND u.success = 1
  AND u.request_count = 1
  AND u.cost_yuan = 0.20;
