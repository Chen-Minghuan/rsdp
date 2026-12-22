package com.rsdp.service.entry;

import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.DictUnresolvedService;
import com.rsdp.service.factory.FactoryLeadTimeRuleService;
import com.rsdp.service.factory.SupplierIdentityResolutionService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.request.RspuVariantCreateRequest;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.FactoryLeadTimeRule;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuVariant;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.security.SecurityOperatorContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelBatchData {

    private final RspuMapper rspuMapper;
    private final RspuVariantMapper rspuVariantMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final DictService dictService;
    private final FactoryLeadTimeRuleService factoryLeadTimeRuleService;
    private final DictUnresolvedService dictUnresolvedService;
    private final SupplierIdentityResolutionService supplierIdentityResolutionService;

    Map<String, List<CategoryDict>> preloadDicts() {
        Map<String, List<CategoryDict>> cache = new HashMap<>();
        cache.put("category", safeList(dictService.listByType("category")));
        cache.put("style", safeList(dictService.listByType("style")));
        cache.put("grade", safeList(dictService.listByType("grade")));
        cache.put("scene", safeList(dictService.listByType("scene")));
        cache.put("material", safeList(dictService.listByType("material")));
        cache.put("size", safeList(dictService.listByType("size")));
        cache.put("color", safeList(dictService.listByType("color")));
        cache.put("factory_level", safeList(dictService.listByType("factory_level")));
        // material_grade：价格列材质等级解析（4.4 迁入字典体系，替代硬编码 switch）
        cache.put("material_grade", safeList(dictService.listByType("material_grade")));
        return cache;
    }

    static List<CategoryDict> safeList(List<CategoryDict> list) {
        return list == null ? List.of() : list;
    }

    static Map<String, Map<String, String>> safeAliases(Map<String, Map<String, String>> aliases) {
        return aliases == null ? Map.of() : aliases;
    }

    /**
     * 预载本批次工厂的生效交期规则（3.4）：工厂由请求级 defaultFactoryCode 确定，
     * 批次内固定，一把查询后行内走内存匹配，替代原"每价格列每行一次"的逐行查库。
     *
     * @param request 确认导入请求
     * @return 生效规则快照；未指定工厂时为空列表
     */
    List<FactoryLeadTimeRule> preloadLeadTimeRules(ExcelAiMappingRequest request) {
        String factoryCode = StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode() : null;
        if (factoryCode == null) {
            return List.of();
        }
        List<FactoryLeadTimeRule> rules = factoryLeadTimeRuleService.listActiveRules(factoryCode);
        return rules != null ? rules : List.of();
    }

    /**
     * 批次末聚合落库未归一值采集（3.4）：同 (dictType, value, batchId) 在行循环内已按
     * 出现次数累计，此处一次性写库——单次出现的走原 {@code record}（语义逐字不变），
     * 多次出现的走计数聚合版本；最终 occurrence_count 与逐条实时采集完全一致。
     */
    void flushUnresolvedValuesQuietly(BatchImportCache importCache) {
        if (importCache.unresolvedCounts.isEmpty()) {
            return;
        }
        try {
            String operator = SecurityOperatorContext.currentUsername();
            importCache.unresolvedCounts.forEach((key, count) -> {
                if (count == 1) {
                    dictUnresolvedService.record(key.dictType(), key.rawValue(), key.batchId(), operator);
                } else {
                    dictUnresolvedService.recordOccurrences(key.dictType(), key.rawValue(), count,
                        key.batchId(), operator);
                }
            });
        } catch (Exception e) {
            // 采集是辅助链路，任何失败都不能阻断导入主流程
            log.warn("未归一值批次落库失败", e);
        }
    }

    /**
     * 批次级预加载（消除行循环 N+1）：本批次出现过的全部源商品编码经
     * {@link SupplierIdentityResolutionService#resolveBatch} 统一解析身份
     * （supplier_product_ref 优先 + 受限 legacy fallback，设计文档 v3.3 §9 Phase 3），
     * 建立「编码 → RSPU」缓存，并对命中的 RSPU 各用一把 in 查询批量预载变体与图片快照。
     *
     * <p>AI 解析（字段映射/品类猜测）在预览确认阶段已完成，导入行循环不再调用大模型；
     * 行内 externalCode 由映射列取值 + 复合「型号品名」拆分确定性得出，可在循环前收集。
     * 预加载未命中的编码不写入缓存（不预写 negative），行内 miss 时仍实时单查回填，
     * 与原实现的并发可见性保持一致。</p>
     *
     * @param rawDataRows 数据行（已完成 forward fill / 预览编辑 / 跳过行过滤）
     * @param mapping     表头 → 标准字段映射
     * @param request     导入请求（defaultFactoryCode 提供身份解析的工厂上下文）
     * @return 批次导入缓存
     */
    BatchImportCache preloadBatchCache(List<Map<String, String>> rawDataRows,
                                               Map<String, String> mapping,
                                               ExcelAiMappingRequest request) {
        BatchImportCache cache = new BatchImportCache();
        Set<String> codes = new LinkedHashSet<>();
        for (Map<String, String> dataRow : rawDataRows) {
            String code = ExcelRowFields.resolveRowExternalCode(dataRow, mapping);
            if (StringUtils.hasText(code)) {
                codes.add(code);
            }
        }
        if (codes.isEmpty()) {
            return cache;
        }
        // 身份解析切换（§9 Phase 3）：supplier_product_ref 优先；legacy fallback 仅在
        // 工厂上下文（defaultFactoryCode）可验证且该工厂下唯一无歧义时命中，
        // 无工厂上下文时不再按 external_code 全局猜测（禁止裸 fallback）
        String factoryCode = StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode().trim() : null;
        Map<String, SupplierIdentityResolutionService.ResolvedIdentity> resolved =
            supplierIdentityResolutionService.resolveBatch(factoryCode, null, codes);
        if (resolved.isEmpty()) {
            return cache;
        }
        List<String> resolvedRspuIds = resolved.values().stream()
            .map(SupplierIdentityResolutionService.ResolvedIdentity::getRspuId)
            .distinct()
            .toList();
        // @TableLogic 自动排除软删；行内单查会区分型号从未录入和原商品在回收站。
        Map<String, RspuMaster> rspuById = rspuMapper.selectBatchIds(resolvedRspuIds).stream()
            .collect(Collectors.toMap(RspuMaster::getRspuId, r -> r, (a, b) -> a));
        // 多个编码可能解析到同一 RSPU（ref 归一命中），变体/图片预载按 rspu_id 去重
        Set<String> hitRspuIdSet = new LinkedHashSet<>();
        for (Map.Entry<String, SupplierIdentityResolutionService.ResolvedIdentity> entry : resolved.entrySet()) {
            RspuMaster rspu = rspuById.get(entry.getValue().getRspuId());
            if (rspu != null && !cache.rspuByExternalCode.containsKey(entry.getKey())) {
                cache.rspuByExternalCode.put(entry.getKey(), rspu);
                hitRspuIdSet.add(rspu.getRspuId());
            }
        }
        if (hitRspuIdSet.isEmpty()) {
            return cache;
        }
        List<String> hitRspuIds = new ArrayList<>(hitRspuIdSet);
        // 无变体/图片的命中 RSPU 也初始化为空快照，避免行内首次触碰时再单查
        hitRspuIds.forEach(id -> {
            cache.variantsByRspuId.put(id, new ArrayList<>());
            cache.imagesByRspuId.put(id, new ArrayList<>());
        });
        rspuVariantMapper.selectList(new QueryWrapper<RspuVariant>().in("rspu_id", hitRspuIds))
            .forEach(v -> cache.variantsByRspuId.get(v.getRspuId()).add(v));
        imageAssetsMapper.selectList(new QueryWrapper<ImageAssets>().in("rspu_id", hitRspuIds))
            .forEach(img -> cache.imagesByRspuId.get(img.getRspuId()).add(img));
        return cache;
    }

    /**
     * 批次级导入缓存（消除行循环 N+1），生命周期 = 单次 confirmImport。
     *
     * <p>一致性约定：行级事务内新建的 RSPU 先落 {@link #pendingNewRspu}，事务提交后
     * （{@link #commitRow()}）才并入主缓存；事务回滚（{@link #rollbackRow()}）时逐出本行
     * 触碰的条目（{@link #touchedCodes} / {@link #touchedRspuIds}），避免脏实体
     * （updateExistingRspu 原地修改缓存对象）与幻影变体/图片被后续行命中——
     * 与原来「每行实时单查」的可见性语义保持一致。</p>
     */
    static class BatchImportCache {
        com.rsdp.dto.request.EntryTaskRequest.Specification specification;
        final Set<String> entryVariants = new LinkedHashSet<>();
        final Map<String,BigDecimal> entryPrices=new HashMap<>();
        final Map<String,String> entrySupply=new HashMap<>();
        String currentKey;
        String structure;
        String finish;
        EntryDimensions measurements;
        final Set<String> evidenceOnly = new HashSet<>();
        final Set<String> storedEntryImages = new HashSet<>();

        void applyStructure(RspuVariantCreateRequest request) {
            if (specification==null) return;
            request.setVariantKind(specification.kind());
            String structure=StringUtils.hasText(specification.structure()) ? specification.structure().strip() : null;
            if (structure==null && StringUtils.hasText(this.structure)) structure=this.structure;
            if (StringUtils.hasText(finish)) structure=structure==null?finish:structure+" · "+finish;
            if (structure!=null && structure.length()>96) throw new BusinessException("请精简结构与材质配置");
            request.setStructureLabel(structure);
            request.setDirectionLabel(StringUtils.hasText(specification.direction()) ? specification.direction().strip() : null);
        }
        final Map<Integer,List<String>> entryImages = new HashMap<>();
        com.fasterxml.jackson.databind.node.ObjectNode entryActor;
        ExcelImportBatch sourceBatch;
        /** external_code（trim 后）→ 未软删 RSPU；value 为 null 表示本批次已确认不存在（negative cache） */
        final Map<String, RspuMaster> rspuByExternalCode = new HashMap<>();
        /** 行事务内新建、尚未提交的 RSPU（key 同主缓存），commitRow 时并入 */
        final Map<String, RspuMaster> pendingNewRspu = new HashMap<>();
        /** rspu_id → 变体快照（含同事务内新建追加）；key 不存在 = 尚未加载 */
        final Map<String, List<RspuVariant>> variantsByRspuId = new HashMap<>();
        /** rspu_id → 已登记图片快照（含同事务内新建追加）；key 不存在 = 尚未加载 */
        final Map<String, List<ImageAssets>> imagesByRspuId = new HashMap<>();
        /** 本行读/写过的 external_code，回滚时逐出 */
        final Set<String> touchedCodes = new HashSet<>();
        /** 本行加载/追加过快照的 rspu_id，回滚时逐出 */
        final Set<String> touchedRspuIds = new HashSet<>();
        /** 批次级字典别名快照（3.4）：dictType → (aliasName → dictCode)，行内别名解析走内存 */
        final Map<String, Map<String, String>> aliasByType = new HashMap<>();
        /** 批次工厂交期规则快照（3.4）：行内内存匹配，替代逐行查库 */
        List<FactoryLeadTimeRule> leadTimeRules = List.of();
        /** 已提交行的未归一值采集计数（3.4）：批次末聚合落库，occurrence_count 与逐条采集一致 */
        final Map<UnresolvedKey, Integer> unresolvedCounts = new HashMap<>();
        /** 本行事务内采集、尚未提交的未归一值计数；commitRow 并入，rollbackRow 丢弃（对齐原同事务回滚语义） */
        final Map<UnresolvedKey, Integer> pendingUnresolvedCounts = new HashMap<>();

        /**
         * 内存别名解析（语义同 {@code DictAliasService.resolveAlias}：空输入/未命中返回 null，按 trim 后名称匹配）。
         *
         * @param dictType  字典类型
         * @param aliasName 别名（工厂方言叫法）
         * @return 字典码；不存在返回 null
         */
        String resolveAlias(String dictType, String aliasName) {
            if (!StringUtils.hasText(dictType) || !StringUtils.hasText(aliasName)) {
                return null;
            }
            Map<String, String> byName = aliasByType.get(dictType);
            return byName == null ? null : byName.get(aliasName.trim());
        }

        /** 导入中学到的新别名同步进内存 Map（与库写回配套调用）。 */
        void learnAlias(String dictType, String aliasName, String dictCode) {
            if (!StringUtils.hasText(dictType) || !StringUtils.hasText(aliasName) || !StringUtils.hasText(dictCode)) {
                return;
            }
            aliasByType.computeIfAbsent(dictType, k -> new HashMap<>()).put(aliasName.trim(), dictCode);
        }

        /**
         * 采集一个未归一值到批次聚合器（不落库）。
         *
         * @param inTransaction true = 行事务内采集（先入 pending，随行提交并入/回滚丢弃）；
         *                      false = 事务外采集（原实时自动提交语义，直接并入已提交计数）
         */
        void recordUnresolved(String dictType, String rawValue, String batchId, boolean inTransaction) {
            if (!StringUtils.hasText(dictType) || !StringUtils.hasText(rawValue)) {
                return;
            }
            String value = rawValue.trim();
            // 与 DictUnresolvedService.record 同口径：空值/超长（>128）不采集
            if (value.isEmpty() || value.length() > 128) {
                return;
            }
            UnresolvedKey key = new UnresolvedKey(dictType, value, batchId);
            (inTransaction ? pendingUnresolvedCounts : unresolvedCounts).merge(key, 1, Integer::sum);
        }

        /** 行事务提交成功：并入本行新建 RSPU 与事务内采集的未归一值计数，清空行级追踪。 */
        void commitRow() {
            rspuByExternalCode.putAll(pendingNewRspu);
            pendingNewRspu.clear();
            pendingUnresolvedCounts.forEach((key, count) -> unresolvedCounts.merge(key, count, Integer::sum));
            pendingUnresolvedCounts.clear();
            touchedCodes.clear();
            touchedRspuIds.clear();
        }

        /** 行事务回滚：逐出本行触碰的条目，后续行重查对齐原实时单查语义。 */
        void rollbackRow() {
            touchedCodes.forEach(rspuByExternalCode::remove);
            touchedRspuIds.forEach(variantsByRspuId::remove);
            touchedRspuIds.forEach(imagesByRspuId::remove);
            pendingNewRspu.clear();
            pendingUnresolvedCounts.clear();
            touchedCodes.clear();
            touchedRspuIds.clear();
        }
    }

    /**
     * 未归一值采集聚合键（3.4）：同 (dictType, rawValue, batchId) 批次内按出现次数累计。
     *
     * @param dictType 字典类型
     * @param rawValue 未归一原文（已 trim、已过滤空值/超长）
     * @param batchId  采集上下文批次 ID（可为 null，与原 record 调用点口径一致）
     */
    private record UnresolvedKey(String dictType, String rawValue, String batchId) {
    }
}
