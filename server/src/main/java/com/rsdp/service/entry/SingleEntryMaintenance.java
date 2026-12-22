package com.rsdp.service.entry;

import com.rsdp.service.system.AuditLogService;

import com.rsdp.dto.request.SingleEntry;
import com.rsdp.dto.request.SingleEntry.*;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.Permissions;
import com.rsdp.security.datascope.DataScopeHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

import static com.rsdp.security.SecurityOperatorContext.*;

@Service
@RequiredArgsConstructor
class SingleEntryMaintenance {
    private final JdbcTemplate db;
    private final DataScopeHelper scope;
    private final EntryComposition composition;
    private final AuditLogService audit;

    private static void require(boolean ok,String message) {
        if (!ok) throw new BusinessException(message);
    }

    List<Assembly> read(String variant) {
        if (!hasAuthority(Permissions.RSKU_READ)) return List.of();
        var result=new ArrayList<Assembly>();
        for (var row:db.queryForList("SELECT * FROM supply_bundle WHERE variant_id=? ORDER BY bundle_id",variant)) {
            var id=(UUID)row.get("bundle_id");
            String factory=(String)row.get("factory_code");
            if (!scope.canAccessRskuFactory(factory) || !scope.canViewFactoryPrice(factory)) continue;
            var parts=db.query("SELECT rsku_id,quantity FROM supply_bundle_item WHERE bundle_id=? ORDER BY position",
                (r,i)->new Part(r.getString(1),r.getInt(2)),id);
            result.add(new Assembly(id,factory,(String)row.get("rsku_id"),parts));
        }
        return result;
    }

    boolean referenced(String target) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT FROM design_order_item WHERE rspu_id=?)
                OR EXISTS(SELECT FROM scheme_item WHERE rspu_id=?)
                OR EXISTS(SELECT FROM scheme_candidate WHERE rspu_id=?)
                OR EXISTS(SELECT FROM agent_quote WHERE strpos(items::text,?)>0)
            """,Boolean.class,target,target,target,target));
    }

    private void checkState(String target,Variant v,Variant old,SingleEntry form) {
        if (v.status()==null || Objects.equals(v.status(),old.status())) return;
        require(Set.of("active","inactive","delete").contains(v.status()),"规格状态无效");
        if ("active".equals(v.status())) return;
        boolean remove="delete".equals(v.status());
        if (remove && !hasAuthority(Permissions.PRODUCT_DELETE)) throw new BusinessException(403,"无删除权限");
        require(form.variants().stream().anyMatch(x->"active".equals(x.status()) || x.id().startsWith("new-")),
            "至少保留一个启用规格");
        require(!referenced(target),"商品已有方案、订单或报价快照，不能停用或删除规格");
        require(v.quotes().isEmpty() && !Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT FROM rsku_supply WHERE variant_id=?)
                OR EXISTS(SELECT FROM supply_bundle WHERE variant_id=?)
                OR EXISTS(SELECT FROM supply_bundle_item WHERE variant_id=?)
            """,Boolean.class,v.id(),v.id(),v.id())),"规格有关联供应或组合，请保留原规格");
        if (remove) require(form.pictures().stream().noneMatch(p->p.targets().contains(v.id()))
                && !Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT FROM product_image_binding WHERE variant_id=?) OR EXISTS(SELECT FROM image_assets WHERE variant_id=? AND deleted_at IS NULL)",
                Boolean.class,v.id(),v.id())),"请先独立核对并解除规格图片绑定");
    }

    void validate(String target,SingleEntry form,Map<String,Variant> previous,Map<String,Quote> quotes,
                  Map<String,Variant> owners) {
        for (var v:form.variants()) {
            Variant old=previous.get(v.id());
            if (old==null) {
                require((v.status()==null || "active".equals(v.status())) && v.bundles().isEmpty(),"新规格不能携带历史状态或组合");
                continue;
            }
            checkState(target,v,old,form);
            if (!"active".equals(Objects.requireNonNullElse(v.status(),Objects.toString(old.status(),"active"))))
                require(v.quotes().equals(old.quotes()),"请启用规格后再调整供应");
            require(v.bundles().size()==old.bundles().size(),"请保留既有组合");
            for (int i=0;i<v.bundles().size();i++) {
                var a=v.bundles().get(i);
                var b=old.bundles().get(i);
                if (b.equals(a)) continue;
                require(b.id().equals(a.id()) && b.factory().equals(a.factory()) && Objects.equals(b.supply(),a.supply()),
                    "不能修改既有组合归属");
                if (!hasAuthority(Permissions.RSKU_UPDATE) || !scope.canAccessRskuFactory(a.factory())
                        || !scope.canViewFactoryPrice(a.factory())) throw new BusinessException(403,"无权修改此组合");
                require("bundle".equals(v.kind()) && !"inactive".equals(v.status()),"请核对组合状态");
                require(!referenced(target),"已有方案、订单或报价快照，请复制规格建立新组合");
                require(b.parts().stream().allMatch(p->quotes.containsKey(p.quote())),"跨款引用组合请在原流程核对");
                require(a.supply()!=null || !a.parts().isEmpty(),"按模块计价的组合必须保留明细");
                var selected=new HashSet<String>();
                for (var p:a.parts()) {
                    var q=quotes.get(p.quote());
                    require(q!=null && selected.add(q.id()) && "module".equals(owners.get(q.id()).kind())
                        && a.factory().equals(q.factory()) && p.quantity()>0 && p.quantity()<=999,"请核对同厂模块和数量，禁止跨厂混拼");
                    if (!q.id().startsWith("new-")) composition.verifiedSupply(owners.get(q.id()).id(),q.id(),a.factory(),"module");
                }
            }
        }
    }

    void apply(Variant v,Variant old,Map<String,String> module,Map<String,String> sku) {
        for (int i=0;i<v.bundles().size();i++) {
            var a=v.bundles().get(i);
            var before=old.bundles().get(i);
            if (a.equals(before)) continue;
            if (a.supply()!=null) composition.verifiedSupply(v.id(),a.supply(),a.factory(),"bundle");
            require(db.update("UPDATE supply_bundle SET version=version+1 WHERE bundle_id=? AND factory_code=? AND variant_id=?",
                a.id(),a.factory(),v.id())==1,"组合已变化");
            db.update("DELETE FROM supply_bundle_item WHERE bundle_id=?",a.id());
            int position=0;
            for (var p:a.parts()) {
                String variant=module.get(p.quote());
                String supply=composition.verifiedSupply(variant,sku.get(p.quote()),a.factory(),"module");
                db.update("INSERT INTO supply_bundle_item(bundle_id,factory_code,position,variant_id,rsku_id,quantity) VALUES(?,?,?,?,?,?)",
                    a.id(),a.factory(),++position,variant,supply,p.quantity());
            }
            audit.logUpdate("supply_bundle",a.id().toString(),before,a,currentUsername());
        }
    }
}
