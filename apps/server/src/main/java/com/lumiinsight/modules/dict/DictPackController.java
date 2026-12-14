package com.lumiinsight.modules.dict;

import com.lumiinsight.common.api.ApiResult;
import com.lumiinsight.modules.dict.dto.AspectDictPackView;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 工作台选品类用：只读已启用词典包 */
@RestController
@RequestMapping("/api/v1/dicts")
public class DictPackController {

    private final AspectDictPackService packService;

    public DictPackController(AspectDictPackService packService) {
        this.packService = packService;
    }

    @GetMapping("/packs")
    @PreAuthorize("isAuthenticated()")
    public ApiResult<List<AspectDictPackView>> packs() {
        return ApiResult.ok(packService.listEnabled());
    }
}
