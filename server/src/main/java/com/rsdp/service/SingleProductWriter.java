package com.rsdp.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.*;
import com.rsdp.dto.request.SingleEntry.*;
import com.rsdp.entity.*;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.*;
import com.rsdp.security.Permissions;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import static com.rsdp.security.SecurityOperatorContext.*;
import static org.springframework.util.StringUtils.hasText;

@Service
@RequiredArgsConstructor
class SingleProductWriter {
    private final RspuMapper masters;
    private final RspuVariantMapper variants;
    private final RskuSupplyMapper supplies;
    private final DataScopeHelper scope;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ProductService products;
    private final ProductQueryService query;
    private final RspuVariantService variantService;
    private final RskuService quotes;
    private final SingleEntryMedia media;
    private final AuditLogService audit;
    private final DictService dicts;
    private final EntryComposition composition;
    private final SingleEntryMaintenance maintenance;
    private final PricingService pricing;
    private final KnowledgeProductTypeService types;
    private final SixDimSelectionService sixDim;
    private final FactoryService factories;

    Map<String,java.math.BigDecimal> salePrices(SingleEntry form,boolean derived) {
        if (!derived || !isPlatformStaff()) return Map.of();
        var prices=new LinkedHashMap<String,java.math.BigDecimal>();
        for (var v:form.variants()) for (var q:v.quotes()) {
            if (q.price()==null || q.locked()) continue;
            var product=new RspuMaster();
            product.setCategoryCode(form.categoryCode());
            product.setDerivedPricing(true);
            var supply=new RskuSupply();
            if (q.id().startsWith("new-")) {
                supply.setTaxIncluded(true);
                supply.setStatus("active");
                supply.setCurrencyCode("CNY");
            } else {
                var current=supplies.selectById(q.id());
                if (current==null) throw new BusinessException(409,"报价已变化");
                supply.setTaxIncluded(current.getTaxIncluded());
                supply.setStatus(current.getStatus());
                supply.setCurrencyCode(current.getCurrencyCode());
                supply.setEffectiveFrom(current.getEffectiveFrom());
                supply.setEffectiveTo(current.getEffectiveTo());
            }
            supply.setFactoryPrice(q.price());
            var sale=pricing.resolveSalePrice(product,supply);
            if (sale!=null) prices.put(q.id(),sale);
        }
        return prices;
    }

    record Result(String target, Map<String,String> variants) {}

    private static void require(boolean ok,String message) {
        if (!ok) throw new BusinessException(message);
    }

    void authorize(String target,String factory) {
        checkOwner(masters.selectForUpdate(target),factory);
    }

    void readable(String target,String factory) {
        checkOwner(masters.selectById(target),factory);
    }

    private void checkOwner(RspuMaster p,String factory) {
        if (p==null) throw new BusinessException(404,"商品不存在");
        scope.assertCanManageRspu(p);
        if (!isPlatformStaff() && !Objects.equals(factory,p.getOwnerFactoryCode()))
            throw new BusinessException(403,"工厂与商品归属不一致");
    }

    // 父行先加锁，再按固定顺序锁子行。图片和报价可能由旧入口独立更新，不能只看主档时间。
    String version(String id) {
        var stamp=new StringBuilder(id);
        for (String table:List.of("rspu_master","rspu_variant","rsku_supply","image_assets","product_image_binding")) {
            var rows=db.queryForList("SELECT xmin::text AS tx,ctid::text AS row FROM "+table+
                " WHERE rspu_id=? ORDER BY ctid FOR UPDATE",id);
            stamp.append('|').append(rows);
        }
        for (String sql:List.of(
            "supply_bundle WHERE variant_id IN (SELECT variant_id FROM rspu_variant WHERE rspu_id=?)",
            "supply_bundle_item WHERE bundle_id IN (SELECT bundle_id FROM supply_bundle JOIN rspu_variant USING(variant_id) WHERE rspu_id=?)"))
            stamp.append('|').append(db.queryForList("SELECT xmin::text AS tx,ctid::text AS row FROM "+sql+" ORDER BY ctid FOR UPDATE",id));
        return ContentHashes.sha256Hex(stamp.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private List<String> tags(String raw) {
        if (!hasText(raw)) return List.of();
        try { return Arrays.asList(json.readValue(raw,String[].class)); }
        catch (Exception ignored) { return List.of(); }
    }

    SingleEntryService.Original original(String target) {
        String version=version(target);
        var p=masters.selectById(target);
        var items=new ArrayList<Variant>();
        var rows=new QueryWrapper<RskuSupply>().eq("rspu_id",target).orderByAsc("rsku_id");
        scope.applyRskuScope(rows);
        if (!isPlatformStaff()) rows.eq("factory_code",p.getOwnerFactoryCode());
        List<RskuSupply> visible=hasAuthority(Permissions.RSKU_READ) ? supplies.selectList(rows) : List.of();
        for (var v:variants.selectList(new QueryWrapper<RspuVariant>().eq("rspu_id",target).orderByAsc("variant_id"))) {
            var prices=visible.stream().filter(r->v.getVariantId().equals(r.getVariantId()) && scope.canViewFactoryPrice(r.getFactoryCode()))
                .map(r->new Quote(r.getRskuId(),r.getFactoryCode(),r.getSupplierMaterialGradeText(),r.getMaterialCode(),
                    r.getLeadTimeDays(),r.getMoq(),r.getFactoryPrice()==null?null:r.getFactoryPrice().stripTrailingZeros(),
                    !Boolean.TRUE.equals(r.getTaxIncluded()) || !"CNY".equals(r.getCurrencyCode()))).toList();
            var facts=readFacts(v.getPlanEvidence());
            items.add(new Variant(v.getVariantId(),v.getDisplayName(),v.getMaterialCode(),v.getColorCode(),v.getSizeCode(),
                facts.path("raw").asText(facts.path("dimensions").asText(hasText(v.getSizeText())?v.getSizeText():v.getDimensions())),
                facts.path("unit").asText("mm"),facts.path("source").asText(null),v.getVariantKind(),v.getStructureLabel(),
                v.getDirectionLabel(),facts.path("parameters").asText(null),prices,null,List.of(),v.getStatus(),
                "bundle".equals(v.getVariantKind())?maintenance.read(v.getVariantId()).stream()
                    .filter(a->isPlatformStaff() || Objects.equals(a.factory(),p.getOwnerFactoryCode())).toList():List.of()));
        }
        var form=new SingleEntry(p.getProductName(),p.getCategoryCode(),p.getPositioningLabel(),p.getProductLevel(),
            p.getColorPrimaryName(),p.getProductTypeCode(),new LinkedHashMap<>(SixDimTags.read(p.getSixDimTags())),
            tags(p.getMaterialTags()),tags(p.getFabricTags()),tags(p.getSceneTags()),p.getWarrantyYears(),items,
            media.original(target),ManualOverrideFields.activePointers(p.getManualOverrideFields()),false);
        return new SingleEntryService.Original(target,version,p.getStatus(),Boolean.TRUE.equals(p.getDerivedPricing()),form);
    }

    private com.fasterxml.jackson.databind.JsonNode readFacts(String text) {
        try {
            var all=json.readTree(text);
            if (all!=null && all.isArray() && !all.isEmpty()) return all.get(all.size()-1);
        } catch (Exception ignored) { /* 旧规格可能没有绘图证据。 */ }
        return json.createObjectNode();
    }

    void checkScope(SingleEntry f,String factory,SingleEntry original) {
        require(f!=null && f.variants()!=null && f.pictures()!=null,"表单不完整");
        for (var v:f.variants()) {
            require(v!=null && v.quotes()!=null && v.parts()!=null,"规格资料不完整");
            for (var a:v.bundles()) {
                require(a!=null && a.parts()!=null && a.parts().stream().noneMatch(Objects::isNull),"请核对组合明细");
                if (!hasAuthority(Permissions.RSKU_READ) || !scope.canAccessRskuFactory(a.factory())
                        || !scope.canViewFactoryPrice(a.factory()) || !isPlatformStaff() && !Objects.equals(factory,a.factory()))
                    throw new BusinessException(403,"组合工厂未授权");
            }
            require(v.parts().stream().noneMatch(Objects::isNull),"请核对模块");
            for (var q:v.quotes()) {
                require(q!=null,"报价无效");
                if (hasText(q.factory()) && (!scope.canAccessRskuFactory(q.factory()) || !scope.canViewFactoryPrice(q.factory())
                    || !isPlatformStaff() && !Objects.equals(factory,q.factory())))
                    throw new BusinessException(403,"报价工厂未授权");
            }
        }
        if (f.pictures().stream().anyMatch(p->p==null || !hasText(p.id()) || p.role()==null || p.targets()==null))
            throw new BusinessException("图片资料不完整");
        if (original!=null && !hasAuthority(Permissions.RSKU_READ)
            && original.variants().stream().anyMatch(v->!v.quotes().isEmpty())) throw new BusinessException(403,"报价权限已变更");
    }

    private <T> Map<String,T> index(List<T> list,Function<T,String> key) {
        Map<String,T> result=new LinkedHashMap<>();
        for (T row:list) require(hasText(key.apply(row)) && result.put(key.apply(row),row)==null,"重复或空白的规格、报价标识");
        return result;
    }

    private Map<String,Variant> previous(SingleEntry base) {
        return base==null?Map.of():index(base.variants(),Variant::id);
    }

    private void dictionary(String type,String code) {
        require(hasText(code) && dicts.listByType(type).stream().anyMatch(d->code.equals(d.getDictCode())),"请核对字典 "+type+" 的选项");
    }

    private static boolean changed(Object a,Object b) { return !Objects.equals(a,b); }
    private static boolean priceChanged(Quote a,Quote b) {
        return a.price()==null ? b.price()!=null : b.price()==null || a.price().compareTo(b.price())!=0;
    }

    boolean unchanged(SingleEntry form,SingleEntry base) {
        if (base==null) return false;
        var ignored=List.of("protectedFields","vectorize");
        var a=json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(form);
        var b=json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(base);
        return a.without(ignored).equals(b.without(ignored));
    }

    void validate(SingleEntry f,SingleEntry base,String target) {
        require(f.materialTags()!=null && f.fabricTags()!=null && f.sceneTags()!=null && f.sixDimTags()!=null,
            "请保留标签字段，清空请提交空列表");
        if (base==null) dictionary("category",f.categoryCode());
        else require(!changed(f.categoryCode(),base.categoryCode()),"已有款式不可在此改品类");
        if (base==null || changed(f.positioningLabel(),base.positioningLabel())) {
            boolean grade="OF".equals(f.categoryCode()) && dicts.listByType("grade").stream()
                .anyMatch(d->d.getDictCode().equals(f.positioningLabel()));
            if (!grade) dictionary("style",f.positioningLabel());
        }
        if (base==null || changed(f.productLevel(),base.productLevel())) dictionary("factory_level",f.productLevel());
        require(f.warrantyYears()==null || f.warrantyYears()>=0,"请检查保修期");
        if (base==null || changed(f.productTypeCode(),base.productTypeCode()) || changed(f.sixDimTags(),base.sixDimTags())) {
            var draft=new RspuMaster();
            draft.setCategoryCode(f.categoryCode());
            if (hasText(f.productTypeCode())) draft.setProductTypeCode(types.validateCode(f.categoryCode(),f.productTypeCode()));
            sixDim.validate(draft,f.sixDimTags(),false);
        }
        var old=previous(base);
        var items=index(f.variants(),Variant::id);
        require(!items.isEmpty() && items.keySet().containsAll(old.keySet()),"至少保留一个规格，已有规格请显式选择停用或删除");
        var byQuote=new HashMap<String,Variant>();
        var all=index(f.variants().stream().flatMap(v->v.quotes().stream()).toList(),Quote::id);
        for (var v:f.variants()) {
            Variant before=old.get(v.id());
            require(before!=null || v.id().startsWith("new-"),"规格不属于当前商品");
            if (before==null || changed(before.name(),v.name())) require(hasText(v.name()),"请填写规格名称");
            if (hasText(v.sizeCode()) && (before==null || changed(before.sizeCode(),v.sizeCode()))) dictionary("size",v.sizeCode());
            if (before==null || changed(before.material(),v.material())) dictionary("material",v.material());
            if (hasText(v.color()) && (before==null || changed(before.color(),v.color()))) dictionary("color",v.color());
            if (before!=null) require(!changed(before.kind(),v.kind()) && v.parts().isEmpty() && v.assemblyFactory()==null,"请在对应的历史组合中调整明细");
            var prior=before==null?Map.<String,Quote>of():index(before.quotes(),Quote::id);
            require(index(v.quotes(),Quote::id).keySet().containsAll(prior.keySet()),"请保留历史报价");
            var configurations=new HashSet<List<String>>();
            for (var q:v.quotes()) {
                String configuration=SupplierConfigurationNormalizer.normalizeText(q.configuration());
                boolean unique=configurations.add(Arrays.asList(q.factory(),configuration));
                if (!prior.containsKey(q.id())) require(unique,"同一工厂的多条报价请填写不同的配置或供应条件");
                byQuote.put(q.id(),v);
                var prev=prior.get(q.id());
                if (prev==null) {
                    require(q.id().startsWith("new-") && hasAuthority(Permissions.RSKU_CREATE),"无新增报价权限或报价标识无效");
                    dictionary("material",q.material());
                    require(factories.getFactoryCapableLevels(q.factory()).contains(f.productLevel()),
                        "请选择具备本商品等级供应能力的工厂");
                    require(hasText(q.factory()) && (q.leadDays()==null || q.leadDays()>=0)
                        && (q.moq()==null || q.moq()>0),"请核对工厂、交期和起订量");
                } else {
                    require(prev.equals(new Quote(q.id(),q.factory(),q.configuration(),q.material(),q.leadDays(),q.moq(),
                        prev.price(),q.locked())),"已有供应只能修改含税出厂价");
                    if (!priceChanged(prev,q)) continue;
                    require(!prev.locked() && hasAuthority(Permissions.RSKU_UPDATE),"历史报价或权限不允许改价");
                }
                require(q.price()!=null && q.price().signum()>0 && q.price().stripTrailingZeros().scale()<=2,"含税出厂价必须为正，最多两位小数");
            }
        }
        for (var v:f.variants()) {
            if (!old.containsKey(v.id())) {
                require(v.kind()!=null && Set.of("single","module","bundle").contains(v.kind()),"请选择规格类型");
                require("single".equals(v.kind()) || hasText(v.structure()),"请补充模块或整套结构");
                require(!"bundle".equals(v.kind()) || !v.parts().isEmpty() || !v.quotes().isEmpty(),"整套需有报价或明细");
            }
            if (v.parts().isEmpty()) continue;
            require("bundle".equals(v.kind()) && hasText(v.assemblyFactory()),"请指定组合工厂");
            var selected=new HashSet<String>();
            for (var part:v.parts()) {
                var q=all.get(part.quote());
                require(q!=null && selected.add(q.id()) && "module".equals(byQuote.get(q.id()).kind())
                    && !"inactive".equals(byQuote.get(q.id()).status()) && v.assemblyFactory().equals(q.factory()) && part.quantity()>0 && part.quantity()<=999,"请核对同厂模块和数量，禁止跨厂混拼");
            }
        }
        maintenance.validate(target,f,old,all,byQuote);
    }

    private boolean resized(Variant v,Variant old) {
        return old==null || changed(v.size(),old.size()) || changed(v.unit(),old.unit());
    }

    private EntryDimensions dimensions(Variant v) {
        String raw=v.size();
        String unit=v.unit();
        require(unit!=null && Set.of("mm","cm","m").contains(unit),"请确认原始尺寸单位");
        if (hasText(raw) && raw.strip().startsWith("{")) {
            try {
                var obj=json.readTree(raw);
                unit=obj.path("unit").asText(unit);
                raw=List.of("w","d","h").stream().map(k->obj.path(k).asText("")).filter(s->!s.isBlank())
                    .collect(Collectors.joining("×"));
            } catch (Exception ex) { throw new BusinessException("请核对尺寸 JSON"); }
        }
        if (raw!=null && raw.matches("[0-9.,， ]+")) raw=raw.replaceAll("[,，]","×");
        var size=EntryDimensions.parse(raw,unit,null,false);
        for (var fact:size.facts()) if ("body".equals(fact.kind()))
            require(fact.widthMm()!=null && fact.widthMm()>0,"请核对 "+v.name()+" 的成品尺寸和单位");
        return size;
    }

    List<String> sizes(SingleEntry f,SingleEntry base,List<String> warnings) {
        var old=previous(base);
        var keys=new HashSet<String>();
        return f.variants().stream().map(v->{
            var size=resized(v,old.get(v.id()))?dimensions(v).products().getFirst():null;
            String label=size==null?v.size():size.sizeText();
            if (!old.containsKey(v.id())) {
                var key=new RspuVariant();
                key.setSizeCode(v.sizeCode());
                key.setSizeText(size==null?null:size.sizeText());
                key.setColorCode(v.color());
                key.setMaterialCode(v.material());
                key.setVariantKind(v.kind());
                key.setStructureLabel(v.structure());
                key.setDirectionLabel(v.direction());
                require(keys.add(VariantKeys.attrKey(key)),"规格重复，请检查 "+v.name()+" 的尺寸、材质、颜色及结构");
            }
            if (!hasText(label) || !hasText(v.structure()) || !hasText(v.direction()))
                warnings.add(v.name()+" · 绘图资料待补，暂未核实摆放范围");
            return v.name()+" · "+(hasText(label)?label:"尺寸待补");
        }).toList();
    }

    private String master(SingleEntry f, SingleEntry before,String id,String factory) {
        if (before==null) {
            var p=products.insertRspuForEntry(f.categoryCode(),f.positioningLabel(),f.colorPrimaryName(),f.materialTags(),
                f.fabricTags(),f.sceneTags(),f.sixDimTags(),f.productTypeCode(),f.productLevel(),f.warrantyYears(),null,
                f.productName(),null,factory,null,isPlatformStaff()?"ROOMVIP_MANUAL":"ROOMVIP_FACTORY",null);
            products.assignRspuCode(p);
            String marks="{}";
            for (String field:List.of("/positioningLabel","/productTypeCode","/colorPrimaryName","/sixDimTags")) {
                if (f.protectedFields()!=null && f.protectedFields().stream().anyMatch(k->field.equals(k)
                    || "/sixDimTags".equals(field) && k!=null && k.startsWith(field+"/")))
                    marks=ManualOverrideFields.markActive(marks,field,currentUsername(),ManualOverrideFields.SOURCE_PRODUCT_UI);
            }
            db.update("UPDATE rspu_master SET derived_pricing=true, manual_override_fields=?::jsonb WHERE rspu_id=?",marks,p.getRspuId());
            audit.logUpdate("rspu_master",p.getRspuId(),Map.of("derivedPricing",false),Map.of("derivedPricing",true),currentUsername());
            return p.getRspuId();
        }
        var patch=new ProductUpdateRequest();
        boolean dirty=false;
        if (changed(f.productName(),before.productName())) { patch.setProductName(Objects.toString(f.productName(),"")); dirty=true; }
        if (changed(f.colorPrimaryName(),before.colorPrimaryName())) { patch.setColorPrimaryName(Objects.toString(f.colorPrimaryName(),"")); dirty=true; }
        if (changed(f.positioningLabel(),before.positioningLabel())) { patch.setPositioningLabel(f.positioningLabel()); dirty=true; }
        if (changed(f.productLevel(),before.productLevel())) { patch.setProductLevel(f.productLevel()); dirty=true; }
        if (changed(f.productTypeCode(),before.productTypeCode())) { patch.setProductTypeCode(Objects.toString(f.productTypeCode(),"")); dirty=true; }
        if (changed(f.sixDimTags(),before.sixDimTags())) { patch.setSixDimTags(f.sixDimTags()); dirty=true; }
        if (changed(f.materialTags(),before.materialTags())) { patch.setMaterialTags(f.materialTags()); dirty=true; }
        if (changed(f.fabricTags(),before.fabricTags())) { patch.setFabricTags(f.fabricTags()); dirty=true; }
        if (changed(f.sceneTags(),before.sceneTags())) { patch.setSceneTags(f.sceneTags()); dirty=true; }
        if (changed(f.warrantyYears(),before.warrantyYears())) {
            require(f.warrantyYears()!=null,"请填写保修年限");
            patch.setWarrantyYears(f.warrantyYears()); dirty=true;
        }
        if (dirty) query.updateProduct(id,patch,true);
        return id;
    }

    private String variant(String id,String level,Variant v,Variant old,UUID draft) {
        var size=resized(v,old)?dimensions(v):null;
        var body=size==null?null:size.products().getFirst();
        String label=body==null?null:body.sizeText();
        String dim=body==null || body.dimensions()==null?null:json.valueToTree(body.dimensions()).toString();
        String key=v.id();
        var changes=new LinkedHashMap<String,Object>();
        if (old==null) {
            var create=new RspuVariantCreateRequest();
            create.setDisplayName(v.name());
            create.setVariantKind(v.kind());
            create.setStructureLabel(v.structure());
            create.setDirectionLabel(v.direction());
            create.setSizeCode(v.sizeCode());
            create.setSizeText(label);
            create.setDimensions(dim);
            create.setMaterialCode(v.material());
            create.setColorCode(v.color());
            create.setProductLevel(level);
            key=variantService.createVariantForEntry(id,create).getVariantId();
        } else {
            if (v.status()!=null && changed(v.status(),old.status())) {
                changes.put("status","delete".equals(v.status())?"inactive":v.status());
                if ("delete".equals(v.status())) changes.put("deleted_at",java.time.OffsetDateTime.now());
            }
            if (changed(v.name(),old.name())) changes.put("display_name",v.name().strip());
            if (changed(v.material(),old.material())) changes.put("material_code",v.material());
            if (changed(v.color(),old.color())) changes.put("color_code",v.color());
            if (changed(v.structure(),old.structure())) changes.put("structure_label",v.structure());
            if (changed(v.direction(),old.direction())) changes.put("direction_label",v.direction());
            if (changed(v.sizeCode(),old.sizeCode())) changes.put("size_code",v.sizeCode());
            if (size!=null) { changes.put("size_text",label); changes.put("dimensions",dim); }
        }
        if (size!=null || changes.containsKey("structure_label") || changes.containsKey("direction_label")
                || changed(v.source(),old.source()) || changed(v.parameters(),old.parameters())) {
            var evidence=json.createObjectNode().put("draft",draft.toString()).put("source",v.source()).put("raw",v.size())
                .put("unit",v.unit()).put("parameters",v.parameters()).put("operator",currentUserId())
                .put("structure",v.structure()).put("direction",v.direction());
            if (size!=null) evidence.set("measurements",json.valueToTree(size.facts()));
            changes.put("plan_evidence",evidence.toString());
        }
        if (!changes.isEmpty()) {
            var prior=variants.selectById(key);
            String marks=prior.getManualOverrideFields();
            var fields=new ArrayList<String>();
            for (String column:changes.keySet()) {
                fields.add(switch(column) {
                    case "dimensions" -> "dimensions=?::jsonb";
                    case "plan_evidence" -> "plan_evidence=coalesce(plan_evidence,'[]'::jsonb)||jsonb_build_array(?::jsonb)";
                    default -> column+"=?";
                });
                String pointer=com.baomidou.mybatisplus.core.toolkit.StringUtils.underlineToCamel(column);
                marks=ManualOverrideFields.markActive(marks,"/"+pointer,currentUsername(),ManualOverrideFields.SOURCE_PRODUCT_UI);
            }
            var args=new ArrayList<>(changes.values());
            args.add(marks); args.add(key); args.add(id);
            require(db.update("UPDATE rspu_variant SET "+String.join(",",fields)+
                ", manual_override_fields=?::jsonb,updated_at=now() WHERE variant_id=? AND rspu_id=?",args.toArray())==1,"规格已变化");
            audit.logUpdate("rspu_variant",key,prior,changes,currentUsername());
        }
        return key;
    }

    Result write(SingleEntryService.Task task,UUID draft) {
        var f=task.form();
        var base=task.original().form();
        var old=previous(base);
        String target=master(f,base,task.original().target(),task.factory());
        var ids=new HashMap<String,String>();
        var sku=new HashMap<String,String>();
        var module=new HashMap<String,String>();
        for (var v:f.variants()) {
            Variant before=old.get(v.id());
            String id=variant(target,f.productLevel(),v,before,draft);
            ids.put(v.id(),id);
            var prior=before==null?Map.<String,Quote>of():index(before.quotes(),Quote::id);
            for (var q:v.quotes()) {
                module.put(q.id(),id);
                if (prior.containsKey(q.id())) {
                    if (priceChanged(q,prior.get(q.id()))) quotes.updateRskuPrice(target,q.id(),q.price(),"单品编辑");
                    sku.put(q.id(),q.id());
                    continue;
                }
                var req=new RskuCreateRequest();
                req.setRspuId(target);
                req.setVariantId(id);
                req.setProductLevel(f.productLevel());
                req.setMaterialCode(q.material());
                req.setFactoryCode(q.factory());
                req.setTaxIncluded(true);
                req.setFactoryPrice(q.price());
                req.setLeadTimeDays(q.leadDays());
                req.setMoq(q.moq());
                req.setSupplierMaterialGradeText(q.configuration());
                req.setCurrencyCode("CNY");
                sku.put(q.id(),quotes.createRsku(req));
            }
        }
        for (var v:f.variants()) if ("bundle".equals(v.kind())) {
            maintenance.apply(v,old.get(v.id()),module,sku);
            boolean assembly=!v.parts().isEmpty();
            for (var q:v.quotes()) if (q.id().startsWith("new-")) {
                boolean include=assembly && q.factory().equals(v.assemblyFactory());
                bundle(v,q.factory(),ids.get(v.id()),List.of(sku.get(q.id())),include,module,sku);
            }
            if (assembly && v.quotes().stream().noneMatch(q->q.factory().equals(v.assemblyFactory())))
                bundle(v,v.assemblyFactory(),ids.get(v.id()),List.of(),true,module,sku);
        }
        return new Result(target,ids);
    }

    private void bundle(Variant v,String factory,String id,List<String> whole,boolean include,
                        Map<String,String> module,Map<String,String> sku) {
        var specs=new HashMap<Integer,EntryTaskRequest.Specification>();
        var lines=new ArrayList<ExcelAiImportService.EntryLine>();
        var parts=new ArrayList<EntryTaskRequest.Component>();
        if (include) for (Part part:v.parts()) {
            int row=lines.size()+1;
            parts.add(new EntryTaskRequest.Component(row,part.quantity()));
            specs.put(row,new EntryTaskRequest.Specification("模块",null,"mm","module",List.of(),false,"module",List.of(),Map.of()));
            lines.add(new ExcelAiImportService.EntryLine(row,List.of(module.get(part.quote())),List.of(sku.get(part.quote())),
                List.of(),null,List.of(),List.of(),Map.of(),null,null));
        }
        specs.put(0,new EntryTaskRequest.Specification(v.structure(),v.direction(),"mm","bundle",List.of(),false,"bundle",parts,Map.of()));
        lines.add(new ExcelAiImportService.EntryLine(0,List.of(id),whole,List.of(),null,List.of(),List.of(),Map.of(),null,null));
        EntryComposition.validate(specs);
        composition.save(factory,specs,lines);
    }
}
