-- Shopee 评论接口当前不可用，先停用通道，页面不再露出
UPDATE data_source_channel
SET enabled = 0
WHERE platform = 'shopee';
