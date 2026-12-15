package com.lumiinsight.modules.dict;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lumiinsight.common.exception.BizException;
import com.lumiinsight.modules.audit.AuditService;
import com.lumiinsight.modules.dict.dto.AspectDictPackView;
import com.lumiinsight.modules.dict.entity.AspectDict;
import com.lumiinsight.modules.dict.entity.AspectDictPack;
import com.lumiinsight.modules.dict.mapper.AspectDictMapper;
import com.lumiinsight.modules.dict.mapper.AspectDictPackMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

@Service
public class AspectDictPackService {

    public static final String DEFAULT_CODE = "lighting";

    private final AspectDictPackMapper packMapper;
    private final AspectDictMapper aspectDictMapper;
    private final AuditService auditService;

    public AspectDictPackService(
            AspectDictPackMapper packMapper,
            AspectDictMapper aspectDictMapper,
            AuditService auditService
    ) {
        this.packMapper = packMapper;
        this.aspectDictMapper = aspectDictMapper;
        this.auditService = auditService;
    }

    public List<AspectDictPackView> listAll() {
        List<AspectDictPack> rows = packMapper.selectList(
                new LambdaQueryWrapper<AspectDictPack>().orderByAsc(AspectDictPack::getSortNo)
        );
        return toViews(rows);
    }

    public List<AspectDictPackView> listEnabled() {
        List<AspectDictPack> rows = packMapper.selectList(
                new LambdaQueryWrapper<AspectDictPack>()
                        .eq(AspectDictPack::getEnabled, 1)
                        .orderByAsc(AspectDictPack::getSortNo)
        );
        return toViews(rows);
    }

    public AspectDictPack requireEnabled(Long packId) {
        if (packId == null) {
            return requireDefault();
        }
        AspectDictPack pack = packMapper.selectById(packId);
        if (pack == null) {
            throw BizException.of("NOT_FOUND", "品类词典不存在");
        }
        if (pack.getEnabled() == null || pack.getEnabled() != 1) {
            throw BizException.of("BAD_REQUEST", "该品类词典已停用");
        }
        return pack;
    }

    public AspectDictPack requireDefault() {
        AspectDictPack pack = packMapper.selectOne(new LambdaQueryWrapper<AspectDictPack>()
                .eq(AspectDictPack::getCode, DEFAULT_CODE)
                .last("LIMIT 1"));
        if (pack == null) {
            pack = packMapper.selectOne(new LambdaQueryWrapper<AspectDictPack>()
                    .eq(AspectDictPack::getEnabled, 1)
                    .orderByAsc(AspectDictPack::getSortNo)
                    .last("LIMIT 1"));
        }
        if (pack == null) {
            throw BizException.of("NOT_FOUND", "还没有品类词典，请先在系统管理新增");
        }
        return pack;
    }

    public Long resolvePackId(Long packId) {
        if (packId != null) {
            AspectDictPack pack = packMapper.selectById(packId);
            if (pack != null && pack.getEnabled() != null && pack.getEnabled() == 1) {
                return pack.getId();
            }
        }
        return requireDefault().getId();
    }

    public AspectDictPack save(AspectDictPack req) {
        if (!StringUtils.hasText(req.getName())) {
            throw BizException.of("BAD_REQUEST", "品类名称不能为空");
        }
        if (!StringUtils.hasText(req.getCode())) {
            throw BizException.of("BAD_REQUEST", "品类编码不能为空");
        }
        String name = req.getName().trim();
        String code = req.getCode().trim().toLowerCase();
        if (!code.matches("^[a-z][a-z0-9_]{1,30}$")) {
            throw BizException.of("BAD_REQUEST", "编码用小写字母开头，可含数字和下划线");
        }
        Long nameDup = packMapper.selectCount(new LambdaQueryWrapper<AspectDictPack>()
                .eq(AspectDictPack::getName, name)
                .ne(req.getId() != null, AspectDictPack::getId, req.getId()));
        if (nameDup != null && nameDup > 0) {
            throw BizException.of("DUPLICATE", "品类名称已存在");
        }
        Long codeDup = packMapper.selectCount(new LambdaQueryWrapper<AspectDictPack>()
                .eq(AspectDictPack::getCode, code)
                .ne(req.getId() != null, AspectDictPack::getId, req.getId()));
        if (codeDup != null && codeDup > 0) {
            throw BizException.of("DUPLICATE", "品类编码已存在");
        }
        AspectDictPack row = req.getId() == null ? new AspectDictPack() : packMapper.selectById(req.getId());
        if (req.getId() != null && row == null) {
            throw BizException.of("NOT_FOUND", "品类词典不存在");
        }
        if (row.getId() != null && DEFAULT_CODE.equals(row.getCode()) && !DEFAULT_CODE.equals(code)) {
            throw BizException.of("BAD_REQUEST", "灯具词典的编码不能改");
        }
        row.setName(name);
        row.setCode(code);
        row.setSortNo(req.getSortNo() == null ? 0 : req.getSortNo());
        row.setEnabled(req.getEnabled() == null ? 1 : req.getEnabled());
        if (row.getId() == null) {
            packMapper.insert(row);
            ensureOtherAspect(row.getId());
        } else {
            if (DEFAULT_CODE.equals(row.getCode()) && (row.getEnabled() == null || row.getEnabled() != 1)) {
                throw BizException.of("BAD_REQUEST", "灯具词典不能停用");
            }
            packMapper.updateById(row);
        }
        auditService.record("dict.pack.save", "aspect_dict_pack", row.getName());
        return row;
    }

    private void ensureOtherAspect(Long packId) {
        Long count = aspectDictMapper.selectCount(new LambdaQueryWrapper<AspectDict>()
                .eq(AspectDict::getPackId, packId)
                .eq(AspectDict::getName, "其它"));
        if (count != null && count > 0) {
            return;
        }
        AspectDict other = new AspectDict();
        other.setPackId(packId);
        other.setName("其它");
        other.setKeywords("");
        other.setSortNo(99);
        other.setEnabled(1);
        aspectDictMapper.insert(other);
    }

    private List<AspectDictPackView> toViews(List<AspectDictPack> rows) {
        List<AspectDictPackView> out = new ArrayList<>();
        for (AspectDictPack row : rows) {
            long aspects = aspectDictMapper.selectCount(new LambdaQueryWrapper<AspectDict>()
                    .eq(AspectDict::getPackId, row.getId()));
            out.add(AspectDictPackView.builder()
                    .id(row.getId())
                    .code(row.getCode())
                    .name(row.getName())
                    .sortNo(row.getSortNo())
                    .enabled(row.getEnabled())
                    .aspectCount(aspects == 0 ? 0 : aspects)
                    .build());
        }
        return out;
    }
}
