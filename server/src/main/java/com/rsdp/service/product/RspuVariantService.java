package com.rsdp.service.product;

import com.rsdp.service.ai.ProductVisionContext;
import com.rsdp.service.dictionary.DictAliasService;
import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.DictUnresolvedService;
import com.rsdp.service.pricing.PricingService;
import com.rsdp.service.system.AuditLogService;

import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.dto.Dimensions;
import com.rsdp.dto.request.RspuVariantCreateRequest;
import com.rsdp.dto.request.OfficeProductIntakeRequest.Variant;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuVariant;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.mapper.VariantCodeMapper;
import com.rsdp.util.SizeSpecParser;
import com.rsdp.util.VariantKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * RSPU 变体服务，管理同一款式下的尺寸、颜色、材质组合。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RspuVariantService {

    private final CatalogMarkup markup;
    private final RspuVariantMapper variantMapper;
    private final RspuMapper rspuMapper;
    private final VariantCodeMapper variantCodeMapper;
    private final DictService dictService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final DataScopeHelper dataScopeHelper;
    private final DictAliasService dictAliasService;
    private final DictUnresolvedService dictUnresolvedService;

    /**
     * 为指定 RSPU 创建变体。
     *
     * @param rspuId  RSPU ID
     * @param request 变体创建请求
     * @return 创建后的变体响应
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public RspuVariantResponse createVariant(String rspuId, RspuVariantCreateRequest request) {
        loadRspuOrThrow(rspuId);
        dataScopeHelper.assertCanAccessRspu(rspuId);
        return doCreateVariant(rspuId, request);
    }

    /**
     * 为新 RSPU 首次建档创建变体（录入场景专用内部入口）。
     *
     * <p><b>仅用于新 RSPU 首次建档场景</b>：RSPU 由当前用户在同一事务内刚创建，
     * 数据归属隐含成立，故跳过 {@link DataScopeHelper#assertCanAccessRspu} 数据权限校验
     *（该校验依赖已存在的 RSKU 报价记录，对"刚创建"的新 RSPU 必然误伤）。
     * 其他任何场景禁止调用本方法，请使用 {@link #createVariant}。</p>
     *
     * @param rspuId  RSPU ID
     * @param request 变体创建请求
     * @return 创建后的变体响应
     */
    public RspuVariantResponse createVariantForEntry(String rspuId, RspuVariantCreateRequest request) {
        loadRspuOrThrow(rspuId);
        return doCreateVariant(rspuId, request);
    }

    /** 加载 RSPU，不存在时抛出 ResourceNotFoundException。 */
    private RspuMaster loadRspuOrThrow(String rspuId) {
        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
        return rspu;
    }

    /**
     * 创建变体主体逻辑：码值解析、判重、编码生成、落库与审计（不含数据权限校验）。
     */
    private RspuVariantResponse doCreateVariant(String rspuId, RspuVariantCreateRequest request) {
        validateVariantCodes(request);
        if (StringUtils.hasText(request.getProductLevel())) {
            validateDictCode("factory_level", request.getProductLevel(), "产品等级");
        }

        assertNoDuplicateDimensions(rspuId, null, request);

        String variantId = generateVariantId(rspuId);

        RspuVariant variant = new RspuVariant();
        variant.setVariantId(variantId);
        variant.setRspuId(rspuId);
        variant.setDisplayName(request.getDisplayName().trim());
        variant.setVariantKind(request.getVariantKind()==null ? "single" : request.getVariantKind());
        variant.setStructureLabel(request.getStructureLabel());
        variant.setDirectionLabel(request.getDirectionLabel());
        variant.setVariantCode(request.getVariantCode());
        variant.setSizeCode(request.getSizeCode());
        variant.setSizeText(request.getSizeText());
        variant.setDimensions(request.getDimensions());
        variant.setColorCode(request.getColorCode());
        variant.setColorText(request.getColorText());
        variant.setMaterialCode(request.getMaterialCode());
        variant.setMaterialText(request.getMaterialText());
        variant.setMaterialMix(toJson(request.getMaterialMix()));
        variant.setReferencePriceBand(request.getReferencePriceBand());
        variant.setProductLevel(request.getProductLevel());
        variant.setQuantity(request.getQuantity());
        variant.setStatus("active");
        variant.setCreatedAt(LocalDateTime.now());
        variant.setUpdatedAt(LocalDateTime.now());

        try {
            variantMapper.insert(variant);
        } catch (DataIntegrityViolationException e) {
            if (e.getMessage() != null
                && (e.getMessage().contains("uk_variant_attrs") || e.getMessage().contains("idx_variant_unique_dims"))) {
                // 并发下兜底：数据库部分唯一索引拦截的重复维度组合
                throw new BusinessException("相同尺寸/颜色/材质的变体已存在");
            }
            // variant_id 为主键，冲突说明并发生成了重复编码，提示重试
            throw new BusinessException("变体编码冲突，请重试: " + variantId);
        }
        auditLogService.logCreate("rspu_variant", variantId, variant, SecurityOperatorContext.currentUsername());

        return toResponse(variant);
    }

    /**
     * 校验同一 RSPU 下不存在相同尺寸/颜色/材质组合的启用中变体。
     *
     * <p>V19 起判重采用"码或原文"语义（与 uk_variant_attrs 唯一索引一致）：
     * 比较 COALESCE(code, text) 有效值，有码按码、无码按工厂原文。</p>
     *
     * @param rspuId  RSPU ID
     * @param ignoreVariantId 更新时忽略原变体
     * @param request 变体创建请求
     */
    private void assertNoDuplicateDimensions(String rspuId, String ignoreVariantId, RspuVariantCreateRequest request) {
        String effectiveSize = VariantKeys.effectiveOf(request.getSizeCode(), request.getSizeText());
        String effectiveColor = VariantKeys.effectiveOf(request.getColorCode(), request.getColorText());
        String effectiveMaterial = VariantKeys.effectiveOf(request.getMaterialCode(), request.getMaterialText());
        List<RspuVariant> existing = variantMapper.selectList(
            new QueryWrapper<RspuVariant>().eq("rspu_id", rspuId));
        boolean duplicate = existing.stream().anyMatch(v -> !v.getVariantId().equals(ignoreVariantId)
                && VariantKeys.sameStructure(v,request.getVariantKind(),request.getStructureLabel(),request.getDirectionLabel())
                && effectiveSize.equals(VariantKeys.effectiveOf(v.getSizeCode(), v.getSizeText()))
                && effectiveColor.equals(VariantKeys.effectiveOf(v.getColorCode(), v.getColorText()))
                && effectiveMaterial.equals(VariantKeys.effectiveOf(v.getMaterialCode(), v.getMaterialText())));
        if (duplicate) {
            throw new BusinessException("相同尺寸/颜色/材质的变体已存在");
        }
    }

    /** 审核通过后更新绑定的规格，保留原变体 ID 和启用状态。 */
    void updateReviewedOfficeVariant(String rspuId, String id, RspuVariantCreateRequest request) {
        RspuVariant previous = variantMapper.selectById(id);
        if (previous == null || !rspuId.equals(previous.getRspuId())) throw new BusinessException("已关联的规格不存在");
        validateVariantCodes(request);
        request.setVariantKind(previous.getVariantKind());
        request.setStructureLabel(previous.getStructureLabel());
        request.setDirectionLabel(previous.getDirectionLabel());
        assertNoDuplicateDimensions(rspuId, id, request);
        variantMapper.update(null, new LambdaUpdateWrapper<RspuVariant>()
            .eq(RspuVariant::getRspuId, rspuId).eq(RspuVariant::getVariantId, id)
            .set(RspuVariant::getDisplayName, request.getDisplayName())
            .set(RspuVariant::getSizeCode, request.getSizeCode()).set(RspuVariant::getSizeText, request.getSizeText())
            .set(RspuVariant::getColorCode, request.getColorCode()).set(RspuVariant::getColorText, request.getColorText())
            .set(RspuVariant::getMaterialCode, request.getMaterialCode()).set(RspuVariant::getMaterialText, request.getMaterialText())
            .setSql("dimensions = cast({0} as jsonb)", request.getDimensions())
            .set(RspuVariant::getUpdatedAt, LocalDateTime.now()));
        auditLogService.logUpdate("rspu_variant", id, previous, variantMapper.selectById(id), SecurityOperatorContext.currentUsername());
    }

    /** 停用获准修订中移除的规格，保留历史引用。 */
    void retireReviewedOfficeVariant(String rspuId, String id) {
        RspuVariant previous = variantMapper.selectById(id);
        if (previous == null || !rspuId.equals(previous.getRspuId()) || !"active".equals(previous.getStatus())) return;
        variantMapper.update(null, new LambdaUpdateWrapper<RspuVariant>()
            .eq(RspuVariant::getRspuId, rspuId).eq(RspuVariant::getVariantId, id).eq(RspuVariant::getStatus, "active")
            .set(RspuVariant::getStatus, "inactive").set(RspuVariant::getUpdatedAt, LocalDateTime.now()));
        auditLogService.logUpdate("rspu_variant", id, previous, variantMapper.selectById(id), SecurityOperatorContext.currentUsername());
    }

    /** 关联同款时要求每个来源规格唯一对应到现有在售规格。 */
    Map<UUID, String> matchOfficeVariants(String rspuId, List<Variant> source) {
        List<RspuVariant> current = variantMapper.selectList(new QueryWrapper<RspuVariant>()
            .eq("rspu_id", rspuId).eq("status", "active"));
        Map<UUID, String> mapping = new LinkedHashMap<>();
        var used = new HashSet<String>();
        for (Variant submitted : source) {
            var matches = current.stream().filter(existing -> matchesOfficeDimensions(submitted, existing)).toList();
            if (matches.size() != 1 || !used.add(matches.getFirst().getVariantId())) {
                throw new BusinessException("规格「" + submitted.name() + "」无法唯一关联，请先核对正式商品规格");
            }
            mapping.put(submitted.id(), matches.getFirst().getVariantId());
        }
        return mapping;
    }

    private boolean matchesOfficeDimensions(Variant source, RspuVariant existing) {
        try {
            var actual = objectMapper.readTree(existing.getDimensions());
            var expected = source.dimensions();
            return "mm".equals(actual.path("unit").asText("mm"))
                && numericEquals(actual.path("w"), expected.w()) && numericEquals(actual.path("d"), expected.d())
                && (expected.h() == null || numericEquals(actual.path("h"), expected.h()))
                && (source.color() == null || source.color().equalsIgnoreCase(existing.getColorText())
                    || source.color().equalsIgnoreCase(existing.getColorCode()))
                && (source.material() == null || source.material().equalsIgnoreCase(existing.getMaterialText())
                    || source.material().equalsIgnoreCase(existing.getMaterialCode()));
        } catch (Exception e) {
            return false;
        }
    }

    private boolean numericEquals(com.fasterxml.jackson.databind.JsonNode value, java.math.BigDecimal expected) {
        return value.isNumber() && value.decimalValue().compareTo(expected) == 0;
    }

    /**
     * 查询某 RSPU 下的所有有效变体。
     *
     * @param rspuId RSPU ID
     * @return 变体列表
     */
    public List<RspuVariantResponse> listVariantsByRspu(String rspuId) {
        List<RspuVariant> variants = variantMapper.selectList(
            new QueryWrapper<RspuVariant>()
                .eq("rspu_id", rspuId)
                .orderByAsc("created_at")
        );
        applyCurrentPrices(rspuId,variants);
        return variants.stream().map(this::toResponse).collect(Collectors.toList());
    }

    // 只读本款有效变体的成品尺寸。图片未绑定时，多个变体不能任取第一条。
    /** 为商品识别读取所选变体的尺寸文本。 */
    public String visionSize(String rspuId, String imageVariantId) {
        var rows = variantMapper.selectList(new QueryWrapper<RspuVariant>()
            .select("dimensions", "size_text")
            .eq("rspu_id", rspuId).eq("status", "active")
            .eq(StringUtils.hasText(imageVariantId), "variant_id", imageVariantId)
            .last("LIMIT 2"));
        if (rows.size() != 1) return "";
        var variant = rows.getFirst();
        String text = ProductVisionContext.cleanSize(variant.getSizeText());
        if (!text.isEmpty() || !StringUtils.hasText(variant.getDimensions())) return text;
        try {
            return ProductVisionContext.cleanSizeNode(objectMapper.readTree(variant.getDimensions()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            return "";
        }
    }

    /**
     * 为 RSPU 初始化默认变体（供 AI 识别异步任务调用）。
     *
     * <p>若该 RSPU 已存在变体，则直接返回；否则根据 AI 识别结果创建变体，
     * 使后续批量绑定工厂报价时不必再手工创建变体。
     * OCR 尺寸文字明确写了 ≥2 个规格时（如"2380*840*910/2600*840*910"、"1.8m/2.0m"），
     * 按规格各建一个尺寸变体；单规格或未识别时维持创建 1 个默认变体。</p>
     *
     * @param rspuId RSPU ID
     * @param labels AI 识别结果
     * @return 首个变体 ID（新建或已存在）
     */
    public String initializeDefaultVariant(String rspuId, AiLabels labels) {
        List<RspuVariant> existing = variantMapper.selectList(
            new QueryWrapper<RspuVariant>().eq("rspu_id", rspuId)
        );
        if (!existing.isEmpty()) {
            return existing.get(0).getVariantId();
        }

        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null) {
            log.warn("初始化默认变体时 RSPU 不存在，rspuId={}", rspuId);
            return null;
        }

        // 多尺寸文字展开：OCR 尺寸文字识别出 ≥2 个规格时按规格建变体
        String dimensionText = labels != null && labels.getOcr() != null
            ? labels.getOcr().getDimensionText() : null;
        List<SizeSpecParser.SizeSpec> sizeSpecs = SizeSpecParser.parse(dimensionText);
        if (sizeSpecs.size() >= 2) {
            String firstVariantId = null;
            for (SizeSpecParser.SizeSpec spec : sizeSpecs) {
                String variantId = insertAiVariant(rspuId, spec.sizeText(), spec.sizeText(),
                    toJson(spec.dimensions()), rspu.getProductLevel());
                if (firstVariantId == null) {
                    firstVariantId = variantId;
                }
            }
            log.info("AI 识别到 {} 个尺寸规格，已展开创建尺寸变体，rspuId={}，规格={}",
                sizeSpecs.size(), rspuId,
                sizeSpecs.stream().map(SizeSpecParser.SizeSpec::sizeText).toList());
            return firstVariantId;
        }

        String variantId = insertAiVariant(rspuId, "默认变体", null,
            extractDimensionsJson(labels), rspu.getProductLevel());
        if (variantId != null) {
            log.info("AI 识别后为 RSPU 自动创建默认变体，rspuId={}，variantId={}", rspuId, variantId);
        }
        return variantId;
    }

    /** 插入一个 AI 识别变体（编码冲突时记警告返回 null，不阻断主流程）。 */
    private String insertAiVariant(String rspuId, String displayName, String sizeText,
                                   String dimensionsJson, String productLevel) {
        String variantId = generateVariantId(rspuId);
        RspuVariant variant = new RspuVariant();
        variant.setVariantId(variantId);
        variant.setRspuId(rspuId);
        variant.setDisplayName(displayName);
        // 单默认变体沿用历史编码 M；尺寸展开变体不写 variantCode（与 Excel 导入链路一致）
        variant.setVariantCode(sizeText == null ? "M" : null);
        variant.setSizeText(sizeText);
        variant.setDimensions(dimensionsJson);
        variant.setProductLevel(productLevel);
        variant.setStatus("active");
        variant.setCreatedAt(LocalDateTime.now());
        variant.setUpdatedAt(LocalDateTime.now());

        try {
            variantMapper.insert(variant);
            return variantId;
        } catch (DataIntegrityViolationException e) {
            log.warn("AI 变体编码冲突，rspuId={}，displayName={}", rspuId, displayName, e);
            return null;
        }
    }

    private String toJson(Dimensions dims) {
        if (dims == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(dims);
        } catch (Exception e) {
            log.warn("序列化尺寸 JSON 失败", e);
            return null;
        }
    }

    private String extractDimensionsJson(AiLabels labels) {
        if (labels == null || labels.getOcr() == null) {
            return null;
        }
        Dimensions dims = labels.getOcr().getDimensions();
        if (dims == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(dims);
        } catch (Exception e) {
            log.warn("AI 识别尺寸 JSON 序列化失败", e);
            return null;
        }
    }

    /**
     * 查询单个变体详情。
     *
     * @param variantId 变体 ID
     * @return 变体响应
     */
    public RspuVariantResponse getVariant(String variantId) {
        RspuVariant variant = variantMapper.selectById(variantId);
        if (variant == null) {
            throw new ResourceNotFoundException("变体不存在: " + variantId);
        }
        applyCurrentPrices(variant.getRspuId(),List.of(variant));
        return toResponse(variant);
    }

    /**
     * 根据变体 ID 查询实体，供其他服务调用。
     *
     * @param variantId 变体 ID
     * @return 变体实体
     */
    public RspuVariant findById(String variantId) {
        RspuVariant variant = variantMapper.selectById(variantId);
        if (variant == null) {
            throw new ResourceNotFoundException("变体不存在: " + variantId);
        }
        return variant;
    }

    private String generateVariantId(String rspuId) {
        for (int attempt = 0; attempt < 3; attempt++) {
            Long nextSeq = variantCodeMapper.allocateSequence(rspuId);
            if (nextSeq == null) {
                throw new BusinessException("无法生成变体编码流水号: " + rspuId);
            }
            String candidate = String.format("%s-V%03d", rspuId, nextSeq);
            if (variantMapper.selectById(candidate) == null) {
                return candidate;
            }
        }
        throw new BusinessException("变体编码冲突，请重试: " + rspuId);
    }

    /**
     * 解析变体三码（尺寸/颜色/材质）。
     *
     * <p>V19 起"原文为主、码为辅"：先查字典别名（dict_alias）再查字典码，
     * 未识别的值不再报错——码置空、原文迁入对应 *_text 字段保留，并采集到
     * dict_unresolved_value 待治理。产品等级等受控词表仍严格校验（见调用处）。</p>
     */
    private void validateVariantCodes(RspuVariantCreateRequest request) {
        resolveOrDowngrade("size", request.getSizeCode(), request::setSizeCode, request::setSizeText, request.getSizeText());
        resolveOrDowngrade("color", request.getColorCode(), request::setColorCode, request::setColorText, request.getColorText());
        resolveOrDowngrade("material", request.getMaterialCode(), request::setMaterialCode, request::setMaterialText, request.getMaterialText());
    }

    /**
     * 单字段"码或原文"解析：别名 → 字典码 → 字典名，全部未命中则降级为原文。
     */
    private void resolveOrDowngrade(String dictType, String input,
                                    java.util.function.Consumer<String> codeSetter,
                                    java.util.function.Consumer<String> textSetter,
                                    String existingText) {
        if (!StringUtils.hasText(input)) {
            return;
        }
        String trimmed = input.trim();
        String resolved = resolveToDictCode(dictType, trimmed);
        if (resolved != null) {
            codeSetter.accept(resolved);
        } else {
            codeSetter.accept(null);
            if (!StringUtils.hasText(existingText)) {
                textSetter.accept(trimmed);
            }
            dictUnresolvedService.record(dictType, trimmed, null, SecurityOperatorContext.currentUsername());
        }
    }

    /**
     * 尽力将输入归一为字典码：别名 → 字典码（忽略大小写）→ 字典名；未命中返回 null。
     */
    private String resolveToDictCode(String dictType, String input) {
        String byAlias = dictAliasService.resolveAlias(dictType, input);
        if (StringUtils.hasText(byAlias)) {
            return byAlias;
        }
        List<com.rsdp.entity.CategoryDict> dicts = dictService.listByType(dictType);
        for (com.rsdp.entity.CategoryDict d : dicts) {
            if (input.equalsIgnoreCase(d.getDictCode())) {
                return d.getDictCode();
            }
        }
        for (com.rsdp.entity.CategoryDict d : dicts) {
            if (StringUtils.hasText(d.getDictName()) && input.equals(d.getDictName())) {
                return d.getDictCode();
            }
        }
        return null;
    }

    private void validateDictCode(String dictType, String code, String label) {
        if (!StringUtils.hasText(code)) {
            return;
        }
        boolean exists = dictService.listByType(dictType).stream()
            .anyMatch(d -> code.equals(d.getDictCode()));
        if (!exists) {
            throw new BusinessException(label + "不存在: " + code);
        }
    }

    private void applyCurrentPrices(String rspuId,List<RspuVariant> variants) {
        if (variants.isEmpty()) return;
        var owner=rspuMapper.selectById(rspuId);
        if (!PricingService.derived(owner)) return;
        var prices=markup.prices(List.of(owner),true,null);
        variants.forEach(v->v.setRetailPrice(prices.get(v.getVariantId())));
    }

    private RspuVariantResponse toResponse(RspuVariant variant) {
        RspuVariantResponse response = new RspuVariantResponse();
        response.setRetailPrice(variant.getRetailPrice());
        response.setVariantId(variant.getVariantId());
        response.setVariantKind(variant.getVariantKind());
        response.setStructureLabel(variant.getStructureLabel());
        response.setDirectionLabel(variant.getDirectionLabel());
        response.setRspuId(variant.getRspuId());
        response.setDisplayName(variant.getDisplayName());
        response.setVariantCode(variant.getVariantCode());
        response.setSizeCode(variant.getSizeCode());
        response.setSizeText(variant.getSizeText());
        response.setDimensions(variant.getDimensions());
        response.setColorCode(variant.getColorCode());
        response.setColorText(variant.getColorText());
        response.setMaterialCode(variant.getMaterialCode());
        response.setMaterialText(variant.getMaterialText());
        response.setMaterialMix(parseJsonList(variant.getMaterialMix()));
        response.setReferencePriceBand(variant.getReferencePriceBand());
        response.setProductLevel(variant.getProductLevel());
        response.setQuantity(variant.getQuantity());
        response.setStatus(variant.getStatus());
        response.setCreatedAt(variant.getCreatedAt());
        response.setUpdatedAt(variant.getUpdatedAt());
        return response;
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("JSON 序列化失败", e);
            return "[]";
        }
    }

    private List<String> parseJsonList(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
        } catch (Exception e) {
            log.warn("JSON 反序列化失败: {}", json, e);
            return null;
        }
    }
}
