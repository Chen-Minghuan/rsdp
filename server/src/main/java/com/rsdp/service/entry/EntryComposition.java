package com.rsdp.service.entry;

import com.rsdp.dto.request.EntryTaskRequest.Specification;
import com.rsdp.exception.BusinessException;
import com.rsdp.service.entry.ExcelAiImportService.EntryLine;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** 同款模块与同厂跨款套装共用供应约束，行号只在组内解析。 */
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
            Set<String> referenced = new HashSet<>();
            for (var part : s.components()) {
                if (part==null || part.quantity()<1 || part.quantity()>999) throw new BusinessException("明细数量须为 1–999");
                if (part.supply()!=null) {
                    if (part.row()!=0 || part.version()==null || !referenced.add(part.supply()))
                        throw new BusinessException("请选择有效的同厂单品，重复单品请填写数量");
                    continue;
                }
                if (!used.add(part.row()) || !rows.containsKey(part.row())
                        || !"module".equals(rows.get(part.row()).kind()))
                    throw new BusinessException("整套明细只允许选择本款本厂参与提交的模块，重复模块请填写数量");
            }
            if (!used.isEmpty() && !referenced.isEmpty()) throw new BusinessException("模块组合和独立商品套装请分别配置");
        }
    }

    static final String AVAILABLE="""
        SELECT s.rsku_id AS supply, s.variant_id AS variant,
          concat_ws(' · ',(SELECT string_agg(DISTINCT ref.source_product_code, ' / ' ORDER BY ref.source_product_code)
            FROM supplier_product_ref ref WHERE ref.rspu_id=s.rspu_id AND ref.factory_code=s.factory_code),
            p.product_name, v.display_name,s.supplier_material_grade_text,s.rsku_code) AS label,
          concat_ws('/',s.xmin::text,v.xmin::text,p.xmin::text) AS version
        FROM rsku_supply s JOIN rspu_variant v ON v.variant_id=s.variant_id AND s.rspu_id=v.rspu_id
        JOIN rspu_master p ON p.rspu_id=s.rspu_id
        WHERE s.factory_code=? AND s.status='active' AND v.status='active' AND p.status='active'
          AND s.deleted_at IS NULL AND v.deleted_at IS NULL AND p.deleted_at IS NULL
          AND s.factory_price IS NOT NULL AND v.variant_kind='single' AND s.currency_code='CNY'
          AND s.tax_included=true AND (s.effective_from IS NULL OR s.effective_from<=current_date)
          AND (s.effective_to IS NULL OR s.effective_to>=current_date)
        """;

    List<Map<String,Object>> search(String factory,String query) {
        String keyword="%"+Objects.toString(query,"").strip()+"%";
        return db.queryForList(AVAILABLE+"""
            AND (p.product_name ILIKE ? OR s.rsku_code ILIKE ? OR p.rspu_code ILIKE ? OR v.display_name ILIKE ?
                OR EXISTS (SELECT FROM supplier_product_ref ref WHERE ref.rspu_id=s.rspu_id
                    AND ref.factory_code=s.factory_code AND ref.source_product_code ILIKE ?))
            ORDER BY p.product_name, s.rsku_id LIMIT 50
            """,factory,keyword,keyword,keyword,keyword,keyword);
    }

    String referenceTarget(String factory, com.rsdp.dto.request.EntryTaskRequest.Component part) {
        if (part==null || part.supply()==null || part.version()==null || part.row()!=0 || part.quantity()!=1)
            throw new BusinessException("请确认唯一的本厂引用单品");
        String variant=reference(factory,part);
        return db.queryForObject("SELECT rspu_id FROM rspu_variant WHERE variant_id=?", String.class,variant);
    }

    private String reference(String factory,com.rsdp.dto.request.EntryTaskRequest.Component part) {
        var match=db.queryForList(AVAILABLE+" AND s.rsku_id=? FOR SHARE OF s,v,p",factory,part.supply());
        if (match.size()!=1 || !part.version().equals(match.getFirst().get("version")))
            throw new BusinessException("套装单品已变化、不可售或不属于本厂，请重新选择");
        return (String)match.getFirst().get("variant");
    }

    void verifyReferences(String factory,Map<Integer,Specification> specs) {
        for (var spec:specs.values()) {
            if (spec.components()==null) continue;
            for (var part:spec.components()) {
                if (part.supply()!=null) reference(factory,part);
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
            if (line.variants().size()==1 && line.supplies().size()>1 && (spec.components()==null || spec.components().isEmpty())) {
                for (String sku:line.supplies()) {
                    String supply=verifiedSupply(line.variants().getFirst(),sku,factory,"bundle");
                    db.update("INSERT INTO supply_bundle(bundle_id,factory_code,variant_id,rsku_id,pricing_mode) VALUES(?,?,?,?,'whole')",
                        UUID.randomUUID(),factory,line.variants().getFirst(),supply);
                }
                continue;
            }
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
                if (part.supply()!=null) {
                    String variant=reference(factory,part);
                    db.update("INSERT INTO supply_bundle_item(bundle_id,factory_code,position,variant_id,rsku_id,quantity) VALUES(?,?,?,?,?,?)",
                        id,factory,++position,variant,part.supply(),part.quantity());
                    continue;
                }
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
        return verifiedSupply(line.variants().getFirst(),line.supplies().getFirst(),factory,kind);
    }

    String verifiedSupply(String variant,String id,String factory,String kind) {
        var found = db.queryForList("""
            SELECT s.rsku_id FROM rsku_supply s JOIN rspu_variant v ON v.variant_id=s.variant_id
            WHERE s.rsku_id=? AND s.factory_code=? AND s.variant_id=? AND s.deleted_at IS NULL
            AND v.deleted_at IS NULL AND v.variant_kind=? AND v.status='active' AND s.status='active'
            AND s.rspu_id=v.rspu_id AND s.factory_price IS NOT NULL AND s.currency_code='CNY'
            AND s.tax_included=true AND (s.effective_from IS NULL OR s.effective_from<=current_date)
            AND (s.effective_to IS NULL OR s.effective_to>=current_date) FOR SHARE OF s,v
            """,String.class,id,factory,variant,kind);
        if (found.isEmpty()) throw new BusinessException("供应不属于本厂或不可售");
        return id;
    }
}
