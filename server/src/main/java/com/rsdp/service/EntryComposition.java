package com.rsdp.service;

import com.rsdp.dto.request.EntryTaskRequest.Specification;
import com.rsdp.exception.BusinessException;
import com.rsdp.service.ExcelAiImportService.EntryLine;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** 组合仅接受本次同款已确认的模块。行号只在组内解析，工厂和供应从正式记录核对。 */
@Service
@RequiredArgsConstructor
class EntryComposition {
    private final JdbcTemplate db;

    static void validate(Map<Integer,Specification> rows) {
        for (var item : rows.entrySet()) {
            Specification s = item.getValue();
            if (!Set.of("single","module","bundle").contains(s.kind()))
                throw new BusinessException("未知规格类型");
            if (s.structure()!=null && s.structure().length()>96 || s.direction()!=null && s.direction().length()>48)
                throw new BusinessException("结构或方向说明过长");
            if (!"single".equals(s.kind()) && (s.structure()==null || s.structure().isBlank()))
                throw new BusinessException("第 "+item.getKey()+" 行请明确模块类型或整套构型");
            if (s.components()==null || s.components().isEmpty()) continue;
            if (!"bundle".equals(s.kind())) throw new BusinessException("仅整套规格可以选择组成模块");
            Set<Integer> used = new HashSet<>();
            for (var part : s.components()) {
                if (part==null || !used.add(part.row()) || !rows.containsKey(part.row())
                        || !"module".equals(rows.get(part.row()).kind()))
                    throw new BusinessException("整套明细只允许选择本款本厂参与提交的模块，重复模块请填写数量");
                if (part.quantity()<1 || part.quantity()>999) throw new BusinessException("模块数量须为 1–999");
            }
        }
    }

    void save(String factory, Map<Integer,Specification> specs, List<EntryLine> lines) {
        for (EntryLine line : lines) {
            var spec = specs.get(line.row());
            if (!"bundle".equals(spec.kind())) continue;
            boolean whole = !line.supplies().isEmpty();
            if (!whole && (spec.components()==null || spec.components().isEmpty()))
                throw new BusinessException("整套需要独立报价或已确认的同厂模块明细");
            if (line.variants().size()!=1 || line.supplies().size()>1)
                throw new BusinessException("整套行包含多个规格或供应，请拆行核对报价");
            UUID id = UUID.randomUUID();
            String supply = whole ? verifiedSupply(line,factory,"bundle") : null;
            db.update("""
                INSERT INTO supply_bundle(bundle_id,factory_code,variant_id,rsku_id,pricing_mode)
                VALUES(?,?,?,?,?)
                """,id,factory,line.variants().getFirst(),supply,whole ? "whole" : "components");
            if (spec.components()==null) continue;
            int position=0;
            for (var part : spec.components()) {
                var module = lines.stream().filter(l -> l.row()==part.row()).findFirst()
                    .orElseThrow(() -> new BusinessException("缺少已确认的模块"));
                String moduleSupply = verifiedSupply(module,factory,"module");
                db.update("""
                    INSERT INTO supply_bundle_item(bundle_id,factory_code,position,variant_id,rsku_id,quantity)
                    VALUES(?,?,?,?,?,?)
                    """,id,factory,++position,module.variants().getFirst(),moduleSupply,part.quantity());
            }
        }
    }

    private String verifiedSupply(EntryLine line,String factory,String kind) {
        if (line.supplies().size()!=1 || line.variants().size()!=1)
            throw new BusinessException("第 "+line.row()+" 行需明确唯一的本厂供应与规格");
        String id = line.supplies().getFirst();
        var found = db.queryForList("""
            SELECT s.rsku_id FROM rsku_supply s JOIN rspu_variant v ON v.variant_id=s.variant_id
            WHERE s.rsku_id=? AND s.factory_code=? AND s.variant_id=? AND s.deleted_at IS NULL
            AND v.deleted_at IS NULL AND v.variant_kind=? AND v.status='active' AND s.status='active'
            AND s.factory_price IS NOT NULL FOR SHARE OF s,v
            """,String.class,id,factory,line.variants().getFirst(),kind);
        if (found.isEmpty()) throw new BusinessException("第 "+line.row()+" 行供应不属于本厂或不可售");
        return id;
    }
}
