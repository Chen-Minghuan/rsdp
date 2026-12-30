package com.rsdp.service.product;

import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.KnowledgeProductTypeService;
import com.rsdp.service.dictionary.SixDimSelectionService;
import com.rsdp.service.pricing.PricingService;
import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.dto.request.ProductUpdateRequest;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuStyleMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.util.ManualOverrideFields;
import com.rsdp.util.SixDimTags;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 商品编辑与识别结果回写，维护人工编辑标记和分类关联。 */
@Component
@RequiredArgsConstructor
final class ProductEditor {

    private final RspuMapper rspuMapper;
    private final RspuStyleMapper rspuStyleMapper;
    private final AuditLogService auditLogService;
    private final RspuAssociationHelper associationHelper;
    private final DictService dictService;
    private final SixDimSelectionService sixDimSelectionService;
    private final KnowledgeProductTypeService knowledgeProductTypeService;
    private final DataScopeHelper dataScopeHelper;
    private final ProductSnapshots productSnapshots;
    private final ProductAiEdits aiEdits;

    /**
     * 合法六维维度键（与 {@link SixDimSchemaService} 的 DIM_ORDER 一致；
     * 六维修正 PATCH 的 dimKey 白名单校验用）。
     */
    private static final Set<String> SIX_DIM_KEYS = Set.of("A", "B", "C", "D", "E", "F");

    /**
     * 查询产品的风格字典码列表（主风格在前）。
     *
     * <p>无关联记录的老数据回退为 positioningLabel 单值。</p>
     */
    List<String> listStyleCodes(String rspuId, String positioningLabel) {
        List<RspuStyle> styles = rspuStyleMapper.selectList(new QueryWrapper<RspuStyle>()
            .eq("rspu_id", rspuId).orderByDesc("is_primary"));
        if (styles.isEmpty()) {
            return StringUtils.hasText(positioningLabel) ? List.of(positioningLabel) : List.of();
        }
        return styles.stream().map(RspuStyle::getStyleCode).toList();
    }

    String updateProduct(String rspuId, ProductUpdateRequest request) {
        return updateProduct(rspuId, request, false, false, false, false);
    }

    String applyRecognition(String id, ProductUpdateRequest request, boolean automatic) {
        return updateProduct(id, request, true, false, automatic, true);
    }

    String updateSingleProduct(String rspuId, ProductUpdateRequest request, boolean clearWarranty) {
        return updateProduct(rspuId, request, true, clearWarranty, false, false);
    }

    String updateProduct(String rspuId, ProductUpdateRequest request, boolean single, boolean clearWarranty, boolean automatic, boolean recognition) {
        RspuMaster rspu = rspuMapper.selectForUpdate(rspuId);
        if (rspu == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }

        // INTEG-001：元数据/上下架谁录入谁负责（owner 归属判定），取代原 RSKU 报价归属口径
        dataScopeHelper.assertCanManageRspu(rspu);

        if (request.getExpectedUpdatedAt() != null && !Objects.equals(request.getExpectedUpdatedAt(), rspu.getUpdatedAt())) {
            throw new BusinessException("商品已被修改，请重新加载最新资料后再保存");
        }
        RspuMaster oldSnapshot = ProductSnapshots.snapshot(rspu);
        String oldPositioningLabel = rspu.getPositioningLabel();
        String oldSceneTagsJson = rspu.getSceneTags();

        List<String> styleCodes = null;
        if (request.getStyleCodes() != null && !request.getStyleCodes().isEmpty()) {
            // 多风格：首值为主风格写 positioning_label，全量重写 rspu_style
            styleCodes = normalizeCodes(request.getStyleCodes());
            validateDictCodes("style", styleCodes);
            rspu.setPositioningLabel(styleCodes.get(0));
        }
        String styleCode = null;
        if (styleCodes == null && StringUtils.hasText(request.getPositioningLabel())) {
            styleCode = request.getPositioningLabel().trim().toUpperCase();
            boolean grade = single && "OF".equals(rspu.getCategoryCode()) && dictService.listByType("grade").stream()
                .anyMatch(d -> d.getDictCode().equalsIgnoreCase(request.getPositioningLabel()));
            if (!grade) validateDictCode("style", styleCode);
            rspu.setPositioningLabel(styleCode);
        }
        if (request.getColorPrimaryName() != null) {
            rspu.setColorPrimaryName(request.getColorPrimaryName().trim());
        }
        if (request.getProductName() != null) {
            rspu.setProductName(StringUtils.hasText(request.getProductName())
                ? request.getProductName().trim()
                : null);
        }
        if (request.getDescription() != null) {
            rspu.setDescription(StringUtils.hasText(request.getDescription())
                ? request.getDescription().trim()
                : null);
        }
        if (request.getColorPrimaryHsv() != null) {
            rspu.setColorPrimaryHsv(productSnapshots.writeJson(request.getColorPrimaryHsv()));
        }
        boolean materialUpdated = updateMaterials(rspu, request.getMaterialTags(), recognition);
        if (request.getFabricTags() != null) {
            List<String> fabricCodes = normalizeCodes(request.getFabricTags());
            validateDictCodes("fabric", fabricCodes);
            rspu.setFabricTags(productSnapshots.writeJson(fabricCodes));
        }
        List<String> sceneCodes = null;
        if (request.getSceneTags() != null) {
            sceneCodes = normalizeCodes(request.getSceneTags());
            validateDictCodes("scene", sceneCodes);
            rspu.setSceneTags(productSnapshots.writeJson(sceneCodes));
        }
        if (request.getProductTypeCode() != null) {
            rspu.setProductTypeCode(knowledgeProductTypeService.validateCode(rspu.getCategoryCode(), request.getProductTypeCode()));
            if (rspu.getProductTypeCode() == null && oldSnapshot.getProductTypeCode() != null) {
                rspuMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RspuMaster>()
                    .eq(RspuMaster::getRspuId, rspuId).set(RspuMaster::getProductTypeCode, null));
            }
        }
        if (request.getSixDimTags() != null && request.getSixDimTagChanges() != null) {
            throw new BusinessException("请提交六维全量值或维度变更之一");
        }
        boolean typeChanged = !java.util.Objects.equals(oldSnapshot.getProductTypeCode(), rspu.getProductTypeCode());
        boolean checkTags = request.getSixDimTags() != null || typeChanged || hasSixDimChanges(request);
        if (checkTags) {
            var tags = request.getSixDimTags() != null ? new LinkedHashMap<>(request.getSixDimTags())
                : SixDimTags.input(SixDimTags.parse(rspu.getSixDimTags()));
            if (request.getSixDimTagChanges() != null) {
                request.getSixDimTagChanges().forEach((key, values) -> {
                    if (values.isEmpty()) tags.remove(key);
                    else tags.put(key, values);
                });
            }
            var validated = sixDimSelectionService.validate(rspu, tags, typeChanged && rspu.getProductTypeCode() != null);
            if (request.getSixDimTags() != null || hasSixDimChanges(request)) {
                rspu.setSixDimTags(productSnapshots.writeJson(validated));
            }
        }
        if (request.getReferencePriceBand() != null) {
            rspu.setReferencePriceBand(request.getReferencePriceBand().trim());
        }
        if (request.getRetailPrice()!=null && PricingService.derived(rspu))
            throw new BusinessException("该商品按含税出厂价与系统倍率定价，请调整报价或倍率");
        if (request.getRetailPrice() != null) {
            if (!SecurityOperatorContext.isPlatformStaff()) {
                throw new com.rsdp.exception.ForbiddenException("销售价由平台维护");
            }
            rspu.setRetailPrice(request.getRetailPrice());
        }
        if (StringUtils.hasText(request.getProductLevel())) {
            String productLevel = request.getProductLevel().trim().toUpperCase();
            validateProductLevel(productLevel);
            rspu.setProductLevel(productLevel);
        }
        if (clearWarranty || request.getWarrantyYears() != null) {
            rspu.setWarrantyYears(request.getWarrantyYears());
        }
        if (request.getKeySpecs() != null) {
            rspu.setKeySpecs(productSnapshots.writeJson(request.getKeySpecs()));
        }
        if (StringUtils.hasText(request.getStatus())) {
            String status = request.getStatus().trim().toLowerCase();
            if (!"active".equals(status) && !"inactive".equals(status)) {
                throw new BusinessException("非法的销售状态: " + request.getStatus());
            }
            rspu.setStatus(status);
        }

        // v3.3 §34.1（P0-D）：人工编辑业务值时，同一事务为显式提交的字段写入
        // manual_override_fields 活跃标记（JSON Pointer 键）；Excel/AI/重试不得覆盖这些字段
        String operator = SecurityOperatorContext.currentUsername();
        String overrideFields = rspu.getManualOverrideFields();
        var edited = automatic ? new ArrayList<String>() : collectManuallyEditedPointers(request);
        if (!materialUpdated) edited.remove("/materialTags");
        if (!automatic && request.getSixDimTags() != null) {
            for (String axis : ProductAiEdits.changedAxes(oldSnapshot, rspu)) edited.add("/sixDimTags/" + axis);
        }
        if (clearWarranty) edited.add("/warrantyYears");
        for (String pointer : edited) {
            overrideFields = com.rsdp.util.ManualOverrideFields.markActive(
                overrideFields, pointer, operator, com.rsdp.util.ManualOverrideFields.SOURCE_PRODUCT_UI);
        }
        rspu.setManualOverrideFields(overrideFields);

        rspu.setUpdatedAt(LocalDateTime.now());
        if (single) {
            var delta = new RspuMaster();
            delta.setUpdatedAt(rspu.getUpdatedAt());
            delta.setManualOverrideFields(overrideFields);
            if (request.getColorPrimaryName()!=null) delta.setColorPrimaryName(rspu.getColorPrimaryName());
            if (request.getPositioningLabel()!=null || styleCodes!=null) delta.setPositioningLabel(rspu.getPositioningLabel());
            if (request.getProductLevel()!=null) delta.setProductLevel(rspu.getProductLevel());
            if (request.getProductTypeCode()!=null) delta.setProductTypeCode(rspu.getProductTypeCode());
            if (request.getSixDimTags()!=null || hasSixDimChanges(request)) delta.setSixDimTags(rspu.getSixDimTags());
            if (request.getWarrantyYears()!=null) delta.setWarrantyYears(rspu.getWarrantyYears());
            if (request.getSceneTags()!=null) delta.setSceneTags(rspu.getSceneTags());
            if (materialUpdated) delta.setMaterialTags(rspu.getMaterialTags());
            if (!Objects.equals(oldSnapshot.getDescription(), rspu.getDescription())) delta.setDescription(rspu.getDescription());
            if (request.getFabricTags()!=null) delta.setFabricTags(rspu.getFabricTags());
            var where = new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RspuMaster>()
                .eq(RspuMaster::getRspuId, rspuId);
            if (clearWarranty) where.set(RspuMaster::getWarrantyYears, null);
            if (request.getProductName()!=null) where.set(RspuMaster::getProductName,rspu.getProductName());
            rspuMapper.update(delta,where);
        } else {
            rspuMapper.updateById(rspu);
        }

        if (styleCodes != null) {
            updateStyles(rspuId, styleCodes);
        } else if (StringUtils.hasText(styleCode)
            && !styleCode.equals(oldPositioningLabel)) {
            if (single) {
                var styles = new ArrayList<>(listStyleCodes(rspuId, oldPositioningLabel));
                styles.remove(oldPositioningLabel);
                styles.remove(styleCode);
                if (dictService.listByType("style").stream().anyMatch(d -> d.getDictCode().equals(rspu.getPositioningLabel())))
                    styles.addFirst(styleCode);
                updateStyles(rspuId, styles);
            } else {
                updatePrimaryStyle(rspuId, styleCode);
            }
        }

        if (sceneCodes != null
            && !productSnapshots.writeJson(sceneCodes).equals(oldSceneTagsJson)) {
            updateScenes(rspuId, sceneCodes);
        }

        auditLogService.logUpdate("rspu_master", rspuId, oldSnapshot, rspu, SecurityOperatorContext.currentUsername());
        if (!recognition) aiEdits.record(oldSnapshot,rspu);
        return checkTags ? sixDimSelectionService.reviewWarning(rspu) : null;
    }

    /** 旧客户端会把未改的材质原文原样回传。真正修改标签时只接受有效字典码，并保留历史说明。 */
    private boolean updateMaterials(RspuMaster product, List<String> submitted, boolean recognition) {
        if (submitted == null) return false;
        var current = productSnapshots.materialTags(product);
        var dictionary = dictService.listByType("material");
        var next = ProductMaterials.read(submitted, dictionary);
        if (!next.unmatched().isEmpty()) {
            if (!recognition && current.equals(submitted)) return false;
            throw new BusinessException(dictErrorMessage("material", next.unmatched().getFirst()));
        }
        product.setDescription(ProductMaterials.read(current, dictionary).preserveIn(product.getDescription()));
        product.setMaterialTags(productSnapshots.writeJson(next.codes()));
        return true;
    }

    /**
     * 收集本次人工编辑显式提交的字段指针（v3.3 §34.1；仅请求中非 null 的字段）。
     */
    static List<String> collectManuallyEditedPointers(ProductUpdateRequest request) {
        List<String> pointers = new ArrayList<>();
        if ((request.getStyleCodes() != null && !request.getStyleCodes().isEmpty())
            || StringUtils.hasText(request.getPositioningLabel())) {
            pointers.add("/positioningLabel");
        }
        if (request.getColorPrimaryName() != null) {
            pointers.add("/colorPrimaryName");
        }
        if (request.getProductName() != null) {
            pointers.add("/productName");
        }
        if (request.getDescription() != null) {
            pointers.add("/description");
        }
        if (request.getColorPrimaryHsv() != null) {
            pointers.add("/colorPrimaryHsv");
        }
        if (request.getMaterialTags() != null) {
            pointers.add("/materialTags");
        }
        if (request.getFabricTags() != null) {
            pointers.add("/fabricTags");
        }
        if (request.getSceneTags() != null) {
            pointers.add("/sceneTags");
        }
        if (request.getProductTypeCode() != null) {
            pointers.add("/productTypeCode");
        }
        if (hasSixDimChanges(request)) {
            request.getSixDimTagChanges().keySet().forEach(axis -> pointers.add("/sixDimTags/" + axis));
        }
        if (request.getReferencePriceBand() != null) {
            pointers.add("/referencePriceBand");
        }
        if (request.getRetailPrice() != null) {
            pointers.add("/retailPrice");
        }
        if (StringUtils.hasText(request.getProductLevel())) {
            pointers.add("/productLevel");
        }
        if (request.getWarrantyYears() != null) {
            pointers.add("/warrantyYears");
        }
        if (request.getKeySpecs() != null) {
            pointers.add("/keySpecs");
        }
        if (StringUtils.hasText(request.getStatus())) {
            pointers.add("/status");
        }
        return pointers;
    }

    private static boolean hasSixDimChanges(ProductUpdateRequest request) {
        return request.getSixDimTagChanges() != null && !request.getSixDimTagChanges().isEmpty();
    }

    String updateSixDimTag(String rspuId, String dimKey, List<String> values) {
        String key = dimKey == null ? "" : dimKey.trim().toUpperCase(java.util.Locale.ROOT);
        if (!SIX_DIM_KEYS.contains(key)) {
            throw new BusinessException("非法的六维维度键: " + dimKey);
        }
        var change = new ProductUpdateRequest();
        change.setSixDimTagChanges(Map.of(key, SixDimTags.inputValues(values)));
        return updateProduct(rspuId, change);
    }

    private void updatePrimaryStyle(String rspuId, String styleCode) {
        RspuStyle style = new RspuStyle();
        style.setRspuId(rspuId);
        style.setDictType("style");
        style.setStyleCode(styleCode);
        style.setIsPrimary(true);
        style.setCreatedAt(LocalDateTime.now());
        associationHelper.replaceStyles(rspuId, List.of(style), null, false);
    }

    /**
     * 全量重写产品风格关联：第一个为主风格，其余为辅风格（自动去重）。
     *
     * @param rspuId     RSPU ID
     * @param styleCodes 风格字典码列表（非空，首值主风格）
     */
    private void updateStyles(String rspuId, List<String> styleCodes) {
        List<RspuStyle> newRows = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        boolean first = true;
        for (String code : styleCodes) {
            if (!StringUtils.hasText(code) || !seen.add(code)) {
                continue;
            }
            RspuStyle style = new RspuStyle();
            style.setRspuId(rspuId);
            style.setDictType("style");
            style.setStyleCode(code);
            style.setIsPrimary(first);
            style.setCreatedAt(LocalDateTime.now());
            newRows.add(style);
            first = false;
        }
        associationHelper.replaceStyles(rspuId, newRows, null, false);
    }

    private void updateScenes(String rspuId, List<String> sceneCodes) {
        List<RspuScene> newRows = new ArrayList<>();
        if (sceneCodes != null) {
            for (String code : sceneCodes) {
                if (!StringUtils.hasText(code)) {
                    continue;
                }
                RspuScene scene = new RspuScene();
                scene.setRspuId(rspuId);
                scene.setDictType("scene");
                scene.setSceneCode(code.trim());
                scene.setCreatedAt(LocalDateTime.now());
                newRows.add(scene);
            }
        }
        associationHelper.replaceScenes(rspuId, newRows, null, false);
    }

    private void validateProductLevel(String level) {
        validateDictCode("factory_level", level);
    }

    private void validateDictCode(String dictType, String dictCode) {
        boolean exists = dictService.listByType(dictType).stream()
            .anyMatch(d -> dictCode.equals(d.getDictCode()));
        if (!exists) {
            throw new BusinessException(dictErrorMessage(dictType, dictCode));
        }
    }

    private void validateDictCodes(String dictType, List<String> dictCodes) {
        if (dictCodes == null || dictCodes.isEmpty()) {
            return;
        }
        List<String> validCodes = dictService.listByType(dictType).stream()
            .map(CategoryDict::getDictCode)
            .toList();
        for (String code : dictCodes) {
            if (!StringUtils.hasText(code)) {
                continue;
            }
            if (!validCodes.contains(code.trim())) {
                throw new BusinessException(dictErrorMessage(dictType, code.trim()));
            }
        }
    }

    private static List<String> normalizeCodes(List<String> codes) {
        if (codes == null) {
            return List.of();
        }
        return codes.stream()
            .filter(StringUtils::hasText)
            .map(String::trim)
            .map(String::toUpperCase)
            .toList();
    }

    private static String dictErrorMessage(String dictType, String dictCode) {
        return switch (dictType) {
            case "style" -> "风格不存在: " + dictCode;
            case "scene" -> "场景标签不存在: " + dictCode;
            case "material" -> "材质标签不存在: " + dictCode;
            case "factory_level" -> "产品等级不存在: " + dictCode;
            case "category" -> "品类不存在: " + dictCode;
            default -> "字典项不存在: " + dictType + "=" + dictCode;
        };
    }
}
