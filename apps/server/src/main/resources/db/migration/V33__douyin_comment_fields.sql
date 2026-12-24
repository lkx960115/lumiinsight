-- 抖音评论接口返回大写字段，旧模板按小写取编号和正文，整页会被丢掉
UPDATE data_source_channel
SET review_mapping = '{"reviewId":"$.Id","content":"$.Content","reviewTime":"$.CommentTime","likeCount":"$.Likes","productId":"$.ProductId","sourceUrl":"$.url"}'
WHERE platform = 'douyin'
  AND (
      review_mapping LIKE '%$.create_time%'
      OR review_mapping LIKE '%$.digg_count%'
      OR review_mapping LIKE '%"$.id"%'
      OR review_mapping LIKE '%"$.content"%'
  )
  AND review_mapping NOT LIKE '%$.CommentTime%';
