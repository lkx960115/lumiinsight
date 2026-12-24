-- 亚马逊、Shopee 评论通道：补齐缺失平台，并把旧模板改到当前可用路径
SET NAMES utf8mb4;

INSERT INTO data_source_channel (
    provider_id, platform, endpoint_path, http_method, request_template, review_mapping,
    items_path, next_cursor_path, has_more_path, page_size, supports_competitor, enabled
)
SELECT
    p.id,
    'amazon',
    '/api/amazon/get-product-top-reviews/v1',
    'GET',
    'asin=${productId}&country=US',
    '{"reviewId":"$.review_id","content":"$.review_comment","reviewTime":"$.review_date","likeCount":"$.helpful_votes","productId":"$.reviewed_product_asin","sourceUrl":"$.review_link"}',
    '$.data.reviews',
    NULL,
    NULL,
    20,
    1,
    1
FROM data_source_provider p
WHERE p.deleted = 0
  AND NOT EXISTS (
      SELECT 1 FROM data_source_channel c
      WHERE c.provider_id = p.id AND c.platform = 'amazon'
  );

INSERT INTO data_source_channel (
    provider_id, platform, endpoint_path, http_method, request_template, review_mapping,
    items_path, next_cursor_path, has_more_path, page_size, supports_competitor, enabled
)
SELECT
    p.id,
    'shopee',
    '/api/shopee/get-item-reviews/v1',
    'GET',
    'site=${site}&shopId=${shopId}&itemId=${itemId}&offset=0&ratingType=0',
    '{"reviewId":"$.cmtid","content":"$.comment","reviewTime":"$.ctime","likeCount":"$.like_count","productId":"$.itemid","sourceUrl":"$.url"}',
    '$.data.ratings',
    NULL,
    NULL,
    20,
    1,
    1
FROM data_source_provider p
WHERE p.deleted = 0
  AND NOT EXISTS (
      SELECT 1 FROM data_source_channel c
      WHERE c.provider_id = p.id AND c.platform = 'shopee'
  );

UPDATE data_source_channel
SET endpoint_path = '/api/amazon/get-product-top-reviews/v1',
    request_template = 'asin=${productId}&country=US',
    items_path = '$.data.reviews',
    review_mapping = '{"reviewId":"$.review_id","content":"$.review_comment","reviewTime":"$.review_date","likeCount":"$.helpful_votes","productId":"$.reviewed_product_asin","sourceUrl":"$.review_link"}',
    page_size = 20,
    enabled = 1
WHERE platform = 'amazon'
  AND (
      endpoint_path LIKE '%product-top-reviews-v1%'
      OR endpoint_path LIKE '%/api/amazon/product-top-reviews%'
  );

UPDATE data_source_channel
SET endpoint_path = '/api/shopee/get-item-reviews/v1',
    request_template = 'site=${site}&shopId=${shopId}&itemId=${itemId}&offset=0&ratingType=0',
    items_path = '$.data.ratings',
    review_mapping = '{"reviewId":"$.cmtid","content":"$.comment","reviewTime":"$.ctime","likeCount":"$.like_count","productId":"$.itemid","sourceUrl":"$.url"}',
    page_size = 20,
    enabled = 1
WHERE platform = 'shopee'
  AND (
      endpoint_path LIKE '%item-reviews-v1%'
      OR endpoint_path LIKE '%/api/shopee/item-reviews%'
  );
