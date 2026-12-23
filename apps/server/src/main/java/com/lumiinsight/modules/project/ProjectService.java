package com.lumiinsight.modules.project;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumiinsight.common.exception.BizException;
import com.lumiinsight.common.security.AuthUser;
import com.lumiinsight.common.security.SecurityUtils;
import com.lumiinsight.infra.minio.ObjectStorage;
import com.lumiinsight.modules.alert.entity.AlertHistory;
import com.lumiinsight.modules.alert.mapper.AlertHistoryMapper;
import com.lumiinsight.modules.ask.entity.AskHistory;
import com.lumiinsight.modules.ask.mapper.AskHistoryMapper;
import com.lumiinsight.modules.audit.AuditService;
import com.lumiinsight.modules.dict.AspectDictPackService;
import com.lumiinsight.modules.dict.entity.AspectDictPack;
import com.lumiinsight.modules.project.dto.ProjectDelivery;
import com.lumiinsight.modules.evidence.QdrantClient;
import com.lumiinsight.modules.evidence.entity.Evidence;
import com.lumiinsight.modules.evidence.mapper.EvidenceMapper;
import com.lumiinsight.modules.importdata.entity.ImportJob;
import com.lumiinsight.modules.importdata.mapper.ImportJobMapper;
import com.lumiinsight.modules.llm.entity.LlmUsage;
import com.lumiinsight.modules.llm.mapper.LlmUsageMapper;
import com.lumiinsight.modules.pipeline.JobStatus;
import com.lumiinsight.modules.pipeline.entity.PipelineJob;
import com.lumiinsight.modules.pipeline.mapper.PipelineJobMapper;
import com.lumiinsight.modules.review.BriefAttrCacheService;
import com.lumiinsight.modules.project.dto.ProjectSaveRequest;
import com.lumiinsight.modules.project.dto.ProjectView;
import com.lumiinsight.modules.project.entity.Project;
import com.lumiinsight.modules.project.entity.ProjectMember;
import com.lumiinsight.modules.project.mapper.ProjectMapper;
import com.lumiinsight.modules.project.mapper.ProjectMemberMapper;
import com.lumiinsight.modules.report.entity.Report;
import com.lumiinsight.modules.report.mapper.ReportMapper;
import com.lumiinsight.modules.review.entity.Review;
import com.lumiinsight.modules.review.entity.ReviewAspect;
import com.lumiinsight.modules.review.mapper.ReviewAspectMapper;
import com.lumiinsight.modules.review.mapper.ReviewMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ProjectService {

    private final ProjectMapper projectMapper;
    private final ProjectMemberMapper memberMapper;
    private final ReviewMapper reviewMapper;
    private final ReviewAspectMapper reviewAspectMapper;
    private final EvidenceMapper evidenceMapper;
    private final ReportMapper reportMapper;
    private final PipelineJobMapper pipelineJobMapper;
    private final ImportJobMapper importJobMapper;
    private final LlmUsageMapper llmUsageMapper;
    private final AskHistoryMapper askHistoryMapper;
    private final AlertHistoryMapper alertHistoryMapper;
    private final BriefAttrCacheService briefAttrCacheService;
    private final QdrantClient qdrantClient;
    private final ObjectStorage objectStorage;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;
    private final AspectDictPackService aspectDictPackService;

    public ProjectService(
            ProjectMapper projectMapper,
            ProjectMemberMapper memberMapper,
            ReviewMapper reviewMapper,
            ReviewAspectMapper reviewAspectMapper,
            EvidenceMapper evidenceMapper,
            ReportMapper reportMapper,
            PipelineJobMapper pipelineJobMapper,
            ImportJobMapper importJobMapper,
            LlmUsageMapper llmUsageMapper,
            AskHistoryMapper askHistoryMapper,
            AlertHistoryMapper alertHistoryMapper,
            BriefAttrCacheService briefAttrCacheService,
            QdrantClient qdrantClient,
            ObjectStorage objectStorage,
            ObjectMapper objectMapper,
            AuditService auditService,
            AspectDictPackService aspectDictPackService
    ) {
        this.projectMapper = projectMapper;
        this.memberMapper = memberMapper;
        this.reviewMapper = reviewMapper;
        this.reviewAspectMapper = reviewAspectMapper;
        this.evidenceMapper = evidenceMapper;
        this.reportMapper = reportMapper;
        this.pipelineJobMapper = pipelineJobMapper;
        this.importJobMapper = importJobMapper;
        this.llmUsageMapper = llmUsageMapper;
        this.askHistoryMapper = askHistoryMapper;
        this.alertHistoryMapper = alertHistoryMapper;
        this.briefAttrCacheService = briefAttrCacheService;
        this.qdrantClient = qdrantClient;
        this.objectStorage = objectStorage;
        this.objectMapper = objectMapper;
        this.auditService = auditService;
        this.aspectDictPackService = aspectDictPackService;
    }

    public Page<ProjectView> page(long page, long size) {
        return page(page, size, null);
    }

    public Page<ProjectView> page(long page, long size, String keyword) {
        AuthUser user = SecurityUtils.requireUser();
        LambdaQueryWrapper<Project> q = new LambdaQueryWrapper<Project>().orderByDesc(Project::getId);
        if (!SecurityUtils.isAdmin()) {
            List<Long> ids = visibleProjectIds(user.getUserId());
            if (ids.isEmpty()) {
                return new Page<>(page, size, 0);
            }
            q.in(Project::getId, ids);
        }
        String key = keyword == null ? "" : keyword.trim();
        if (StringUtils.hasText(key)) {
            q.and(w -> w.like(Project::getName, key)
                    .or().like(Project::getBrand, key)
                    .or().like(Project::getMainModel, key)
                    .or().like(Project::getCategory, key));
        }
        Page<Project> raw = projectMapper.selectPage(new Page<>(page, size), q);
        Page<ProjectView> out = new Page<>(raw.getCurrent(), raw.getSize(), raw.getTotal());
        out.setRecords(raw.getRecords().stream().map(this::toView).toList());
        return out;
    }

    public ProjectView detail(Long id) {
        return toView(requireVisible(id));
    }

    @Transactional
    public Long create(ProjectSaveRequest req) {
        AuthUser user = SecurityUtils.requireUser();
        Project project = new Project();
        apply(project, req);
        project.setOwnerId(user.getUserId());
        projectMapper.insert(project);
        replaceMembers(project.getId(), user.getUserId(), req.getMemberIds());
        auditService.record("project.create", "project", project.getName());
        return project.getId();
    }

    @Transactional
    public void update(Long id, ProjectSaveRequest req) {
        Project project = requireVisible(id);
        if (!SecurityUtils.isAdmin() && !project.getOwnerId().equals(SecurityUtils.requireUser().getUserId())) {
            throw BizException.of("FORBIDDEN", "只有负责人可以修改项目");
        }
        apply(project, req);
        projectMapper.updateById(project);
        replaceMembers(id, project.getOwnerId(), req.getMemberIds());
        auditService.record("project.update", "project", project.getName());
    }

    @Transactional
    public void delete(Long id) {
        Project project = requireVisible(id);
        if (!SecurityUtils.isAdmin() && !project.getOwnerId().equals(SecurityUtils.requireUser().getUserId())) {
            throw BizException.of("FORBIDDEN", "只有负责人可以删除项目");
        }
        Long running = pipelineJobMapper.selectCount(
                new LambdaQueryWrapper<PipelineJob>()
                        .eq(PipelineJob::getProjectId, id)
                        .in(PipelineJob::getStatus, List.of(
                                JobStatus.PENDING.name(),
                                JobStatus.IMPORTING.name(),
                                JobStatus.CLEANING.name(),
                                JobStatus.ANALYZING.name(),
                                JobStatus.INDEXING.name(),
                                JobStatus.REPORTING.name()
                        ))
        );
        Long importing = importJobMapper.selectCount(
                new LambdaQueryWrapper<ImportJob>()
                        .eq(ImportJob::getProjectId, id)
                        .eq(ImportJob::getStatus, JobStatus.IMPORTING.name())
        );
        if ((running != null && running > 0) || (importing != null && importing > 0)) {
            throw BizException.of("CONFLICT", "项目正在处理中，请完成后再删除");
        }
        List<ImportJob> imports = importJobMapper.selectList(
                new LambdaQueryWrapper<ImportJob>().eq(ImportJob::getProjectId, id)
        );
        askHistoryMapper.delete(new LambdaQueryWrapper<AskHistory>().eq(AskHistory::getProjectId, id));
        alertHistoryMapper.delete(new LambdaQueryWrapper<AlertHistory>().eq(AlertHistory::getProjectId, id));
        briefAttrCacheService.clearProject(id);
        evidenceMapper.delete(new LambdaQueryWrapper<Evidence>().eq(Evidence::getProjectId, id));
        reviewAspectMapper.delete(new LambdaQueryWrapper<ReviewAspect>().eq(ReviewAspect::getProjectId, id));
        reportMapper.delete(new LambdaQueryWrapper<Report>().eq(Report::getProjectId, id));
        pipelineJobMapper.delete(new LambdaQueryWrapper<PipelineJob>().eq(PipelineJob::getProjectId, id));
        llmUsageMapper.delete(new LambdaQueryWrapper<LlmUsage>().eq(LlmUsage::getProjectId, id));
        reviewMapper.delete(new LambdaQueryWrapper<Review>().eq(Review::getProjectId, id));
        importJobMapper.delete(new LambdaQueryWrapper<ImportJob>().eq(ImportJob::getProjectId, id));
        memberMapper.delete(new LambdaQueryWrapper<ProjectMember>().eq(ProjectMember::getProjectId, id));
        projectMapper.deleteById(id);
        auditService.record("project.delete", "project", project.getName());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                qdrantClient.deleteByProject(id);
                for (ImportJob job : imports) {
                    objectStorage.removeQuietly(job.getObjectKey());
                    objectStorage.removeQuietly(job.getErrorObjectKey());
                }
            }
        });
    }

    public List<Long> visibleProjectIdsForCurrent() {
        if (SecurityUtils.isAdmin()) {
            return null;
        }
        return visibleProjectIds(SecurityUtils.requireUser().getUserId());
    }

    /** 后台任务用：只确认项目还在。权限已在提交任务的请求里核过，线程里没有登录人。 */
    public Project requireExisting(Long id) {
        Project project = projectMapper.selectById(id);
        if (project == null) {
            throw BizException.of("NOT_FOUND", "项目不存在");
        }
        return project;
    }

    public Project requireVisible(Long id) {
        Project project = requireExisting(id);
        if (SecurityUtils.isAdmin()) {
            return project;
        }
        Long uid = SecurityUtils.requireUser().getUserId();
        if (project.getOwnerId().equals(uid)) {
            return project;
        }
        Long member = memberMapper.selectCount(new LambdaQueryWrapper<ProjectMember>()
                .eq(ProjectMember::getProjectId, id)
                .eq(ProjectMember::getUserId, uid));
        if (member == null || member == 0) {
            throw BizException.of("FORBIDDEN", "无权访问该项目");
        }
        return project;
    }

    private List<Long> visibleProjectIds(Long userId) {
        List<Long> ids = new ArrayList<>();
        projectMapper.selectList(new LambdaQueryWrapper<Project>().eq(Project::getOwnerId, userId))
                .forEach(p -> ids.add(p.getId()));
        memberMapper.selectList(new LambdaQueryWrapper<ProjectMember>().eq(ProjectMember::getUserId, userId))
                .forEach(m -> ids.add(m.getProjectId()));
        return ids.stream().distinct().toList();
    }

    private void replaceMembers(Long projectId, Long ownerId, List<Long> memberIds) {
        memberMapper.delete(new LambdaQueryWrapper<ProjectMember>().eq(ProjectMember::getProjectId, projectId));
        List<Long> all = new ArrayList<>();
        all.add(ownerId);
        if (memberIds != null) {
            all.addAll(memberIds);
        }
        all.stream().distinct().forEach(uid -> {
            ProjectMember m = new ProjectMember();
            m.setProjectId(projectId);
            m.setUserId(uid);
            memberMapper.insert(m);
        });
    }

    private void apply(Project project, ProjectSaveRequest req) {
        project.setName(req.getName().trim());
        ProjectDelivery delivery = (req.getDelivery() == null ? ProjectDelivery.defaults() : req.getDelivery()).normalized();
        AspectDictPack pack = aspectDictPackService.requireEnabled(req.getAspectPackId());
        if (!delivery.allowsPackCode(pack.getCode())) {
            throw BizException.of("BAD_REQUEST", "当前交付档未开通「" + pack.getName() + "」品类包");
        }
        project.setAspectPackId(pack.getId());
        project.setCategory(pack.getName());
        project.setBrand(req.getBrand());
        project.setMainModel(req.getMainModel());
        project.setCompetitors(writeJson(req.getCompetitors()));
        project.setKeywords(writeJson(req.getKeywords()));
        List<String> platforms = req.getPlatforms() == null ? List.of() : new ArrayList<>(req.getPlatforms());
        Map<String, String> products = req.getChannelProducts() == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(req.getChannelProducts());
        if (hasOverseasChoice(platforms, products)) {
            delivery.setOverseas(true);
        }
        project.setDeliveryJson(writeDelivery(delivery));
        platforms.removeIf(code -> "shopee".equalsIgnoreCase(code));
        products.remove("shopee");
        if (!delivery.isOverseas()) {
            platforms.removeIf(code -> "amazon".equalsIgnoreCase(code));
            products.remove("amazon");
        }
        project.setPlatforms(writeJson(platforms));
        project.setChannelProducts(writeMap(products));
        Map<String, Map<String, String>> competitorProducts = req.getCompetitorChannelProducts() != null
                ? req.getCompetitorChannelProducts()
                : readNestedMap(project.getCompetitorChannelProducts());
        project.setCompetitorChannelProducts(writeNestedMap(competitorProducts, req.getCompetitors(), delivery.isOverseas()));
        project.setTimeStart(req.getTimeStart());
        project.setTimeEnd(req.getTimeEnd());
    }

    @Transactional
    public ProjectView fillProductId(Long id, String target, String competitorName, String platform, String productId) {
        Project project = requireVisible(id);
        if (!SecurityUtils.isAdmin() && !project.getOwnerId().equals(SecurityUtils.requireUser().getUserId())) {
            throw BizException.of("FORBIDDEN", "只有负责人可以修改项目");
        }
        String code = platform == null ? "" : platform.trim().toLowerCase();
        String pid = productId == null ? "" : productId.trim();
        if (!StringUtils.hasText(code) || !StringUtils.hasText(pid)) {
            throw BizException.of("VALIDATION_ERROR", "请选择平台并填入商品ID");
        }
        ProjectDelivery delivery = readDelivery(project.getDeliveryJson());
        if ("shopee".equals(code)) {
            throw BizException.of("VALIDATION_ERROR", "当前先不接 Shopee");
        }
        if ("amazon".equals(code)) {
            if (!delivery.isOverseas()) {
                delivery.setOverseas(true);
                project.setDeliveryJson(writeDelivery(delivery));
            }
            List<String> platforms = new ArrayList<>(readJson(project.getPlatforms()));
            if (platforms.stream().noneMatch(code::equalsIgnoreCase)) {
                platforms.add(code);
                project.setPlatforms(writeJson(platforms));
            }
        }
        if ("competitor".equals(target)) {
            String name = competitorName == null ? "" : competitorName.trim();
            if (!StringUtils.hasText(name)) {
                throw BizException.of("VALIDATION_ERROR", "请填写竞品名称");
            }
            List<String> competitors = new ArrayList<>(readJson(project.getCompetitors()));
            if (competitors.stream().noneMatch(name::equals)) {
                competitors.add(name);
                project.setCompetitors(writeJson(competitors));
            }
            Map<String, Map<String, String>> nested = readNestedMap(project.getCompetitorChannelProducts());
            Map<String, String> row = new LinkedHashMap<>(nested.getOrDefault(name, Map.of()));
            row.put(code, pid);
            nested.put(name, row);
            project.setCompetitorChannelProducts(writeNestedMap(nested, competitors, delivery.isOverseas()));
        } else {
            Map<String, String> products = new LinkedHashMap<>(readMap(project.getChannelProducts()));
            products.put(code, pid);
            project.setChannelProducts(writeMap(products));
        }
        projectMapper.updateById(project);
        auditService.record("project.update", "project", project.getName());
        return toView(project);
    }

    private static boolean hasOverseasChoice(List<String> platforms, Map<String, String> products) {
        if (platforms != null) {
            for (String code : platforms) {
                if ("amazon".equalsIgnoreCase(code)) {
                    return true;
                }
            }
        }
        if (products != null) {
            if (StringUtils.hasText(products.get("amazon"))) {
                return true;
            }
        }
        return false;
    }

    private ProjectView toView(Project p) {
        long reviews = reviewMapper.selectCount(new LambdaQueryWrapper<Review>()
                .eq(Review::getProjectId, p.getId())
                .eq(Review::getCounted, 1));
        Long packId = p.getAspectPackId();
        if (packId == null) {
            packId = aspectDictPackService.requireDefault().getId();
        }
        return ProjectView.builder()
                .id(p.getId())
                .name(p.getName())
                .category(p.getCategory())
                .aspectPackId(packId)
                .delivery(readDelivery(p.getDeliveryJson()))
                .brand(p.getBrand())
                .mainModel(p.getMainModel())
                .competitors(readJson(p.getCompetitors()))
                .keywords(readJson(p.getKeywords()))
                .platforms(readJson(p.getPlatforms()).stream().filter(code -> !"shopee".equalsIgnoreCase(code)).toList())
                .channelProducts(readMap(p.getChannelProducts()))
                .competitorChannelProducts(readNestedMap(p.getCompetitorChannelProducts()))
                .timeStart(p.getTimeStart())
                .timeEnd(p.getTimeEnd())
                .ownerId(p.getOwnerId())
                .createdAt(p.getCreatedAt())
                .reviewCount(reviews)
                .build();
    }

    private String writeDelivery(ProjectDelivery delivery) {
        try {
            return objectMapper.writeValueAsString(delivery.normalized());
        } catch (Exception e) {
            return "{\"packs\":[\"lighting\"],\"overseas\":false}";
        }
    }

    private ProjectDelivery readDelivery(String json) {
        if (!StringUtils.hasText(json)) {
            return ProjectDelivery.defaults();
        }
        try {
            ProjectDelivery raw = objectMapper.readValue(json, ProjectDelivery.class);
            return raw == null ? ProjectDelivery.defaults() : raw.normalized();
        } catch (Exception e) {
            return ProjectDelivery.defaults();
        }
    }

    private String writeJson(List<String> list) {
        try {
            return objectMapper.writeValueAsString(list == null ? List.of() : list);
        } catch (Exception e) {
            return "[]";
        }
    }

    private String writeMap(Map<String, String> map) {
        try {
            Map<String, String> cleaned = new LinkedHashMap<>();
            if (map != null) {
                for (Map.Entry<String, String> entry : map.entrySet()) {
                    if (!StringUtils.hasText(entry.getKey()) || !StringUtils.hasText(entry.getValue())) {
                        continue;
                    }
                    cleaned.put(entry.getKey().trim().toLowerCase(), entry.getValue().trim());
                }
            }
            return objectMapper.writeValueAsString(cleaned);
        } catch (Exception e) {
            return "{}";
        }
    }

    private List<String> readJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, String> readMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> raw = objectMapper.readValue(json, new TypeReference<>() {
            });
            return raw == null ? Map.of() : raw;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private Map<String, Map<String, String>> readNestedMap(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Map<String, String>> raw = objectMapper.readValue(json, new TypeReference<>() {
            });
            return raw == null ? new LinkedHashMap<>() : new LinkedHashMap<>(raw);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private String writeNestedMap(
            Map<String, Map<String, String>> map,
            List<String> competitors,
            boolean overseas
    ) {
        try {
            Map<String, Map<String, String>> cleaned = new LinkedHashMap<>();
            List<String> allowed = competitors == null ? List.of() : competitors.stream()
                    .filter(StringUtils::hasText)
                    .map(String::trim)
                    .toList();
            if (map != null) {
                for (Map.Entry<String, Map<String, String>> entry : map.entrySet()) {
                    if (!StringUtils.hasText(entry.getKey()) || entry.getValue() == null) {
                        continue;
                    }
                    String name = entry.getKey().trim();
                    if (!allowed.isEmpty() && allowed.stream().noneMatch(name::equals)) {
                        continue;
                    }
                    Map<String, String> row = new LinkedHashMap<>();
                    for (Map.Entry<String, String> item : entry.getValue().entrySet()) {
                        if (!StringUtils.hasText(item.getKey()) || !StringUtils.hasText(item.getValue())) {
                            continue;
                        }
                        String code = item.getKey().trim().toLowerCase();
                        if ("shopee".equals(code) || (!overseas && "amazon".equals(code))) {
                            continue;
                        }
                        row.put(code, item.getValue().trim());
                    }
                    if (!row.isEmpty()) {
                        cleaned.put(name, row);
                    }
                }
            }
            return objectMapper.writeValueAsString(cleaned);
        } catch (Exception e) {
            return "{}";
        }
    }
}
