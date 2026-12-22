package com.rsdp.service.entry;

import com.rsdp.service.factory.FactoryLeadTimeRuleService;
import com.rsdp.service.product.RskuService;
import com.rsdp.service.product.RspuFactoryMappingService;
import com.rsdp.service.product.RspuVariantService;

import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.request.RskuCreateRequest;
import com.rsdp.dto.request.RspuFactoryMappingRequest;
import com.rsdp.dto.request.RspuVariantCreateRequest;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.FactoryMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.FactoryMasterMapper;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import com.rsdp.supplychain.hash.SnapshotTargetKeys;
import com.rsdp.supplychain.policy.ImportPolicy;
import com.rsdp.supplychain.rsku.QuoteTargetAggregator;
import com.rsdp.supplychain.rsku.SupplierConfigurationKeys;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.PriceBands;
import com.rsdp.util.SizeSpecParser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** 落库工厂关联、变体组合与分档报价，记录每项报价的采纳或拒绝原因。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelSupplyWriter {

    private final RspuVariantService rspuVariantService;
    private final RskuService rskuService;
    private final RspuFactoryMappingService rspuFactoryMappingService;
    private final FactoryLeadTimeRuleService factoryLeadTimeRuleService;
    private final FactoryMasterMapper factoryMasterMapper;
    private final ExcelVariantWriter excelVariantWriter;

    /**
     * 报价侧产品等级兜底（2026-11-05）：行内等级 → 请求默认等级 → 工厂主等级。
     *
     * <p>工厂报价册普遍无等级列（实测沃高批次 92 个产品等级全空），而 RskuService
     * 的等级硬校验（请为产品或变体设置产品等级）会让全批报价静默失败；
     * 工厂主等级兜底与能力声明自洽（主等级必在该厂能力清单内，不会触发未声明拦截）。
     * 兜底生效时记行级问题提示用户在确认导入页设置默认产品等级。</p>
     *
     * @param baseRow             导入行（行内等级优先）
     * @param defaultProductLevel 请求级默认等级
     * @param factoryCode         报价归属工厂（兜底等级来源）
     * @param dictCache           字典缓存
     * @param rowIssues           行级问题收集器
     * @return 有效等级码；全部落空时为 null
     */
    String resolveRskuProductLevel(ProductImportRow baseRow, String defaultProductLevel,
                                           String factoryCode, Map<String, List<CategoryDict>> dictCache,
                                           List<String> rowIssues) {
        if (StringUtils.hasText(baseRow.getProductLevel())) {
            return ExcelRowValidation.normalizeDictCode(baseRow.getProductLevel(), dictCache.get("factory_level"));
        }
        if (StringUtils.hasText(defaultProductLevel)) {
            return defaultProductLevel;
        }
        if (factoryCode != null) {
            FactoryMaster factory = factoryMasterMapper.selectById(factoryCode);
            if (factory != null && StringUtils.hasText(factory.getFactoryLevel())) {
                String fallback = factory.getFactoryLevel().trim();
                rowIssues.add("产品等级未提供，报价按工厂主等级 " + fallback
                    + " 兜底（如需其他等级请在确认导入页设置默认产品等级）");
                return fallback;
            }
        }
        return null;
    }

    VariantRskuOutcome createRspuFactoryMappingAndVariants(String rspuId, Map<String, String> dataRow,
                                                        ProductImportRow baseRow,
                                                        List<PriceColumnInfo> priceColumns,
                                                        ExcelAiMappingRequest request,
                                                        Map<String, List<CategoryDict>> dictCache,
                                                        Long importRowId,
                                                        List<String> rowIssues,
                                                        String defaultProductLevel,
                                                        String defaultMaterialCode,
                                                        BatchImportCache importCache,
                                                        boolean createdNewRspu,
                                                        com.rsdp.supplychain.policy.ImportPolicy importPolicy) {
        String factoryCode = StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode()
            : null;
        String shippingFrom = StringUtils.hasText(request.getDefaultShippingFrom())
            ? request.getDefaultShippingFrom()
            : null;
        String shippingWarehouseId = StringUtils.hasText(request.getShippingWarehouseId())
            ? request.getShippingWarehouseId()
            : null;
        Integer moq = request.getDefaultMoq() != null ? request.getDefaultMoq() : 1;
        String categoryCode = baseRow.getCategoryCode();

        // 创建 RSPU-工厂映射（仅当指定工厂时）；交期行级 Excel 值优先于请求默认值
        if (factoryCode != null) {
            Integer mappingLeadTimeDays = baseRow.getLeadTimeDays() != null
                ? baseRow.getLeadTimeDays()
                : request.getDefaultLeadTimeDays();
            createRspuFactoryMapping(rspuId, factoryCode, shippingWarehouseId, moq,
                mappingLeadTimeDays, importRowId, createdNewRspu);
        }

        // 报价侧产品等级兜底：行内值 → 请求默认 → 工厂主等级（详见 resolveRskuProductLevel）
        String rskuProductLevel = resolveRskuProductLevel(baseRow, defaultProductLevel, factoryCode,
            dictCache, rowIssues);

        String firstVariantId = null;
        List<String> rskuIds = new ArrayList<>();
        // 材质回退仅需复核，报价失败仍走 rowIssues。多规格重复遇到同一提示时只显示一次。
        var materialNotes = new java.util.LinkedHashSet<String>();
        // 本行涉及变体计数（P0-F AttemptItem 计数用）
        int variantCount = 0;
        // 多尺寸文字展开：尺寸/备注文字明确写了 ≥2 个规格时，按"尺寸 × 材质价格列"展开变体；
        // 单规格同样消费解析结果（携带尺寸原文与结构化 dimensions）——
        // 此前单规格走 null 路径，解析出的尺寸被整体丢弃，变体 dimensions 为空；
        // 未识别出规格时 spec 为 null，逐行走原逻辑
        // 明确填写的规格优先，不能把说明里的局部尺寸追加成另一件可售商品。
        String source = baseRow.getDimensionsText();
        List<SizeSpecParser.SizeSpec> parsedSpecs = SizeSpecParser.parse(source);
        boolean multiSize = parsedSpecs.size() >= 2;
        SizeSpecParser.SizeSpec singleSpec = multiSize
            ? null
            : SizeSpecParser.parseFirst(source);
        List<SizeSpecParser.SizeSpec> specLoop = multiSize
            ? parsedSpecs
            : Collections.singletonList(singleSpec);
        if (importCache.specification != null) {
            importCache.measurements=EntryDimensions.parse(source,importCache.specification.unit(),
                dimensionsHeader(request.getMapping()),importCache.specification.sharedPrice());
            specLoop=importCache.measurements.products();
            multiSize=specLoop.size()>1;
            if (importCache.measurements.facts().stream().anyMatch(f -> f.sourceUnit()==null && f.kind().equals("body")))
                materialNotes.add("缺少明确尺寸单位，已保留原文待补");
        }
        if (multiSize) {
            log.info("识别到 {} 个尺寸规格，本行按尺寸展开创建变体：{}", parsedSpecs.size(),
                parsedSpecs.stream().map(SizeSpecParser.SizeSpec::sizeText).toList());
        }
        // 已确认的含税出厂价列用于生成变体和供应报价
        List<PriceColumnInfo> factoryPriceColumns = priceColumns == null ? List.of() : priceColumns;
        // P0-F Attempt 计数（§47.1.5 / §38.1）：报价被拒绝数与 Policy/聚合决策说明
        int quoteRejectedCount = 0;
        List<String> quotePolicyNotes = new ArrayList<>();
        // 为每个选中的 factory 价格列创建变体 + RSKU
        if (importCache.specification!=null && factoryPriceColumns.stream()
                .noneMatch(col -> StringUtils.hasText(dataRow.get(col.getHeader())))) {
            factoryPriceColumns = List.of();
        }
        if (!factoryPriceColumns.isEmpty()) {
            // ---- 阶段一（§38.1）：逐价格列×规格收集 Quote 候选（确定性校验在此完成，
            // 不立即落库——同一 targetRskuKey 的多份 Quote 必须先聚合收敛再 Persist） ----
            List<PendingQuote> pendingQuotes = new ArrayList<>();
            int quoteSeq = 0;
            for (PriceColumnInfo priceColumn : factoryPriceColumns) {
                // 注意：previewRows 中价格列可能 key 存在但 value 为 null，必须先判空再 trim
                String rawPrice = dataRow.get(priceColumn.getHeader());
                String priceText = rawPrice != null ? rawPrice.trim() : "";
                if (!StringUtils.hasText(priceText)) {
                    continue;
                }
                BigDecimal price = importCache.specification == null
                    ? ExcelPriceRules.parseLegacyPrice(priceText)
                    : ExcelPriceRules.parseEntryPrice(priceText);
                if (price == null && importCache.specification != null) {
                    throw new BusinessException("价格列「" + priceColumn.getHeader() + "」请填写单一正数金额");
                }
                if (price == null) {
                    log.warn("价格解析失败，header={}, value={}", priceColumn.getHeader(), priceText);
                    // 行内部分失败对用户可见（多行单元格取首行数字后仍无法解析）
                    String displayValue = priceText.replaceAll("\\R", " ");
                    rowIssues.add("价格列「" + priceColumn.getHeader() + "」价格解析失败："
                        + (displayValue.length() > 30 ? displayValue.substring(0, 30) + "…" : displayValue));
                    continue;
                }

                String materialName = priceColumn.getMaterialName();
                String materialGradeCode = resolveMaterialGradeCode(materialName,
                    dictCache.get("material_grade"), importCache);
                // 材质码尽力解析（别名→字典）；未识别时依次回退行级材质码、行材质标签首值
                // （复用同一字典缓存），覆盖「单列出厂价 + 行材质列有值」场景；
                // 全部落空才降级为原文（material_text）并采集待治理，不阻断变体/报价创建
                String materialCode = resolveMaterialCode(materialName, dictCache.get("material"), importCache);
                String materialText = null;
                if (materialCode == null) {
                    String fallbackMaterialCode = resolveRowLevelMaterialCode(baseRow, dictCache.get("material"),
                        importCache);
                    if (fallbackMaterialCode != null) {
                        materialCode = fallbackMaterialCode;
                        materialNotes.add(StringUtils.hasText(materialName)
                            ? "价格列材质未识别: " + materialName.trim() + "，已回退行级材质 " + fallbackMaterialCode
                            : "价格列无材质名，已回退行级材质 " + fallbackMaterialCode);
                    } else if (defaultMaterialCode != null) {
                        // 行级材质也无法归一时回退请求级默认材质（对齐 defaultProductLevel 模式）
                        materialCode = defaultMaterialCode;
                        materialNotes.add(StringUtils.hasText(materialName)
                            ? "价格列材质未识别: " + materialName.trim() + "，已使用默认材质 " + defaultMaterialCode
                            : "价格列无材质名，已使用默认材质 " + defaultMaterialCode);
                    } else if (StringUtils.hasText(materialName)) {
                        materialText = materialName.trim();
                        materialNotes.add("材质码未识别: " + materialText + "，已按原文保留，待治理归一");
                        // 3.4：批次聚合采集（行事务内调用点，随行提交并入/回滚丢弃）
                        importCache.recordUnresolved("material", materialText, null, true);
                    }
                }

                if (importCache.specification!=null) {
                    String rowMaterial=resolveRowLevelMaterialCode(baseRow,dictCache.get("material"),importCache);
                    materialCode=rowMaterial!=null ? rowMaterial : defaultMaterialCode;
                    materialText=importCache.finish;
                    if (factoryPriceColumns.size()>1 && !StringUtils.hasText(materialName)) materialName=priceColumn.getHeader();
                    if (factoryPriceColumns.size()==1 && !StringUtils.hasText(materialName))
                        materialName=EntryAttributes.rowTier(dataRow);
                    if (StringUtils.hasText(importCache.specification.priceTier())) {
                        if (factoryPriceColumns.size()>1) throw new BusinessException("多个报价列请分别保留原始档位");
                        materialName=importCache.specification.priceTier().strip();
                    }
                }
                // 交期：行级 Excel 值优先，否则按工厂交期规则动态计算（3.4：批次预载规则内存匹配）
                Integer leadTimeDays = baseRow.getLeadTimeDays() != null
                    ? baseRow.getLeadTimeDays()
                    : calculateLeadTime(factoryCode, categoryCode, materialGradeCode,
                        request.getDefaultLeadTimeDays(), importCache);

                // 按尺寸规格展开：多尺寸时同一价格列对每个尺寸各建/复用一个变体并挂 RSKU
                for (SizeSpecParser.SizeSpec spec : specLoop) {
                    // 多尺寸展开时尺寸码不参与（避免所有规格塌缩为同一变体），与 createVariantIfNeeded 语义一致；
                    // 单规格无塌缩风险，保留行级尺寸码
                    String rowSizeCode = !multiSize && (importCache.specification==null || spec==null) && StringUtils.hasText(baseRow.getSizeCode())
                        ? baseRow.getSizeCode() : null;
                    String rowColorCode = StringUtils.hasText(baseRow.getColorCode())
                        ? baseRow.getColorCode() : null;
                    String specSizeText = spec != null ? spec.sizeText() : baseRow.getSizeText();
                    String specDimensionsJson = excelVariantWriter.toDimensionsJson(spec);

                    // §24.1 目标键：与 findExistingVariantId 同一「码或原文」身份口径；
                    // 未指定工厂时不建 RSKU，候选不参与 Quote 聚合（targetRskuKey=null 直落库）
                    String variantKey = SnapshotTargetKeys.variantKeyV1(rowSizeCode, specSizeText,
                        rowColorCode, baseRow.getColorText(), materialCode, materialText);
                    String targetRskuKey = factoryCode != null
                        ? SnapshotTargetKeys.targetRskuKey(variantKey, factoryCode, SupplierConfigurationKeys.BASE)
                        : null;
                    // 导入行内无币种/计价单位/报价日期列，quoteKey 用确定性的列×规格内部键
                    // （仅用于本行聚合与 Issue 定位，不等于 §24.1 完整 quoteKey 语义）
                    String quoteKey = "QUOTE:col=" + priceColumn.getHeader()
                        + ";size=" + (specSizeText == null ? "" : specSizeText)
                        + ";factory=" + factoryCode;
                    // 敏感价格只携带哈希 Ref（§38.1）：同值 Quote 比较材料相等，异值产生冲突分组
                    QuoteTargetAggregator.QuoteComparisonMaterial comparisonMaterial =
                        new QuoteTargetAggregator.QuoteComparisonMaterial(
                            ContentHashes.sha256Hex(price.stripTrailingZeros().toPlainString()
                                .getBytes(StandardCharsets.UTF_8)),
                            null, null, null, null, null, null, moq, null);
                    String sourceRef = "importRow:" + importRowId + ":col:" + priceColumn.getHeader()
                        + ":seq:" + (++quoteSeq);
                    pendingQuotes.add(new PendingQuote(priceColumn, spec, price, materialName, materialCode,
                        materialText, leadTimeDays, rowSizeCode, rowColorCode, specSizeText, specDimensionsJson,
                        variantKey, targetRskuKey, quoteKey, comparisonMaterial, sourceRef));
                }
            }

            // ---- 阶段二（§38.1）：governed 路径按 targetRskuKey 聚合收敛——
            // 同目标多份非等价 Quote 阻断（报价不落库并计数，变体身份照常创建）；
            // 完全等价重复合并为一次写入（info 提示，即使 allowWarnings=false 也不阻断）。
            // legacy 路径（importPolicy == null）维持原逐列直写语义不变。
            List<PendingQuote> persistableQuotes = pendingQuotes;
            if (importPolicy != null) {
                Map<String, PendingQuote> bySourceRef = new HashMap<>();
                List<QuoteTargetAggregator.QuoteInput> quoteInputs = new ArrayList<>();
                for (PendingQuote pq : pendingQuotes) {
                    if (pq.targetRskuKey() == null) {
                        continue;
                    }
                    bySourceRef.put(pq.sourceRef(), pq);
                    quoteInputs.add(new QuoteTargetAggregator.QuoteInput(pq.quoteKey(), pq.targetRskuKey(),
                        pq.variantKey(), factoryCode, SupplierConfigurationKeys.BASE,
                        pq.comparisonMaterial(), pq.sourceRef()));
                }
                QuoteTargetAggregator.AggregationResult aggregation =
                    QuoteTargetAggregator.aggregate(quoteInputs);
                persistableQuotes = new ArrayList<>();
                for (PendingQuote pq : pendingQuotes) {
                    if (pq.targetRskuKey() == null) {
                        persistableQuotes.add(pq);
                    }
                }
                for (QuoteTargetAggregator.AggregatedQuote aggregated : aggregation.persistableQuotes()) {
                    PendingQuote representative = bySourceRef.get(aggregated.representative().sourceRef());
                    if (representative != null) {
                        persistableQuotes.add(representative);
                    }
                }
                for (QuoteTargetAggregator.QuoteIssue issue : aggregation.issues()) {
                    if (issue.isBlocker()) {
                        quoteRejectedCount += issue.partitions().stream()
                            .mapToInt(partition -> partition.sourceRefs().size()).sum();
                        rowIssues.add(issue.code() + ": " + issue.message());
                    } else {
                        quotePolicyNotes.add(issue.code() + ": " + issue.message());
                    }
                }
            }

            // ---- 落库：变体 + RSKU（逐聚合后候选执行原逻辑） ----
            for (PendingQuote pq : persistableQuotes) {
                PriceColumnInfo priceColumn = pq.priceColumn();
                BigDecimal price = pq.price();
                String materialName = pq.materialName();
                String materialCode = pq.materialCode();
                String materialText = pq.materialText();
                Integer leadTimeDays = pq.leadTimeDays();

                // 创建变体：同 RSPU 下"码或原文"组合相同的变体直接复用（如归组的连续模块行），
                // 避免变体属性组合唯一索引冲突导致整行回滚丢价格；
                // 价格列变体携带行级已解析的尺寸/颜色（三码容错解析已在 prepareRow 完成）
                String variantId = excelVariantWriter.findExistingVariantId(rspuId, pq.rowSizeCode(), pq.specSizeText(),
                    pq.rowColorCode(), baseRow.getColorText(), materialCode, materialText, importCache);
                if (variantId == null) {
                    RspuVariantCreateRequest variantRequest = new RspuVariantCreateRequest();
                    importCache.applyStructure(variantRequest);
                    String variantLabel=ExcelVariantWriter.buildVariantDisplayName(pq.specSizeText(),
                        importCache.specification==null?materialName:variantRequest.getStructureLabel());
                    variantRequest.setDisplayName(variantLabel);
                    variantRequest.setSizeCode(pq.rowSizeCode());
                    variantRequest.setSizeText(pq.specSizeText());
                    variantRequest.setDimensions(pq.specDimensionsJson());
                    variantRequest.setColorCode(pq.rowColorCode());
                    variantRequest.setColorText(baseRow.getColorText());
                    variantRequest.setMaterialCode(materialCode);
                    variantRequest.setMaterialText(materialText);
                    variantRequest.setReferencePriceBand(resolvePriceBand(price));
                    variantRequest.setProductLevel(rskuProductLevel);
                    variantRequest.setQuantity(baseRow.getQuantity());
                    // 新建 RSPU 首次建档走录入旁路（跳过 assertCanAccessRspu）；
                    // 更新已有 RSPU 的行不旁路，保留原数据权限校验
                    var variantResponse = createdNewRspu
                        ? rspuVariantService.createVariantForEntry(rspuId, variantRequest)
                        : rspuVariantService.createVariant(rspuId, variantRequest);
                    if (variantResponse == null || !StringUtils.hasText(variantResponse.getVariantId())) {
                        log.warn("为价格列创建变体失败，header={}", priceColumn.getHeader());
                        rowIssues.add("创建变体失败: " + priceColumn.getHeader());
                        continue;
                    }
                    variantId = variantResponse.getVariantId();
                    excelVariantWriter.cacheCreatedVariant(importCache, rspuId, variantId, variantRequest);
                }
                if (variantId!=null && importCache.specification!=null) importCache.entryVariants.add(variantId);
                if (firstVariantId == null) {
                    firstVariantId = variantId;
                }
                variantCount++;

                // 创建/更新 RSKU：按 (rspuId, variantId, factoryCode) upsert——
                // 重复导入（updateIfExists）或同组模块行重复报价时更新价格而非撞唯一索引（P1-2）
                if (factoryCode != null) {
                    RskuCreateRequest rskuRequest = new RskuCreateRequest();
                    rskuRequest.setRspuId(rspuId);
                    rskuRequest.setVariantId(variantId);
                    rskuRequest.setFactoryCode(factoryCode);
                    rskuRequest.setFactoryPrice(price);
                    rskuRequest.setTaxIncluded(true);
                    rskuRequest.setMaterialCode(materialCode);
                    rskuRequest.setMaterialDescription(materialName);
                    if (importCache.specification!=null) {
                        String grade=StringUtils.hasText(materialName)?materialName.strip():null;
                        if (grade!=null && grade.length()>128) throw new BusinessException("报价档名过长，请精简");
                        rskuRequest.setSupplierMaterialGradeText(grade);
                        String key=variantId+"|"+SupplierConfigurationKeys.of(null,grade);
                        BigDecimal prior=importCache.entryPrices.putIfAbsent(key,price);
                        if (prior!=null) {
                            if (prior.compareTo(price)!=0) throw new BusinessException("同一规格和档位存在不同报价，请核对材质或独立配置");
                            rskuIds.add(importCache.entrySupply.get(key));
                            continue;
                        }
                        importCache.currentKey=key;
                    }
                    rskuRequest.setLeadTimeDays(leadTimeDays);
                    rskuRequest.setMoq(moq);
                    rskuRequest.setShippingFrom(shippingFrom);
                    rskuRequest.setShippingWarehouseId(shippingWarehouseId);
                    rskuRequest.setProductLevel(rskuProductLevel);
                    if (importPolicy != null) {
                        // governed 链路（§47.1.5）：报价写库按物化 Policy 的日期/同值条件表决策
                        rskuRequest.setQuotePolicy(importPolicy.quotePolicy());
                        rskuRequest.setQuoteOverrideReason(importPolicy.overrideReason());
                        rskuRequest.setQuotePolicyNotes(quotePolicyNotes);
                    }
                    try {
                        String rskuId = rskuService.upsertRsku(rskuRequest);
                        if (importCache.specification!=null) {
                            if (rskuId==null) throw new BusinessException("报价未能写入");
                            importCache.entrySupply.put(importCache.currentKey,rskuId);
                        }
                        if (StringUtils.hasText(rskuId)) {
                            rskuIds.add(rskuId);
                        }
                    } catch (BusinessException e) {
                        // upsertRsku 已配置 noRollbackFor = BusinessException，
                        // 捕获业务异常后仅跳过当前价格列，不影响同一行其他价格列/变体提交
                        rethrowIfTransactionPoisoned(e);
                        if (importPolicy != null && e.getMessage() != null
                            && e.getMessage().startsWith("QUOTE_")) {
                            // §47.1.5 Quote Policy 冲突（条件表判定）：报价被拒，计 quoteRejectedCount，
                            // 不升级为行失败——变体/RSKU 身份与其他字段写入照常提交
                            quoteRejectedCount++;
                            rowIssues.add("报价策略拒绝: " + priceColumn.getHeader() + " - " + ExcelImportExecution.safeErrorMessage(e));
                        } else {
                            log.warn("为价格列创建/更新 RSKU 失败，header={}", priceColumn.getHeader(), e);
                            rowIssues.add("工厂报价失败: " + priceColumn.getHeader() + " - " + ExcelImportExecution.safeErrorMessage(e));
                        }
                    }
                }
            }
        } else {
            // 没有价格列时创建变体（RSPU + 变体 + 图片，不建 RSKU）：
            // 识别到多尺寸规格时按尺寸各建一个变体，否则维持单默认变体
            for (SizeSpecParser.SizeSpec spec : specLoop) {
                String variantId = excelVariantWriter.createVariantIfNeeded(rspuId, baseRow, dictCache, spec, defaultProductLevel,
                    importCache, createdNewRspu);
                if (variantId!=null && importCache.specification!=null) importCache.entryVariants.add(variantId);
                if (firstVariantId == null) {
                    firstVariantId = variantId;
                }
                if (variantId != null) {
                    variantCount++;
                }
            }
        }

        return new VariantRskuOutcome(firstVariantId, rskuIds, variantCount,
            quoteRejectedCount, List.copyOf(quotePolicyNotes), List.copyOf(materialNotes));
    }

    private void createRspuFactoryMapping(String rspuId, String factoryCode, String shippingWarehouseId,
                                          Integer moq, Integer baseLeadTimeDays, Long importRowId,
                                          boolean createdNewRspu) {
        try {
            RspuFactoryMappingRequest mappingRequest = new RspuFactoryMappingRequest();
            mappingRequest.setRspuId(rspuId);
            mappingRequest.setFactoryCode(factoryCode);
            mappingRequest.setIsPrimary(true);
            mappingRequest.setShippingWarehouseId(shippingWarehouseId);
            mappingRequest.setMoq(moq);
            mappingRequest.setBaseLeadTimeDays(baseLeadTimeDays);
            mappingRequest.setStatus("active");
            // 新建 RSPU 首次建档走录入旁路（跳过 assertCanAccessRspu，该校验依赖已存在的
            // 本厂 RSKU，对刚创建的新 RSPU 必然误伤）；更新已有 RSPU 的行不旁路
            if (createdNewRspu) {
                rspuFactoryMappingService.saveMappingForEntry(mappingRequest);
            } else {
                rspuFactoryMappingService.saveMapping(mappingRequest);
            }
        } catch (BusinessException e) {
            // 已存在则不报错
            rethrowIfTransactionPoisoned(e);
            if (!e.getMessage().contains("已关联此工厂")) {
                log.warn("创建 RSPU-工厂映射失败，rspuId={}, factoryCode={}", rspuId, factoryCode, e);
            }
        }
    }

    /**
     * 事务污染防御：行事务内捕获业务异常继续执行前，若当前事务已被内层代理标记
     * rollback-only（内层 @Transactional 漏配 noRollbackFor），直接以真实原因重抛，
     * 让整行按真实错误失败回滚，避免 commit 时才抛出掩盖根因的 UnexpectedRollbackException。
     *
     * <p>注意：行事务是 PlatformTransactionManager 编程式事务，{@link TransactionAspectSupport
     * #currentTransactionStatus()} 仅对 AOP 代理事务有效，编程式事务下会抛
     * NoTransactionException——此时无法探测污染，直接跳过（根因修复依赖内层方法
     * 正确配置 noRollbackFor）。</p>
     *
     * @param e 被捕获的业务异常
     */
    private static void rethrowIfTransactionPoisoned(BusinessException e) {
        try {
            if (TransactionAspectSupport.currentTransactionStatus().isRollbackOnly()) {
                log.error("行事务已被内层异常标记 rollback-only，以真实原因失败: {}", e.getMessage());
                throw e;
            }
        } catch (NoTransactionException ignored) {
            // 编程式事务无 AOP 事务上下文，跳过污染检查
        }
    }

    private Integer calculateLeadTime(String factoryCode, String categoryCode, String materialGradeCode,
                                      Integer defaultLeadTimeDays, BatchImportCache importCache) {
        if (factoryCode == null) {
            return defaultLeadTimeDays;
        }
        Integer ruleDays = factoryLeadTimeRuleService.calculateLeadTime(importCache.leadTimeRules, categoryCode,
            materialGradeCode, "standard", 1);
        return ruleDays != null ? ruleDays : defaultLeadTimeDays;
    }

    /**
     * 解析价格列材质等级码（4.4：硬编码 switch 迁入字典体系——
     * 别名快照 → material_grade 字典（码忽略大小写/名），未命中返回 null。
     * 既有 9 个中文名与字典 dict_name 一致故行为不变；新增字典项/别名自动生效）。
     *
     * @param materialName   价格列材质名原文
     * @param materialGrades material_grade 字典（批次预载）
     * @param importCache    批次导入缓存（别名内存快照）
     * @return 材质等级码；未命中返回 null
     */
    private static String resolveMaterialGradeCode(String materialName, List<CategoryDict> materialGrades,
                                            BatchImportCache importCache) {
        if (!StringUtils.hasText(materialName) || materialGrades == null) {
            return null;
        }
        String trimmed = materialName.trim();
        String byAlias = importCache.resolveAlias("material_grade", trimmed);
        if (StringUtils.hasText(byAlias)) {
            return byAlias;
        }
        for (CategoryDict dict : materialGrades) {
            if (trimmed.equals(dict.getDictName()) || trimmed.equalsIgnoreCase(dict.getDictCode())) {
                return dict.getDictCode();
            }
        }
        return null;
    }

    private static String resolveMaterialCode(String materialName, List<CategoryDict> materials,
                                       BatchImportCache importCache) {
        if (!StringUtils.hasText(materialName) || materials == null) {
            return null;
        }
        String byAlias = importCache.resolveAlias("material", materialName.trim());
        if (StringUtils.hasText(byAlias)) {
            return byAlias;
        }
        for (CategoryDict dict : materials) {
            if (materialName.equals(dict.getDictName()) || materialName.equals(dict.getDictCode())) {
                return dict.getDictCode();
            }
        }
        return null;
    }

    /**
     * 价格列材质未识别时的行级回退：行级材质码（prepareRow 已完成别名→字典归一）优先，
     * 其次取行材质标签首值经同一材质字典缓存归一（resolveMaterialCode 复用）。
     *
     * @param row         产品导入行
     * @param materials   材质字典缓存（与价格列解析共用）
     * @param importCache 批次导入缓存（别名内存快照）
     * @return 回退材质码；行级亦无可用材质时返回 null
     */
    private static String resolveRowLevelMaterialCode(ProductImportRow row, List<CategoryDict> materials,
                                               BatchImportCache importCache) {
        if (StringUtils.hasText(row.getMaterialCode())) {
            return row.getMaterialCode();
        }
        String firstTag = ExcelRowFields.splitCsv(row.getMaterialTags()).stream().findFirst().orElse(null);
        return resolveMaterialCode(firstTag, materials, importCache);
    }

    private static String resolvePriceBand(BigDecimal price) {
        // 阈值口径收敛 PriceBands（严格小于，与 RSKU 两处一致）
        return PriceBands.of(price);
    }

    /**
     * 变体 + RSKU 创建结果：首个变体 ID + 实际创建成功的 RSKU ID 列表 +
     * P0-F Attempt 计数（报价被拒绝数与 Policy 决策说明）。
     */
    record VariantRskuOutcome(String firstVariantId, List<String> rskuIds,
                                      int variantCount,
                                      int quoteRejectedCount, List<String> quotePolicyNotes, List<String> materialNotes) {
    }

    /**
     * §38.1 聚合前的待落库 Quote 候选：携带落库所需全部上下文（列/规格/价格/材质/交期/
     * 变体身份）与聚合键材料（variantKey / targetRskuKey / quoteKey / 比较材料 / 源坐标）。
     * targetRskuKey 为 null 表示本行未指定工厂、不建 RSKU，候选不参与 Quote 聚合。
     */
    private record PendingQuote(PriceColumnInfo priceColumn, SizeSpecParser.SizeSpec spec, BigDecimal price,
                                String materialName, String materialCode, String materialText,
                                Integer leadTimeDays, String rowSizeCode, String rowColorCode,
                                String specSizeText, String specDimensionsJson,
                                String variantKey, String targetRskuKey, String quoteKey,
                                QuoteTargetAggregator.QuoteComparisonMaterial comparisonMaterial,
                                String sourceRef) {
    }

    static String dimensionsHeader(Map<String,String> mapping) {
        return mapping.entrySet().stream().filter(e -> Arrays.asList(e.getValue().split(",")).contains("dimensions"))
            .map(Map.Entry::getKey).findFirst().orElse("");
    }
}
