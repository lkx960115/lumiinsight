package com.lumiinsight.modules.project;

import com.lumiinsight.common.api.ApiResult;
import com.lumiinsight.modules.datasource.ProductIdLookupService;
import com.lumiinsight.modules.datasource.dto.ProductIdParseView;
import com.lumiinsight.modules.datasource.dto.ProductSearchView;
import com.lumiinsight.modules.project.dto.ProductIdFillRequest;
import com.lumiinsight.modules.project.dto.ProductIdParseRequest;
import com.lumiinsight.modules.project.dto.ProjectView;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/product-ids")
public class ProductIdLookupController {

    private final ProductIdLookupService lookupService;
    private final ProjectService projectService;

    public ProductIdLookupController(ProductIdLookupService lookupService, ProjectService projectService) {
        this.lookupService = lookupService;
        this.projectService = projectService;
    }

    @GetMapping("/search")
    @PreAuthorize("hasAuthority('project:view')")
    public ApiResult<ProductSearchView> search(
            @PathVariable Long projectId,
            @RequestParam String platform,
            @RequestParam String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(required = false) String searchId
    ) {
        return ApiResult.ok(lookupService.search(projectId, platform, keyword, page, searchId));
    }

    @PostMapping("/parse")
    @PreAuthorize("hasAuthority('project:view')")
    public ApiResult<ProductIdParseView> parse(
            @PathVariable Long projectId,
            @RequestBody ProductIdParseRequest request
    ) {
        return ApiResult.ok(lookupService.parse(projectId, request == null ? null : request.getUrl()));
    }

    @PostMapping("/fill")
    @PreAuthorize("hasAuthority('project:edit')")
    public ApiResult<ProjectView> fill(
            @PathVariable Long projectId,
            @RequestBody ProductIdFillRequest request
    ) {
        ProductIdFillRequest body = request == null ? new ProductIdFillRequest() : request;
        return ApiResult.ok(projectService.fillProductId(
                projectId,
                body.getTarget(),
                body.getCompetitorName(),
                body.getPlatform(),
                body.getProductId()
        ));
    }
}
