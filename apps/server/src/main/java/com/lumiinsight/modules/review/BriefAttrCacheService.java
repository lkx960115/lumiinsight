package com.lumiinsight.modules.review;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumiinsight.modules.review.dto.AspectAttribution;
import com.lumiinsight.modules.review.entity.ProjectBriefAttr;
import com.lumiinsight.modules.review.mapper.ProjectBriefAttrMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.YearMonth;
import java.util.List;

@Service
public class BriefAttrCacheService {

    private static final Logger log = LoggerFactory.getLogger(BriefAttrCacheService.class);
    private static final ZoneId CST = ZoneId.of("Asia/Shanghai");

    private final ProjectBriefAttrMapper mapper;
    private final ObjectMapper objectMapper;

    public BriefAttrCacheService(ProjectBriefAttrMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    public void save(Long projectId, YearMonth period, List<AspectAttribution> attrs) {
        if (projectId == null || period == null) {
            return;
        }
        List<AspectAttribution> payload = attrs == null ? List.of() : attrs;
        try {
            String json = objectMapper.writeValueAsString(payload);
            ProjectBriefAttr row = mapper.selectOne(new LambdaQueryWrapper<ProjectBriefAttr>()
                    .eq(ProjectBriefAttr::getProjectId, projectId)
                    .eq(ProjectBriefAttr::getPeriodYm, period.toString())
                    .last("LIMIT 1"));
            if (row == null) {
                row = new ProjectBriefAttr();
                row.setProjectId(projectId);
                row.setPeriodYm(period.toString());
            }
            row.setBodyJson(json);
            row.setUpdatedAt(LocalDateTime.now(CST));
            if (row.getId() == null) {
                mapper.insert(row);
            } else {
                mapper.updateById(row);
            }
        } catch (Exception e) {
            log.warn("保存本月判断归并缓存失败 projectId={} period={}：{}", projectId, period, e.getMessage());
        }
    }

    public List<AspectAttribution> load(Long projectId, YearMonth period) {
        if (projectId == null || period == null) {
            return List.of();
        }
        ProjectBriefAttr row = mapper.selectOne(new LambdaQueryWrapper<ProjectBriefAttr>()
                .eq(ProjectBriefAttr::getProjectId, projectId)
                .eq(ProjectBriefAttr::getPeriodYm, period.toString())
                .last("LIMIT 1"));
        if (row == null || !StringUtils.hasText(row.getBodyJson())) {
            return List.of();
        }
        try {
            List<AspectAttribution> attrs = objectMapper.readValue(
                    row.getBodyJson(),
                    new TypeReference<List<AspectAttribution>>() {
                    }
            );
            return attrs == null ? List.of() : attrs;
        } catch (Exception e) {
            log.warn("读取本月判断归并缓存失败 projectId={} period={}：{}", projectId, period, e.getMessage());
            return List.of();
        }
    }

    public void clearProject(Long projectId) {
        if (projectId == null) {
            return;
        }
        mapper.delete(new LambdaQueryWrapper<ProjectBriefAttr>().eq(ProjectBriefAttr::getProjectId, projectId));
    }
}
