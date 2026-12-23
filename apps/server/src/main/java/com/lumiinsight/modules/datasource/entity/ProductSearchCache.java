package com.lumiinsight.modules.datasource.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("product_search_cache")
public class ProductSearchCache {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String platform;
    private String keyword;
    private Integer pageNo;
    private String itemsJson;
    private Integer hasMore;
    private String nextSearchId;
    private Integer itemCount;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
