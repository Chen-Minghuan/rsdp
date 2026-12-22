package com.rsdp.service.entry;

import com.rsdp.service.dictionary.KnowledgeProductTypeService;
import com.rsdp.service.dictionary.SixDimSelectionService;
import com.rsdp.service.factory.SupplierIdentityResolutionService;
import com.rsdp.service.product.RspuAssociationHelper;
import com.rsdp.service.product.RspuCodeService;
import com.rsdp.service.system.AuditLogService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import com.rsdp.util.CategoryPaths;
import com.rsdp.util.DictNormalizes;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 按供应商身份查找或新建款式，依数据权限更新字段和关联。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelProductWriter {

    private final RspuMapper rspuMapper;
    private final SixDimSelectionService sixDimSelectionService;
    private final KnowledgeProductTypeService productTypes;
    private final AuditLogService auditLogService;
    private final RspuAssociationHelper associationHelper;
    private final ObjectMapper objectMapper;
    private final DataScopeHelper dataScopeHelper;
    private final RspuCodeService rspuCodeService;
    private final com.rsdp.mapper.SysUserMapper sysUserMapper;
    private final SupplierIdentityResolutionService supplierIdentityResolutionService;
    private final ExcelBatchCodec excelBatchCodec;
    private final ExcelRowValidation excelRowValidation;

    /**
     * 新建 RSPU 落库。
     *
     * @param expectAiTask 本行是否会产生 AI 识别任务（persistRow 按主图登记口径预判）：
     *                     true 时 RSPU 置 processing 等异步识别翻转；false（无图行）
     *                     时不会有识别任务，直接落 active，避免永久卡在识别中。
     *                     复核机制已于 2026-09-28 移除：数据清洗环节即人工确认，执行导入直接入库
     */
    String createRspu(ProductImportRow row, Map<String, List<CategoryDict>> dictCache,
                              List<String> rowIssues, String defaultProductLevel,
                              BatchImportCache importCache, boolean expectAiTask, String entryFactoryCode,
                              ExcelImportBatch sourceBatch) {
        String rspuId = IdGenerator.rspuId();

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId(rspuId);
        // §9 Phase 5（Contract）：供应商源编码只写 supplier_product_ref
        // （见 persistRow.registerSupplierProductRef），external_code 不再新写（恒为 NULL）
        // 品名落 RSPU 产品名称：productName 优先，缺失时回退变体显示名（复合「型号品名」列场景）
        String productName = StringUtils.hasText(row.getProductName())
            ? row.getProductName()
            : row.getVariantDisplayName();
        rspu.setProductName(ExcelRowFields.trim(productName));
        rspu.setDescription(ExcelRowFields.trim(row.getDescription()));
        rspu.setCategoryCode(row.getCategoryCode().trim().toUpperCase());
        rspu.setCategoryPath(CategoryPaths.resolve(rspu.getCategoryCode()));
        // 多风格时主字段存第一个风格（主风格），其余进 rspu_style 辅风格
        String primaryStyleName = ExcelRowFields.splitCsv(row.getPositioningLabel()).stream().findFirst().orElse(null);
        boolean styleMissing = !StringUtils.hasText(primaryStyleName);
        rspu.setPositioningLabel(styleMissing
            ? "待识别"
            : ExcelRowValidation.matchPositioning(row, primaryStyleName, dictCache));
        rspu.setColorPrimaryName(ExcelRowFields.trim(row.getColorPrimaryName()));
        rspu.setMaterialTags(excelBatchCodec.toJson(ExcelRowFields.splitCsv(row.getMaterialTags())));
        rspu.setSceneTags(excelBatchCodec.toJson(ExcelRowFields.splitCsv(row.getSceneTags())));
        if (StringUtils.hasText(row.getProductTypeCode())) {
            rspu.setProductTypeCode(productTypes.resolveImportCode(rspu.getCategoryCode(), row.getProductTypeCode()));
        }
        excelRowValidation.applyImportedSixDim(rspu, row, false);
        rspu.setReferencePriceBand(StringUtils.hasText(row.getReferencePriceBand())
            ? row.getReferencePriceBand().trim().toLowerCase()
            : null);
        // 产品等级：行值归一优先；行值缺失时回退请求级默认值（persistRow 已统一归一 + 校验）
        rspu.setProductLevel(StringUtils.hasText(row.getProductLevel())
            ? ExcelRowValidation.normalizeDictCode(row.getProductLevel(), dictCache.get("factory_level"))
            : defaultProductLevel);
        rspu.setWarrantyYears(row.getWarrantyYears());
        rspu.setKeySpecs(ExcelRowFields.trim(row.getKeySpecs()));
        // 有图行保持 processing 等异步识别翻转；无图行不会产生识别任务，
        // 直接落 active，避免永久卡在识别中
        rspu.setStatus(expectAiTask ? "processing" : "active");
        rspu.setCreatedBy(SecurityOperatorContext.currentUserId());
        rspu.setCreatedAt(LocalDateTime.now());
        rspu.setUpdatedAt(LocalDateTime.now());
        // INTEG-001：录入归属打标（谁录入谁负责）——带工厂上下文的导入归该厂，平台导入归 PLATFORM
        dataScopeHelper.applyOwnershipOnCreate(rspu, entryFactoryCode);
        var actor = importCache.entryActor != null ? importCache.entryActor
            : ProductEntrySource.actor(objectMapper, sysUserMapper, rspu.getCreatedBy());
        if (importCache.specification!=null) rspu.setDerivedPricing(true);
        ProductEntrySource.apply(rspu, actor, "ROOMVIP_EXCEL",
            sourceBatch == null ? null : sourceBatch.getBatchId(),
            sourceBatch == null ? null : sourceBatch.getCreatedBy());
        rspuMapper.insert(rspu);
        auditLogService.logCreate("rspu_master", rspuId, rspu, SecurityOperatorContext.currentUsername());
        // 暂存行事务内新建的 RSPU，提交成功后并入批次缓存——同批次后序同编码行
        // 才能复用本行产品（对齐原实现"同事务后续行单查可见已提交插入"的语义）；
        // 行回滚时 pending 随 rollbackRow 丢弃，不产生幻影缓存。
        // 缓存键取行内源编码（trim）：Phase 4 起实体 external_code 默认不再写入，
        // 不能再以实体字段作键
        String rowExternalCode = ExcelRowFields.trim(row.getExternalCode());
        if (StringUtils.hasText(rowExternalCode)) {
            importCache.pendingNewRspu.put(rowExternalCode, rspu);
        }

        // 业务编码：风格/职级未归一时风格段降级为 TBD 照常发号（2026-10-14 编码规则：
        // 款式编码不再含尺寸段）；品类码非法等发号失败由 assignCode 抛出，沿行级失败语义处理。
        // 不 try/catch BusinessException：REQUIRED 事务内的 RuntimeException 会把外层事务
        // 标记为 rollback-only，导致 commit 时 UnexpectedRollbackException。
        String positioningLabel = rspu.getPositioningLabel();
        rspuCodeService.assignCode(rspuId, rspu.getCategoryCode(), positioningLabel);

        return rspuId;
    }

    /**
     * 解析请求级默认产品等级（对齐 defaultFactoryCode/defaultMoq 既有模式）。
     *
     * <p>经 factory_level 字典归一（normalizeDictCode）并校验合法性；非法值记行级
     * rowIssue 不阻断导入，本行产品等级留空。由 persistRow 统一解析一次后透传，
     * 避免 createRspu 与变体/RSKU 请求组装重复记录行级问题。</p>
     *
     * @param request   导入请求（可为 null）
     * @param dictCache 字典缓存
     * @param rowIssues 行级问题收集器
     * @return 合法默认产品等级码；未提供或非法时返回 null
     */
    static String resolveDefaultProductLevel(ExcelAiMappingRequest request,
                                              Map<String, List<CategoryDict>> dictCache,
                                              List<String> rowIssues) {
        if (request == null || !StringUtils.hasText(request.getDefaultProductLevel())) {
            return null;
        }
        String raw = request.getDefaultProductLevel().trim();
        String normalized = ExcelRowValidation.normalizeDictCode(raw, dictCache.get("factory_level"));
        if (!ExcelRowValidation.isValidDictCode(normalized, dictCache.get("factory_level"))) {
            log.warn("默认产品等级未识别，本行产品等级留空（不阻断导入）: {}", raw);
            rowIssues.add("默认产品等级未识别: " + raw + "，本行产品等级留空");
            return null;
        }
        return normalized;
    }

    /**
     * 解析请求级默认材质码（对齐 defaultProductLevel 模式）。
     *
     * <p>经 material 字典归一（normalizeDictCode）并校验合法性；非法值记行级
     * rowIssue 不阻断导入，本行按原文保留。由 persistRow 统一解析一次后透传。</p>
     *
     * @param request   导入请求（可为 null）
     * @param dictCache 字典缓存
     * @param rowIssues 行级问题收集器
     * @return 合法默认材质码；未提供或非法时返回 null
     */
    static String resolveDefaultMaterialCode(ExcelAiMappingRequest request,
                                              Map<String, List<CategoryDict>> dictCache,
                                              List<String> rowIssues) {
        if (request == null || !StringUtils.hasText(request.getDefaultMaterialCode())) {
            return null;
        }
        String raw = request.getDefaultMaterialCode().trim();
        String normalized = ExcelRowValidation.normalizeDictCode(raw, dictCache.get("material"));
        if (!ExcelRowValidation.isValidDictCode(normalized, dictCache.get("material"))) {
            log.warn("默认材质未识别，本行按原文保留（不阻断导入）: {}", raw);
            rowIssues.add("默认材质未识别: " + raw + "，本行按原文保留");
            return null;
        }
        return normalized;
    }

    /**
     * 按源商品编码解析已有 RSPU 身份（§9 Phase 3：统一经
     * {@link SupplierIdentityResolutionService}，supplier_product_ref 优先，
     * legacy fallback 仅在工厂上下文可验证且该工厂下唯一无歧义时命中；
     * 无工厂上下文不猜测）。
     *
     * <p>批次缓存优先（含预加载命中与 negative cache）；miss 时保持原实现的实时单查并回填，
     * 不牺牲对并发导入新建数据的可见性。行内对缓存实体的修改（updateExistingRspu）若随
     * 事务回滚，由 {@link BatchImportCache#rollbackRow()} 逐出避免脏实体残留。</p>
     *
     * @param externalCode 源商品编码（供应商命名空间内）
     * @param request      导入请求（defaultFactoryCode 提供身份解析的工厂上下文）
     * @param importCache  批次导入缓存
     * @return 已有 RSPU，未命中或编码为空时为 null
     */
    RspuMaster findRspuByIdentity(String externalCode, ExcelAiMappingRequest request,
                                          BatchImportCache importCache) {
        if (!StringUtils.hasText(externalCode)) {
            return null;
        }
        String key = externalCode.trim();
        importCache.touchedCodes.add(key);
        if (importCache.rspuByExternalCode.containsKey(key)) {
            return importCache.rspuByExternalCode.get(key);
        }
        String factoryCode = StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode().trim() : null;
        RspuMaster found = supplierIdentityResolutionService.resolve(factoryCode, null, key)
            .map(identity -> {
                RspuMaster product = rspuMapper.selectById(identity.getRspuId());
                if (product == null) {
                    supplierIdentityResolutionService.rejectRecycledProduct(identity);
                }
                return product;
            })
            .orElse(null);
        importCache.rspuByExternalCode.put(key, found);
        return found;
    }

    /**
     * updateIfExists=true 时复用已有 RSPU：以本行数据更新可变字段并记审计日志。
     *
     * <p>仅显式有值的字段才覆盖已有数据，空单元格不清空已有内容，
     * 与 {@link ProductImportService} 更新模式的「空单元格不覆盖」设计对齐。</p>
     *
     * @param rspu      已有 RSPU 实体
     * @param row       本行数据
     * @param dictCache 字典缓存
     * @param rowIssues 行级问题收集器（跨品类保护提示对用户可见）
     */
    void updateExistingRspu(RspuMaster rspu, ProductImportRow row,
                                    Map<String, List<CategoryDict>> dictCache, List<String> rowIssues) {
        updateExistingRspu(rspu, row, dictCache, rowIssues, rspu.getManualOverrideFields());
    }

    /**
     * updateIfExists=true 时复用已有 RSPU：以本行数据更新可变字段并记审计日志。
     *
     * <p>仅显式有值的字段才覆盖已有数据，空单元格不清空已有内容，
     * 与 {@link ProductImportService} 更新模式的「空单元格不覆盖」设计对齐。</p>
     *
     * <p>manualCorrectionPolicy=preserve（§47.1.5 默认 / §34.1 P0-F 消费侧强制）：
     * {@code manualOverrideFields} 为同事务重读的权威标记，存在活跃人工修正标记的字段
     * （/productName、/description、/retailPrice 等）不被 Excel/AI 覆盖，跳过并记行级提示。</p>
     *
     * @param rspu                 已有 RSPU 实体
     * @param row                  本行数据
     * @param dictCache            字典缓存
     * @param rowIssues            行级问题收集器（跨品类保护/人工修正保留提示对用户可见）
     * @param manualOverrideFields 同事务重读的 manual_override_fields 权威 JSON（可空）
     */
    void updateExistingRspu(RspuMaster rspu, ProductImportRow row,
                                    Map<String, List<CategoryDict>> dictCache, List<String> rowIssues,
                                    String manualOverrideFields) {
        RspuMaster oldSnapshot = snapshotRspu(rspu);
        // §34.1：活跃人工修正标记字段不被 Excel/AI 覆盖（manualCorrectionPolicy=preserve）
        java.util.Set<String> preserved = new java.util.HashSet<>(
            com.rsdp.util.ManualOverrideFields.activePointers(manualOverrideFields));
        // 品名取值与 createRspu 一致：productName 优先，缺失时回退变体显示名
        String productName = StringUtils.hasText(row.getProductName())
            ? row.getProductName()
            : row.getVariantDisplayName();
        if (StringUtils.hasText(productName)) {
            if (preserved.contains("/productName")) {
                rowIssues.add("品名存在活跃人工修正标记，已保留人工值（manualCorrectionPolicy=preserve）");
            } else {
                rspu.setProductName(productName.trim());
            }
        }
        // 描述只补空缺：人工已填的内容不被 Excel 导入覆盖
        if (!StringUtils.hasText(rspu.getDescription()) && StringUtils.hasText(row.getDescription())
            && !preserved.contains("/description")) {
            rspu.setDescription(row.getDescription().trim());
        }
        // 跨品类保护（§21.1）：更新模式命中已有 RSPU 时品类不更新——已有品类可能经过人工治理，
        // 导入链路（AI/批量操作）不应静默把 RSPU 改到其他品类；不一致保留原品类并记行级提示，
        // 真正改品类走产品管理。已有品类为空时才补填。
        String rowCategoryCode = row.getCategoryCode().trim().toUpperCase();
        if (!StringUtils.hasText(rspu.getCategoryCode())) {
            rspu.setCategoryCode(rowCategoryCode);
            rspu.setCategoryPath(CategoryPaths.resolve(rowCategoryCode));
        } else if (!rspu.getCategoryCode().equalsIgnoreCase(rowCategoryCode)) {
            rowIssues.add("品类与已有商品不一致（已有：" + rspu.getCategoryCode()
                + "，本次：" + rowCategoryCode + "），已保留原品类");
        }
        String primaryStyleName = ExcelRowFields.splitCsv(row.getPositioningLabel()).stream().findFirst().orElse(null);
        if (StringUtils.hasText(primaryStyleName) && !preserved.contains("/positioningLabel")) {
            rspu.setPositioningLabel(ExcelRowValidation.matchPositioning(row, primaryStyleName, dictCache));
        }
        if (StringUtils.hasText(row.getColorPrimaryName()) && !preserved.contains("/colorPrimaryName")) {
            rspu.setColorPrimaryName(ExcelRowFields.trim(row.getColorPrimaryName()));
        }
        if (StringUtils.hasText(row.getMaterialTags()) && !preserved.contains("/materialTags")) {
            rspu.setMaterialTags(excelBatchCodec.toJson(ExcelRowFields.splitCsv(row.getMaterialTags())));
        }
        if (StringUtils.hasText(row.getSceneTags()) && !preserved.contains("/sceneTags")) {
            rspu.setSceneTags(excelBatchCodec.toJson(ExcelRowFields.splitCsv(row.getSceneTags())));
        }
        boolean importTags = StringUtils.hasText(row.getSixDimTags()) && !preserved.contains("/sixDimTags");
        boolean assignedType = false;
        if (StringUtils.hasText(row.getProductTypeCode()) && rowCategoryCode.equalsIgnoreCase(rspu.getCategoryCode())) {
            String type = productTypes.resolveImportCode(rspu.getCategoryCode(), row.getProductTypeCode());
            if (!StringUtils.hasText(rspu.getProductTypeCode()) && !preserved.contains("/productTypeCode")) {
                rspu.setProductTypeCode(type);
                assignedType = true;
            } else if (!type.equals(rspu.getProductTypeCode())) {
                rowIssues.add("二级品类与已有商品或人工标记不一致，保留原分类及六维标签");
                importTags = false;
            }
        }
        if (importTags && rowCategoryCode.equalsIgnoreCase(rspu.getCategoryCode())) {
            excelRowValidation.applyImportedSixDim(rspu, row, assignedType);
        } else if (assignedType) {
            // Validate the retained tags under the new scope without rewriting a protected field.
            excelRowValidation.normalizeImportedSixDim(rspu, rspu.getSixDimTags(), true);
            row.setSixDimWarning(sixDimSelectionService.reviewWarning(rspu));
        }
        if (StringUtils.hasText(row.getReferencePriceBand()) && !preserved.contains("/referencePriceBand")) {
            rspu.setReferencePriceBand(row.getReferencePriceBand().trim().toLowerCase());
        }
        if (StringUtils.hasText(row.getProductLevel()) && !preserved.contains("/productLevel")) {
            rspu.setProductLevel(ExcelRowValidation.normalizeDictCode(row.getProductLevel(), dictCache.get("factory_level")));
        }
        if (row.getWarrantyYears() != null && !preserved.contains("/warrantyYears")) {
            rspu.setWarrantyYears(row.getWarrantyYears());
        }
        if (StringUtils.hasText(row.getKeySpecs()) && !preserved.contains("/keySpecs")) {
            rspu.setKeySpecs(ExcelRowFields.trim(row.getKeySpecs()));
        }
        rspu.setUpdatedAt(LocalDateTime.now());
        rspuMapper.updateById(rspu);
        auditLogService.logUpdate("rspu_master", rspu.getRspuId(), oldSnapshot, rspu,
            SecurityOperatorContext.currentUsername());
    }

    /**
     * 非平台身份（FACTORY_LIST 等）命中本厂已报价的共管 RSPU 时的「仅补空缺」更新：
     * 只填 RSPU 上为空的字段，已有值一律不覆盖；categoryCode/categoryPath 属分类主数据，
     * 非平台身份下即使本行有值也不允许修改。
     *
     * @param rspu      已有 RSPU 实体
     * @param row       本行数据
     * @param dictCache 字典缓存
     */
    void fillExistingRspuGaps(RspuMaster rspu, ProductImportRow row,
                                      Map<String, List<CategoryDict>> dictCache) {
        RspuMaster oldSnapshot = snapshotRspu(rspu);
        // 品名取值与 createRspu 一致：productName 优先，缺失时回退变体显示名
        String productName = StringUtils.hasText(row.getProductName())
            ? row.getProductName()
            : row.getVariantDisplayName();
        if (!StringUtils.hasText(rspu.getProductName()) && StringUtils.hasText(productName)) {
            rspu.setProductName(productName.trim());
        }
        if (!StringUtils.hasText(rspu.getDescription()) && StringUtils.hasText(row.getDescription())) {
            rspu.setDescription(row.getDescription().trim());
        }
        // categoryCode / categoryPath 不补不改：分类属共享主数据，非平台身份无权变更
        String primaryStyleName = ExcelRowFields.splitCsv(row.getPositioningLabel()).stream().findFirst().orElse(null);
        if (!StringUtils.hasText(rspu.getPositioningLabel()) && StringUtils.hasText(primaryStyleName)) {
            rspu.setPositioningLabel(ExcelRowValidation.matchPositioning(row, primaryStyleName, dictCache));
        }
        if (!StringUtils.hasText(rspu.getColorPrimaryName()) && StringUtils.hasText(row.getColorPrimaryName())) {
            rspu.setColorPrimaryName(ExcelRowFields.trim(row.getColorPrimaryName()));
        }
        if (!StringUtils.hasText(rspu.getMaterialTags()) && StringUtils.hasText(row.getMaterialTags())) {
            rspu.setMaterialTags(excelBatchCodec.toJson(ExcelRowFields.splitCsv(row.getMaterialTags())));
        }
        if (!StringUtils.hasText(rspu.getSceneTags()) && StringUtils.hasText(row.getSceneTags())) {
            rspu.setSceneTags(excelBatchCodec.toJson(ExcelRowFields.splitCsv(row.getSceneTags())));
        }
        if (!StringUtils.hasText(rspu.getSixDimTags()) && StringUtils.hasText(row.getSixDimTags())
                && !com.rsdp.util.ManualOverrideFields.isActive(rspu.getManualOverrideFields(), "/sixDimTags")) {
            if (StringUtils.hasText(row.getProductTypeCode())
                    && !productTypes.resolveImportCode(rspu.getCategoryCode(), row.getProductTypeCode()).equals(rspu.getProductTypeCode())) {
                throw new BusinessException("二级品类与已有商品不一致，请在商品管理中确认分类后再导入六维标签");
            }
            excelRowValidation.applyImportedSixDim(rspu, row, false);
        }
        if (!StringUtils.hasText(rspu.getReferencePriceBand()) && StringUtils.hasText(row.getReferencePriceBand())) {
            rspu.setReferencePriceBand(row.getReferencePriceBand().trim().toLowerCase());
        }
        if (!StringUtils.hasText(rspu.getProductLevel()) && StringUtils.hasText(row.getProductLevel())) {
            rspu.setProductLevel(ExcelRowValidation.normalizeDictCode(row.getProductLevel(), dictCache.get("factory_level")));
        }
        if (rspu.getWarrantyYears() == null && row.getWarrantyYears() != null) {
            rspu.setWarrantyYears(row.getWarrantyYears());
        }
        if (!StringUtils.hasText(rspu.getKeySpecs()) && StringUtils.hasText(row.getKeySpecs())) {
            rspu.setKeySpecs(ExcelRowFields.trim(row.getKeySpecs()));
        }
        rspu.setUpdatedAt(LocalDateTime.now());
        rspuMapper.updateById(rspu);
        auditLogService.logUpdate("rspu_master", rspu.getRspuId(), oldSnapshot, rspu,
            SecurityOperatorContext.currentUsername());
    }

    /**
     * 生成 RSPU 更新前快照（用于审计日志）。
     * 实体中 JSONB 字段以 String + @JsonRawValue 存储，无法做 Jackson 序列化/反序列化往返，
     * 因此使用浅拷贝（字段均为不可变类型 String/Integer/LocalDateTime 等，浅拷贝即安全）。
     */
    private static RspuMaster snapshotRspu(RspuMaster source) {
        if (source == null) {
            return null;
        }
        RspuMaster snapshot = new RspuMaster();
        BeanUtils.copyProperties(source, snapshot);
        return snapshot;
    }

    /**
     * 重建 rspu_style / rspu_scene 关联。
     *
     * <p>场景侧（2.7）：逐值归一（别名 → 字典码 → 字典名），未命中 scene 字典的值
     * <strong>不插入</strong>（rspu_scene 有到 category_dict 的复合外键，插脏值会 FK 违例
     * 导致整行回滚），采集到 dict_unresolved_value 并记 rowIssue，不阻断建档；
     * 归一后按码去重。风格侧处理保持不变。</p>
     */
    void saveStylesAndScenes(String rspuId, ProductImportRow row,
                                     Map<String, List<CategoryDict>> dictCache, List<String> rowIssues,
                                     BatchImportCache importCache) {
        // 风格支持多值（「中古风,奶油风」「中古风/奶油风」等写法）：
        // 第一个值为主风格，其余为辅风格，均可被风格筛选命中
        List<RspuStyle> styleRows = new ArrayList<>();
        List<String> styleNames = ExcelRowFields.splitCsv(row.getPositioningLabel());
        java.util.Set<String> seenStyleCodes = new java.util.HashSet<>();
        boolean firstStyle = true;
        for (String styleName : styleNames) {
            String styleCode = DictNormalizes.normalizeOrNull(styleName, dictCache.get("style"));
            if (styleCode == null || !seenStyleCodes.add(styleCode)) {
                continue;
            }
            RspuStyle style = new RspuStyle();
            style.setRspuId(rspuId);
            style.setDictType("style");
            style.setStyleCode(styleCode);
            style.setIsPrimary(firstStyle);
            style.setCreatedAt(LocalDateTime.now());
            styleRows.add(style);
            firstStyle = false;
        }
        associationHelper.replaceStyles(rspuId, styleRows, null, false);

        List<RspuScene> sceneRows = new ArrayList<>();
        List<String> sceneCodes = ExcelRowFields.splitCsv(row.getSceneTags());
        java.util.Set<String> seenSceneCodes = new java.util.HashSet<>();
        for (String code : sceneCodes) {
            String sceneCode = ExcelRowValidation.normalizeDictCode("scene", code, dictCache.get("scene"), importCache);
            if (!StringUtils.hasText(sceneCode)) {
                continue;
            }
            if (!ExcelRowValidation.isValidDictCode(sceneCode, dictCache.get("scene"))) {
                // 未归一的场景值不插 rspu_scene（防复合 FK 违例行回滚），采集待治理 + 行级提示（2.7）
                String trimmed = code.trim();
                log.warn("导入场景标签未命中 scene 字典，跳过 rspu_scene 写入，rspuId={}, value={}", rspuId, trimmed);
                rowIssues.add("场景标签未识别: " + trimmed + "，已跳过场景关联写入，待治理归一");
                // 3.4：批次聚合采集（此处为行事务内调用点，随行提交并入/回滚丢弃，对齐原同事务语义）
                importCache.recordUnresolved("scene", trimmed, null, true);
                continue;
            }
            if (!seenSceneCodes.add(sceneCode)) {
                continue;
            }
            RspuScene scene = new RspuScene();
            scene.setRspuId(rspuId);
            scene.setDictType("scene");
            scene.setSceneCode(sceneCode);
            scene.setCreatedAt(LocalDateTime.now());
            sceneRows.add(scene);
        }
        associationHelper.replaceScenes(rspuId, sceneRows, null, false);
    }
}
