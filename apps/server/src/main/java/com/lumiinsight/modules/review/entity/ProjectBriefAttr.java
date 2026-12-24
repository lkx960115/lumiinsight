package com.lumiinsight.modules.review.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("project_brief_attr")
public class ProjectBriefAttr {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String periodYm;
    private String bodyJson;
    private LocalDateTime updatedAt;
}
