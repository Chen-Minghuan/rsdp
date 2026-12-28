package com.rsdp.service.entry;

import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.security.Permissions;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.factory.SupplierIdentityResolutionService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.*;

/** 只对已授权的本人任务返回防重定位信息。商品权限不足时不返回目标标识、品名或状态。 */
@Component
@RequiredArgsConstructor
class EntryHistory {
    private final JdbcTemplate db;
    private final DataScopeHelper access;
    private final SupplierIdentityResolutionService identities;
    private final ProductEntryLedger ledger;
    private final EntryBook books;

    record Conflict(UUID draft,int row,String kind,String state,String target,String code,String name,boolean restore) {}
    private record Hit(UUID draft,int row,String kind,String target) {}

    List<Conflict> lookup(ExcelImportBatch batch,EntryTaskRequest form,List<ProductEntryLedger.Draft> drafts) {
        var blocked=drafts.stream().filter(d -> "blocked".equals(d.state()) && d.note()!=null
            && (d.note().contains("本厂型号已存在") || d.note().contains("核对历史记录"))).toList();
        if (blocked.isEmpty()) return List.of();
        var prior=form.book()==null ? Map.<Integer,String>of() : books.historyTargets(batch);
        var hits=new LinkedHashSet<Hit>();
        var models=new LinkedHashMap<Integer,String>();
        var mapping=ExcelHeaderMapping.sanitizeMapping(form.settings().getMapping());
        var skip=form.settings().getSkipRows();
        db.query("SELECT payload_cipher FROM product_entry_draft WHERE task_id=? AND draft_id=ANY(?)",
            (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                var input=ledger.open(rs.getString(1),ExcelAiImportService.EntryRows.class);
                for (var data:input.values()) {
                    int number=ExcelRowRules.resolveDisplayRowIndex(data,-1);
                    String code=ExcelRowFields.resolveRowExternalCode(data,mapping);
                    if (number>0 && code!=null && !code.isBlank()) models.put(number,code.strip());
                }
            },batch.getBatchId(),blocked.stream().map(ProductEntryLedger.Draft::id).toArray(UUID[]::new));
        var existing=identities.resolveBatch(batch.getFactoryCode(),null,models.values());
        for (var draft:blocked) for (int n:draft.rows()) {
            if (skip!=null && skip.contains(n)) continue;
            int source=n;
            if (n<0 && form.book()!=null && form.book().rows().containsKey(n)) source=form.book().rows().get(n).sourceRow();
            if (prior.containsKey(source)) hits.add(new Hit(draft.id(),source,"source",prior.get(source)));
            if (models.containsKey(n) && existing.containsKey(models.get(n)) && draft.note().contains("本厂型号已存在"))
                hits.add(new Hit(draft.id(),n,"model",existing.get(models.get(n)).getRspuId()));
        }
        var targets=new HashMap<String,Map<String,Object>>();
        if (!hits.isEmpty() && SecurityOperatorContext.hasAuthority(Permissions.PRODUCT_READ)) {
            for (var row:db.queryForList("""
                SELECT rspu_id, rspu_code, product_name, deleted_at IS NOT NULL AS recycled
                FROM rspu_master WHERE rspu_id=ANY(?)
                """,(Object)hits.stream().map(Hit::target).distinct().toArray(String[]::new))) {
                String id=(String)row.get("rspu_id");
                if (access.canAccessRspu(id)) targets.put(id,row);
            }
        }
        return hits.stream().map(hit -> {
            var product=targets.get(hit.target());
            if (product==null) return new Conflict(hit.draft(),hit.row(),hit.kind(),"unavailable",null,null,null,false);
            boolean recycled=Boolean.TRUE.equals(product.get("recycled"));
            return new Conflict(hit.draft(),hit.row(),hit.kind(),recycled?"recycled":"active",hit.target(),
                (String)product.get("rspu_code"),(String)product.get("product_name"),
                recycled && SecurityOperatorContext.hasAuthority(Permissions.PRODUCT_DELETE));
        }).toList();
    }
}
