package com.rsdp.service.entry;

import com.rsdp.service.product.RspuVariantService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.dto.request.RspuVariantCreateRequest;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.RspuVariant;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import com.rsdp.util.SizeSpecParser;
import com.rsdp.util.VariantKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 按尺寸和属性查找或新增变体，保持本次导入的变体缓存一致。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelVariantWriter {

    private final RspuVariantMapper rspuVariantMapper;
    private final RspuVariantService rspuVariantService;
    private final ObjectMapper objectMapper;

    String createVariantIfNeeded(String rspuId, ProductImportRow row,
                                         Map<String, List<CategoryDict>> dictCache,
                                         SizeSpecParser.SizeSpec spec, String defaultProductLevel,
                                         BatchImportCache importCache, boolean createdNewRspu) {
        boolean hasVariantInfo = spec != null
            || importCache.specification!=null && StringUtils.hasText(importCache.specification.structure())
            || StringUtils.hasText(row.getVariantDisplayName())
            || StringUtils.hasText(row.getSizeCode()) || StringUtils.hasText(row.getSizeText())
            || StringUtils.hasText(row.getColorCode()) || StringUtils.hasText(row.getColorText())
            || StringUtils.hasText(row.getMaterialCode()) || StringUtils.hasText(row.getMaterialText());

        if (!hasVariantInfo) {
            return null;
        }

        // 多尺寸展开时：尺寸以解析出的规格为准（行级尺寸码不参与，避免所有规格塌缩为同一变体）
        String sizeCode = spec != null ? null
            : (StringUtils.hasText(row.getSizeCode()) ? row.getSizeCode() : null);
        String sizeText = spec != null ? spec.sizeText() : row.getSizeText();

        String displayName;
        if (spec != null) {
            displayName = StringUtils.hasText(row.getVariantDisplayName())
                ? row.getVariantDisplayName().trim() + "-" + spec.sizeText()
                : spec.sizeText();
        } else {
            displayName = StringUtils.hasText(row.getVariantDisplayName())
                ? row.getVariantDisplayName().trim()
                : importCache.specification!=null && StringUtils.hasText(importCache.specification.structure())
                    ? importCache.specification.structure() : buildDefaultVariantName(row);
        }

        // 行内三码已在 prepareRow 阶段完成"别名→字典"解析与降级：码直接用，原文走 *_text
        RspuVariantCreateRequest request = new RspuVariantCreateRequest();
        importCache.applyStructure(request);
        request.setDisplayName(displayName);
        request.setSizeCode(sizeCode);
        request.setSizeText(sizeText);
        request.setDimensions(toDimensionsJson(spec));
        request.setColorCode(StringUtils.hasText(row.getColorCode()) ? row.getColorCode() : null);
        request.setColorText(row.getColorText());
        request.setMaterialCode(StringUtils.hasText(row.getMaterialCode()) ? row.getMaterialCode() : null);
        request.setMaterialText(row.getMaterialText());
        request.setReferencePriceBand(StringUtils.hasText(row.getReferencePriceBand())
            ? row.getReferencePriceBand().trim().toLowerCase()
            : null);
        request.setProductLevel(StringUtils.hasText(row.getProductLevel())
            ? ExcelRowValidation.normalizeDictCode(row.getProductLevel(), dictCache.get("factory_level"))
            : defaultProductLevel);
        request.setQuantity(row.getQuantity());

        // 重复/更新导入与组内重复属性：同"码或原文"组合的变体直接复用，
        // 不触发 uk_variant_attrs 唯一索引冲突导致整行失败（与价格列分支同语义）
        String existingVariantId = findExistingVariantId(rspuId, sizeCode, sizeText,
            request.getColorCode(), row.getColorText(), request.getMaterialCode(), row.getMaterialText(),
            importCache);
        if (existingVariantId != null) {
            return existingVariantId;
        }

        // 新建 RSPU 首次建档走录入旁路（跳过 assertCanAccessRspu）；
        // 更新已有 RSPU 的行不旁路，保留原数据权限校验
        var variantResponse = createdNewRspu
            ? rspuVariantService.createVariantForEntry(rspuId, request)
            : rspuVariantService.createVariant(rspuId, request);
        if (variantResponse == null || !StringUtils.hasText(variantResponse.getVariantId())) {
            throw new BusinessException("创建默认变体失败");
        }
        cacheCreatedVariant(importCache, rspuId, variantResponse.getVariantId(), request);
        return variantResponse.getVariantId();
    }

    /** 变体显示名：尺寸+材质组合（"1.8m-真皮"），缺一则用有的部分，均无则为"默认变体"。 */
    static String buildVariantDisplayName(String sizeText, String materialName) {
        boolean hasSize = StringUtils.hasText(sizeText);
        boolean hasMaterial = StringUtils.hasText(materialName);
        if (hasSize && hasMaterial) {
            return sizeText.trim() + "-" + materialName.trim();
        }
        if (hasSize) {
            return sizeText.trim();
        }
        if (hasMaterial) {
            return materialName.trim();
        }
        return "默认变体";
    }

    /** 尺寸规格的结构化三维转 JSON（无结构化信息或序列化失败时返回 null）。 */
    String toDimensionsJson(SizeSpecParser.SizeSpec spec) {
        if (spec == null || spec.dimensions() == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(spec.dimensions());
        } catch (Exception e) {
            log.warn("序列化变体 dimensions 失败", e);
            return null;
        }
    }

    /**
     * 按"码或原文"组合查找已有变体（语义同 uk_variant_attrs 唯一索引与
     * RspuVariantService.assertNoDuplicateDimensions）：比较 COALESCE(code, text) 有效值。
     *
     * @param rspuId       RSPU ID
     * @param sizeCode     尺寸码（可空）
     * @param sizeText     尺寸原文（可空）
     * @param colorCode    颜色码（可空）
     * @param colorText    颜色原文（可空）
     * @param materialCode 材质码（可空）
     * @param materialText 材质原文（可空）
     * @param importCache  批次导入缓存（变体快照按 rspu_id 缓存，miss 时单查回填）
     * @return 已有变体 ID，不存在时为 null
     */
    String findExistingVariantId(String rspuId, String sizeCode, String sizeText,
                                         String colorCode, String colorText,
                                         String materialCode, String materialText,
                                         BatchImportCache importCache) {
        String effSize = VariantKeys.effectiveOf(sizeCode, sizeText);
        String effColor = VariantKeys.effectiveOf(colorCode, colorText);
        String effMaterial = VariantKeys.effectiveOf(materialCode, materialText);
        List<RspuVariant> existing = loadVariantsCached(rspuId, importCache);
        var shape = new RspuVariantCreateRequest();
        importCache.applyStructure(shape);
        return existing.stream()
            .filter(v -> VariantKeys.sameStructure(v,shape.getVariantKind(),
                shape.getStructureLabel(),shape.getDirectionLabel()))
            .filter(v -> effSize.equals(VariantKeys.effectiveOf(v.getSizeCode(), v.getSizeText()))
                && effColor.equals(VariantKeys.effectiveOf(v.getColorCode(), v.getColorText()))
                && effMaterial.equals(VariantKeys.effectiveOf(v.getMaterialCode(), v.getMaterialText())))
            .map(RspuVariant::getVariantId)
            .findFirst()
            .orElse(null);
    }

    /**
     * 按 RSPU 取变体快照：批次缓存命中直接用，miss 时单查回填（每个 RSPU 每批次最多一次查询，
     * 替代原实现每价格列 × 每尺寸规格一次的重复 selectList）。
     *
     * @param rspuId      RSPU ID
     * @param importCache 批次导入缓存
     * @return 变体快照（可变列表，同事务新建变体由 {@link #cacheCreatedVariant} 追加）
     */
    private List<RspuVariant> loadVariantsCached(String rspuId, BatchImportCache importCache) {
        importCache.touchedRspuIds.add(rspuId);
        return importCache.variantsByRspuId.computeIfAbsent(rspuId,
            id -> new ArrayList<>(rspuVariantMapper.selectList(new QueryWrapper<RspuVariant>().eq("rspu_id", id))));
    }

    /**
     * 把同事务内新建的变体追加进批次缓存（仅判重所需字段），保持与原实现
     * 「同事务 selectList 可查回本行先前插入」一致的可见性；行回滚时由
     * {@link BatchImportCache#rollbackRow()} 按 touchedRspuIds 逐出，不留幻影。
     *
     * @param importCache 批次导入缓存
     * @param rspuId      所属 RSPU
     * @param variantId   新建变体 ID
     * @param request     变体创建请求（判重字段来源）
     */
    void cacheCreatedVariant(BatchImportCache importCache, String rspuId, String variantId,
                                     RspuVariantCreateRequest request) {
        RspuVariant variant = new RspuVariant();
        variant.setVariantId(variantId);
        variant.setVariantKind(request.getVariantKind());
        variant.setStructureLabel(request.getStructureLabel());
        variant.setDirectionLabel(request.getDirectionLabel());
        variant.setRspuId(rspuId);
        variant.setSizeCode(request.getSizeCode());
        variant.setSizeText(request.getSizeText());
        variant.setColorCode(request.getColorCode());
        variant.setColorText(request.getColorText());
        variant.setMaterialCode(request.getMaterialCode());
        variant.setMaterialText(request.getMaterialText());
        loadVariantsCached(rspuId, importCache).add(variant);
    }

    private static String buildDefaultVariantName(ProductImportRow row) {
        List<String> parts = new ArrayList<>();
        if (StringUtils.hasText(row.getSizeCode())) {
            parts.add(row.getSizeCode());
        }
        if (StringUtils.hasText(row.getColorCode())) {
            parts.add(row.getColorCode());
        }
        if (StringUtils.hasText(row.getMaterialCode())) {
            parts.add(row.getMaterialCode());
        }
        return parts.isEmpty() ? "默认变体" : String.join("-", parts);
    }
}
