package com.lumiinsight.modules.dict;

import com.lumiinsight.common.api.ApiResult;
import com.lumiinsight.modules.dict.dto.AspectDictPackView;
import com.lumiinsight.modules.dict.entity.AspectDict;
import com.lumiinsight.modules.dict.entity.AspectDictPack;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/dicts")
public class AspectDictController {

    private final AspectDictService aspectDictService;
    private final AspectDictPackService packService;

    public AspectDictController(AspectDictService aspectDictService, AspectDictPackService packService) {
        this.aspectDictService = aspectDictService;
        this.packService = packService;
    }

    @GetMapping("/packs")
    @PreAuthorize("hasAuthority('admin:dict:view')")
    public ApiResult<List<AspectDictPackView>> packs() {
        return ApiResult.ok(packService.listAll());
    }

    @PostMapping("/packs")
    @PreAuthorize("hasAuthority('admin:dict:edit')")
    public ApiResult<AspectDictPack> createPack(@RequestBody AspectDictPack req) {
        req.setId(null);
        return ApiResult.ok(packService.save(req));
    }

    @PutMapping("/packs/{id}")
    @PreAuthorize("hasAuthority('admin:dict:edit')")
    public ApiResult<AspectDictPack> updatePack(@PathVariable Long id, @RequestBody AspectDictPack req) {
        req.setId(id);
        return ApiResult.ok(packService.save(req));
    }

    @GetMapping("/aspects")
    @PreAuthorize("hasAuthority('admin:dict:view')")
    public ApiResult<List<AspectDict>> list(@RequestParam(required = false) Long packId) {
        return ApiResult.ok(aspectDictService.listAll(packId));
    }

    @PostMapping("/aspects")
    @PreAuthorize("hasAuthority('admin:dict:edit')")
    public ApiResult<AspectDict> create(@RequestBody AspectDict req) {
        req.setId(null);
        return ApiResult.ok(aspectDictService.save(req));
    }

    @PutMapping("/aspects/{id}")
    @PreAuthorize("hasAuthority('admin:dict:edit')")
    public ApiResult<AspectDict> update(@PathVariable Long id, @RequestBody AspectDict req) {
        req.setId(id);
        return ApiResult.ok(aspectDictService.save(req));
    }
}
