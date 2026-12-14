ALTER TABLE project
    ADD COLUMN channel_products TEXT NULL COMMENT '各平台商品ID：{"jd":"…","taobao":"…"}，供数据服务拉取' AFTER platforms;
