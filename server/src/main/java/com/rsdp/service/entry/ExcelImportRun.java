package com.rsdp.service.entry;

import com.rsdp.service.dictionary.DictAliasService;
import com.rsdp.service.product.RspuPriceSummaryService;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportFailure;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ExcelImportAttempt;
import com.rsdp.entity.ExcelImportAttemptItem;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.exception.AttemptLeaseLostException;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import com.rsdp.service.entry.ExcelImportExecution.AttemptContext;
import com.rsdp.service.entry.ExcelImportExecution.AttemptRowContext;
import com.rsdp.service.entry.ExcelPhysicalLayout.PhysicalLayout;
import com.rsdp.service.entry.ExcelRowWriter.ProductGroup;
import com.rsdp.service.entry.ExcelRowWriter.RowResult;
import com.rsdp.service.entry.ExcelWorkbookFiles.EmbeddedImagesResult;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ExcelImageExtractor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 执行已获准的批次，按行追踪进度、汇总失败并回写批次结果。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelImportRun {

    private final ExcelPreviewImages previewImages;
    private final ExcelImportBatchMapper batchMapper;
    private final StorageService storageService;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager transactionManager;
    private final ExcelImportRowService excelImportRowService;
    private final DictAliasService dictAliasService;
    private final RspuPriceSummaryService rspuPriceSummaryService;
    private final ExcelImportAttemptService attemptService;
    private final ExcelBatchCodec excelBatchCodec;
    private final ExcelBatchData excelBatchData;
    private final ExcelCategorySuggestions excelCategorySuggestions;
    private final ExcelPhysicalLayout excelPhysicalLayout;
    private final ExcelPreviewEdits excelPreviewEdits;
    private final ExcelRowWriter excelRowWriter;
    private final ExcelSnapshotGroups excelSnapshotGroups;
    private final ExcelWorkbookFiles excelWorkbookFiles;

    /**
     * 确认导入主流程（批次已抢占为 importing）。
     *
     * @param batch      导入批次
     * @param request    映射确认请求
     * @param mapping    已清洗的字段映射（表头 → 标准字段）
     * <p>主流程只消费一种模型：统一执行输入 {@link RowPreparation}（数据行 + 物理布局 +
     * 行号解析器）与 Attempt 行级治理 {@link AttemptRunTracker}。snapshot 路径直用 confirmed
     * Revision 固化的源行；旧批次（无 Revision）的文本预处理兼容集中在入口
     * {@link #prepareLegacyRows}，tracker 以 NOOP 口径接入。</p>
     *
     * @param attemptCtx P0-F Attempt 治理上下文（snapshot 路径非空，旧路径为 null）
     * @return 导入结果
     */
    ExcelAiImportResult doConfirmImport(ExcelImportBatch batch, ExcelAiMappingRequest request,
                                                Map<String, String> mapping,
                                                List<Map<String, String>> confirmedRows,
                                                AttemptContext attemptCtx,
                                                com.fasterxml.jackson.databind.node.ObjectNode entryActor) {
        List<Map<String, String>> sourceRows = confirmedRows != null ? confirmedRows : excelBatchCodec.loadRawDataRows(batch);
        if (sourceRows.isEmpty()) {
            throw new BusinessException("Excel 数据为空，无法导入");
        }

        // 重新导入（done 批次）前清理上一轮行级结果记录：整体删除比逐行覆盖简单安全，
        // 行记录会按同一批物理行号重建（pending 批次无旧记录，删除为空操作）。
        // 先备份用户在数据清洗页编辑的行级图片覆盖，删除重建后恢复。
        Map<Integer, List<String>> preservedOverrideImages = excelPreviewEdits.preserveRowOverrideImages(batch.getBatchId());
        excelImportRowService.deleteByBatch(batch.getBatchId());

        // 从 storage 读取原始 Excel，提取内嵌图片并重建数据行物理布局（图片锚点行/列对齐用）；
        // 物理布局需先于下填加载：description/materialTags 自由文本列的下填限定在合并单元格范围内（A9）
        EmbeddedImagesResult embeddedImagesResult = excelWorkbookFiles.loadEmbeddedImages(batch);
        Map<String, List<ExcelImageExtractor.EmbeddedImage>> embeddedImages = embeddedImagesResult.images();
        PhysicalLayout physicalLayout = excelPhysicalLayout.loadPhysicalLayout(batch);

        // 统一行准备：snapshot 路径直用 Revision 固化源行；旧批次兼容预处理
        // （下填/单元格修正/组字段聚合/跳过行过滤）集中在 prepareLegacyRows 入口
        RowPreparation preparation = confirmedRows != null
            ? new RowPreparation(sourceRows, physicalLayout,
                (row, rowIndex, ordinal) -> ExcelRowRules.resolveDisplayRowIndex(row, rowIndex) - 1)
            : prepareLegacyRows(sourceRows, request, mapping, physicalLayout);
        List<Map<String, String>> rawDataRows = preparation.rows();
        physicalLayout = preparation.physicalLayout();

        List<PriceColumnInfo> priceColumns = excelBatchCodec.loadPriceColumns(batch);
        List<PriceColumnInfo> selectedPriceColumns = ExcelPriceRules.resolveSelectedPriceColumns(priceColumns, request);

        Map<String, List<CategoryDict>> dictCache = excelBatchData.preloadDicts();
        var sheet = new ExcelRowInput.Sheet(batch, request, mapping,
            excelSnapshotGroups.computeMappingHash(mapping, request.getCategoryMapping()),
            embeddedImages, dictCache, physicalLayout);
        ExcelAiImportResult result = new ExcelAiImportResult();
        result.setBatchId(batch.getBatchId());
        result.setTotalRows(rawDataRows.size());

        List<ExcelAiImportFailure> failures = new ArrayList<>();
        // 图片提取整体失败/截断对用户可见（不再只写日志）；截断原因区分总字节超限与总张数超限
        if (embeddedImagesResult.errorMessage() != null) {
            failures.add(new ExcelAiImportFailure(0, "图片提取失败：" + embeddedImagesResult.errorMessage()));
        } else if (embeddedImagesResult.truncated()) {
            failures.add(new ExcelAiImportFailure(0,
                "部分图片未提取：" + embeddedImagesResult.truncationReason() + "，已保留前部分图片"));
        }
        List<String> rspuIds = new ArrayList<>();
        List<String> taskIds = new ArrayList<>();
        List<ExcelAiImportResult.TaskLink> tasks = new ArrayList<>();
        int skippedCount = 0;
        int failedRowCount = 0;

        // 保存批次级工厂/发货地信息
        ExcelImportExecution.applyBatchFactoryInfo(batch, request);

        // 批次级预加载（消除行循环 N+1）：AI 解析在映射/预览确认阶段已完成，
        // 导入循环内不再调用大模型，行内 externalCode 由映射列 + 复合列拆分确定性得出，
        // 可在循环前收集；身份解析统一走 SupplierIdentityResolutionService
        // （supplier_product_ref 优先 + 受限 legacy fallback，§9 Phase 3），
        // 未命中编码行内 miss 时仍实时单查回填
        BatchImportCache importCache = excelBatchData.preloadBatchCache(rawDataRows, mapping, request);
        importCache.entryActor = entryActor;
        importCache.sourceBatch = batch;
        // 3.4 批次级预载续：字典别名（category/size/color/material/scene）与工厂交期规则
        // 各一把查询进内存，行内别名解析/交期匹配不再逐值/逐行查库
        importCache.aliasByType.putAll(ExcelBatchData.safeAliases(dictAliasService.loadAliases(
            List.of("category", "size", "color", "material", "scene", "material_grade"))));
        importCache.leadTimeRules = excelBatchData.preloadLeadTimeRules(request);

        int rowIndex = 1; // 第 1 行为表头
        int dataRowOrdinal = 0;
        ProductGroup currentGroup = null;

        // P0-F（§49.2/§50.2）：Attempt 行级治理状态（行 → AttemptItem 映射、组生命周期、
        // 心跳、终态物化）封装进 tracker；旧批次（attemptCtx=null）为 NOOP 口径，
        // 主流程不感知两套状态
        AttemptRunTracker attemptTracker = new AttemptRunTracker(attemptCtx, rawDataRows);
        int attemptLoopOrdinal = 0;

        // 3.4：价格投影延迟重算作用域——行内 RSKU upsert 触发的 recalculate 只登记 RSPU ID 去重，
        // 作用域关闭（行循环结束/异常逃逸）时按 RSPU 去重统一重算一次，投影最终结果与逐次重算一致
        try (RspuPriceSummaryService.DeferralScope ignored = rspuPriceSummaryService.openDeferralScope()) {
            try {
                for (Map<String, String> dataRow : rawDataRows) {
                    rowIndex++;
                    // 数据行物理行号：优先取重建结果（与 previewRows 顺序一一对应），缺失回退旧换算
                    Integer physicalRowIndex = preparation.resolvePhysicalRowIndex(dataRow, rowIndex, dataRowOrdinal);
                    dataRowOrdinal++;
                    // 失败明细使用 Excel 物理行号（0-based +1），缺失时回退旧的序号换算
                    int displayRowIndex = physicalRowIndex != null ? physicalRowIndex + 1 : rowIndex;

                    // P0-F：AttemptItem 组生命周期——组切换时 beginGroup（SELECT FOR UPDATE；
                    // 终态组 = Recovery 重放，跳过不重复建数据，§50.2 Commit 后崩溃场景）+ 心跳续约；
                    // 旧批次 tracker 为 NOOP，attemptGroupId 恒为 null
                    String attemptGroupId = attemptTracker.enterRow(attemptLoopOrdinal);
                    boolean attemptLastRow = attemptTracker.isLastRowOfGroup(attemptLoopOrdinal);
                    attemptLoopOrdinal++;
                    Long importRowId = null;
                    try {
                        // 行级记录与失败明细统一使用 Excel 物理行号（+1 转 1-based 展示口径）；
                        // 物理行号单调递增，不撞 (batch_id, excel_row_number) 唯一约束（P2-4）
                        Map<String, String> mappedFields = new HashMap<>();
                        for (Map.Entry<String, String> entry : mapping.entrySet()) {
                            String fields = entry.getValue();
                            if (StringUtils.hasText(fields)) {
                                String value = dataRow.get(entry.getKey());
                                for (String field : fields.split(",")) {
                                    if (StringUtils.hasText(field)) {
                                        mappedFields.put(field.trim(), value);
                                    }
                                }
                            }
                        }
                        List<String> selectedPriceHeaders = selectedPriceColumns.stream()
                            .map(PriceColumnInfo::getHeader).toList();
                        // 新模式（SINGLE/MIXED）清洗页提交的行级最终品类（§17：后端只认 rowCategorySelections）；
                        // 最终值写入行记录 mapped_fields 快照（不为此前给 excel_import_row 加字段）
                        String rowCategorySelection = request.getRowCategorySelections() != null
                            ? request.getRowCategorySelections().get(displayRowIndex)
                            : null;
                        if (request.getCategoryMode() != null && StringUtils.hasText(rowCategorySelection)) {
                            mappedFields.put("categoryCode", rowCategorySelection);
                        }
                        importRowId = excelImportRowService.initRow(batch.getBatchId(), displayRowIndex, "product", dataRow, null,
                            mappedFields, selectedPriceHeaders);
                        // 恢复数据清洗页编辑的行级图片覆盖
                        List<String> preservedImages = preservedOverrideImages.get(displayRowIndex);
                        if (preservedImages != null && !preservedImages.isEmpty()) {
                            excelImportRowService.updateImageOverrides(importRowId, preservedImages);
                        }
                        // P0-F（§50.2）：Recovery 重放——终态组的行直接跳过，不重复建数据
                        if (attemptTracker.isCurrentGroupTerminal() && attemptGroupId != null) {
                            excelImportRowService.markSkipped(importRowId, "该组在上次执行已完成（Attempt 重放跳过）");
                            continue;
                        }
                        // P0-F（§50.2 重跑）：组重跑时上轮已提交的行不重做领域写入（避免重复建
                        // 变体/报价/图片/审计），仅恢复组上下文——后续模块行（如上轮失败的行）
                        // 经 sameProduct 挂靠回该产品继续补齐缺失的变体与报价
                        AttemptRunTracker.RecoveredRow recovered =
                            attemptTracker.recoveredRow(attemptGroupId, displayRowIndex);
                        if (recovered != null) {
                            excelImportRowService.markSkipped(importRowId, "上轮已提交（Attempt 恢复跳过）");
                            currentGroup = new ProductGroup();
                            currentGroup.externalCode = recovered.groupKey();
                            currentGroup.rspuId = recovered.rspuId();
                        } else {
                            AttemptRowContext attemptRow = attemptTracker.rowContext(attemptGroupId, attemptLastRow);
                            var input = new ExcelRowInput(sheet, dataRow, selectedPriceColumns, rowIndex, importRowId,
                                physicalRowIndex, currentGroup, importCache, rowCategorySelection, attemptRow);
                            RowResult rowResult = excelRowWriter.processRowInTransaction(input);
                            if (rowResult.rspuId() != null) {
                                // 行内部分失败（如某价格列 RSKU 创建失败）不吞掉：记入批次失败明细，用户可见。
                                // 必须先于 markSuccess 追加：markSuccess 抛异常时行落入 catch 记失败，
                                // 这些真实行级问题（如 RSKU 创建失败原因）不应随之丢失（2026-09-12 冒烟实测暴露）
                                for (String issue : rowResult.issues()) {
                                    failures.add(new ExcelAiImportFailure(displayRowIndex, issue));
                                }
                                excelImportRowService.markSuccess(importRowId, rowResult.rspuId(), rowResult.variantId(),
                                    rowResult.rskuIds(), rowResult.imageCount(), rowResult.imageAssetIds(), rowResult.taskId());
                                for (String note : rowResult.reviewNotes()) {
                                    failures.add(new ExcelAiImportFailure(displayRowIndex, note, true));
                                }
                                // 成功计数（rspuIds）必须在 markSuccess 之后累加：
                                // 否则 markSuccess 失败时同一行同时计入成功与失败（冒烟实测曾出现 success=2/failed=2）
                                rspuIds.add(rowResult.rspuId());
                                // 行提交成功后更新产品组状态（回滚行不影响组）
                                // update 模式命中已有 RSPU 的行（createdNewRspu=false 但型号与当前组不同）
                                // 同样开启新组，否则同一产品的后续模块行会对照上一组的 externalCode，
                                // 分组失效 → 每个模块行重复建 AI 任务、重复 updateExistingRspu（0.2 修复）
                                if (rowResult.createdNewRspu() || currentGroup == null
                                        || !Objects.equals(rowResult.groupKey(), currentGroup.externalCode)) {
                                    currentGroup = new ProductGroup();
                                    currentGroup.externalCode = rowResult.groupKey();
                                    currentGroup.rspuId = rowResult.rspuId();
                                    currentGroup.hasPrimaryImage = rowResult.primaryImageSaved();
                                    currentGroup.hasAiTask = rowResult.taskId() != null;
                                    if (rowResult.imageHashes() != null) {
                                        currentGroup.storedImageHashes.addAll(rowResult.imageHashes());
                                    }
                                } else {
                                    currentGroup.hasPrimaryImage |= rowResult.primaryImageSaved();
                                    currentGroup.hasAiTask |= rowResult.taskId() != null;
                                    if (rowResult.imageHashes() != null) {
                                        currentGroup.storedImageHashes.addAll(rowResult.imageHashes());
                                    }
                                }
                            } else if (rowResult.skipped()) {
                                skippedCount++;
                                excelImportRowService.markSkipped(importRowId, rowResult.skipReason());
                            }
                            if (rowResult.taskId() != null) {
                                taskIds.add(rowResult.taskId());
                                if (rowResult.rspuId() != null) {
                                    tasks.add(new ExcelAiImportResult.TaskLink(rowResult.taskId(), rowResult.rspuId()));
                                }
                            }
                        }
                    } catch (AttemptLeaseLostException e) {
                        // 租约易主：不计入行失败，直接中止（executeImport 安静收尾）
                        throw e;
                    } catch (BusinessException e) {
                        failedRowCount++;
                        failures.add(new ExcelAiImportFailure(displayRowIndex, e.getMessage()));
                        if (importRowId != null) {
                            excelImportRowService.markFailed(importRowId, "validate_or_create", e.getMessage());
                        }
                        // P0-F（§31）：确定性业务失败累计进 AttemptItem（独立事务——行事务已回滚）；
                        // 组末行同事务物化组终态 rejected/partial
                        attemptTracker.recordRowFailure(attemptGroupId, displayRowIndex, e.getMessage(),
                            true, attemptLastRow);
                    } catch (Exception e) {
                        failedRowCount++;
                        log.error("Excel AI 导入行处理异常，rowIndex={}", rowIndex, e);
                        failures.add(new ExcelAiImportFailure(displayRowIndex, "系统异常: " + ExcelImportExecution.safeErrorMessage(e)));
                        if (importRowId != null) {
                            excelImportRowService.markFailed(importRowId, "system", e.getMessage());
                        }
                        // P0-F（§31/§49.2.1）：技术失败 —— AttemptItem 记 failed（可重试）
                        attemptTracker.recordRowFailure(attemptGroupId, displayRowIndex, ExcelImportExecution.safeErrorMessage(e),
                            false, attemptLastRow);
                    }
                    attemptTracker.completeGroup(attemptGroupId, attemptLastRow);
                    // 批次心跳（3.2）：逐行刷新 updated_at（条件更新仅命中 importing，代价远低于行内图片处理），
                    // 防止长导入在后台执行期间被 reapStaleImporting 误判僵死误收割；心跳失败不阻断导入
                    try {
                        batchMapper.touchImporting(batch.getBatchId());
                    } catch (Exception heartbeatError) {
                        log.warn("导入批次心跳刷新失败，batchId={}", batch.getBatchId(), heartbeatError);
                    }
                }
            } finally {
                // 3.4：批次末聚合落库未归一值采集（finally 保证异常中断时已提交行的采集不丢失，
                // 与原逐条实时落库的可见性一致）；采集失败绝不阻断导入
                excelBatchData.flushUnresolvedValuesQuietly(importCache);
            }
        }

        // 口径说明（评估后保持现状）：rspuIds 按「成功处理行」逐行记录，同组模块行会重复同一 RSPU ID，
        // 因此 successCount 语义 = 成功处理行数（与 skippedCount/failedCount 对齐、与前端「成功 N 行」展示一致），
        // 而非去重后的新建产品数；tasks 配对独立构建，不依赖 rspuIds 的重复项，无需去重。
        result.setSuccessCount(rspuIds.size());
        result.setFailedCount(failedRowCount);
        result.setSkippedCount(skippedCount);
        result.setRspuIds(rspuIds);
        result.setTaskIds(taskIds);
        result.setTasks(tasks);
        result.setFailures(failures);

        // P0-F（§49.2.3）：Attempt outcome 汇总与批次结果写回同一事务（tracker 封装）；
        // Attempt 治理路径的批次计数/失败明细从 AttemptItem 终态聚合（权威口径，
        // Recovery 续跑时含此前已提交组的计数，本次运行的行级计数只是增量）；
        // 旧批次 tracker 为 NOOP，直写批次结果
        boolean importFinalized = attemptTracker.finalizeOutcome(batch, request, result);
        if (importFinalized) {
            // 别名自学习：用户确认的品类映射写回别名库，后续导入直接命中，不再调 AI
            excelCategorySuggestions.learnCategoryAliases(request, importCache);
            // 导入完成：清理数据清洗阶段的全部临时文件（preview-images 前缀残留 + tmpdir 行图缓存）
            // Attempt 未完成/租约易主时不清理：接管方续跑仍需要清洗期临时文件
            try {
                previewImages.cleanBatch(storageService, batch.getBatchId());
            } catch (Exception e) {
                log.warn("清理导入临时文件失败，batchId={}", batch.getBatchId(), e);
            }
        }
        return result;
    }

    /**
     * 旧批次（无 confirmed Revision）行准备兼容入口：从批次 {@code preview_rows} 文本重做
     * 预处理——型号/品名列下填（纵向合并单元格语义）、单元格修正、组字段聚合、跳过行过滤
     * （含物理布局同步收缩），转换为与 snapshot 路径一致的统一执行输入。
     * snapshot 路径的行已在 Revision 中固化上述全部修正，不经过本方法。
     *
     * @param sourceRows     批次 preview_rows 原始数据行
     * @param request        映射确认请求（previewEdits / skipRows 来源）
     * @param mapping        已清洗的字段映射
     * @param physicalLayout 物理布局（原始文件读取失败时为 null，后续逻辑均有 null 兜底）
     * @return 统一执行输入
     */
    private static RowPreparation prepareLegacyRows(List<Map<String, String>> sourceRows,
                                             ExcelAiMappingRequest request,
                                             Map<String, String> mapping,
                                             PhysicalLayout physicalLayout) {
        // 型号/品名列向下填充（纵向合并单元格语义，模块行继承上行型号）；
        // description/materialTags 仅在各自列的合并单元格范围内下填，无合并信息时不下填（防整列污染无关行）
        ExcelRowCleaning.forwardFillKeyColumns(sourceRows, mapping, physicalLayout);
        // 旧批次兼容：只有未走 Revision 的请求仍在执行时应用单元格修正。
        ExcelRowCleaning.applyPreviewEdits(sourceRows, request.getPreviewEdits());
        ExcelRowCleaning.propagateGroupFields(sourceRows, mapping, physicalLayout);

        // 应用用户在「导入前全量预览」中标记的跳过行（1-based 物理行号）。
        // 在 propagateGroupFields 之后过滤，确保组内字段聚合不受跳过行影响。
        if (request.getSkipRows() != null && !request.getSkipRows().isEmpty()) {
            Set<Integer> skipRowSet = new HashSet<>(request.getSkipRows());
            List<Map<String, String>> filteredRows = new ArrayList<>();
            List<Integer> filteredPhysicalIndexes = new ArrayList<>();
            for (int i = 0; i < sourceRows.size(); i++) {
                Map<String, String> row = sourceRows.get(i);
                String rowIndexStr = row.get("__rowIndex__");
                int displayRowIndex = StringUtils.hasText(rowIndexStr) ? Integer.parseInt(rowIndexStr) : (i + 2);
                if (!skipRowSet.contains(displayRowIndex)) {
                    filteredRows.add(row);
                    if (physicalLayout != null && i < physicalLayout.dataRowPhysicalIndexes().size()) {
                        filteredPhysicalIndexes.add(physicalLayout.dataRowPhysicalIndexes().get(i));
                    }
                }
            }
            sourceRows = filteredRows;
            // 原始文件读取失败时 physicalLayout 为 null，不得解引用重建
            if (physicalLayout != null) {
                physicalLayout = new PhysicalLayout(filteredPhysicalIndexes, physicalLayout.imageColumns(),
                    physicalLayout.minDataColumn(), physicalLayout.maxDataColumn(),
                    physicalLayout.imageMergedGroups(), physicalLayout.sheetName(),
                    physicalLayout.orderedHeaders(), physicalLayout.mergedRangesByHeader(), physicalLayout.photoBlocks(),
                    physicalLayout.swatchColumns());
            }
        }
        List<Map<String, String>> rows = sourceRows;
        PhysicalLayout rowLayout = physicalLayout;
        return new RowPreparation(rows, rowLayout,
            (row, rowIndex, ordinal) -> rowLayout != null && ordinal < rowLayout.dataRowPhysicalIndexes().size()
                ? rowLayout.dataRowPhysicalIndexes().get(ordinal) : null);
    }

    /**
     * P0-F（§49.2.3）：done Attempt 的物化结果回写批次结果——计数与失败明细以
     * AttemptItem 终态聚合为准（含 Recovery 续跑前已提交组的计数）。
     */
    void applyAttemptOutcomeToResult(ExcelImportAttempt doneAttempt, ExcelAiImportResult result) {
        try {
            JsonNode summary = objectMapper.readTree(doneAttempt.getResultSummary());
            result.setSuccessCount(summary.path("rowsSucceeded").asInt(result.getSuccessCount()));
            result.setFailedCount(summary.path("rowsFailed").asInt(result.getFailedCount()));
            result.setSkippedCount(summary.path("rowsSkipped").asInt(result.getSkippedCount()));
            // 失败明细（2026-11-05 修复空心成功）：行级问题（报价失败/图片尺寸被拒等
            // rowIssues，行号>0）与批次级问题（行号 0）全部保留，再并入 AttemptItem 聚合的
            // 行级失败（按 行号+原因 去重）；失败计数维持 Attempt 权威口径，不被问题明细撑大
            List<ExcelAiImportFailure> aggregated = new ArrayList<>(result.getFailures());
            Set<String> existingKeys = aggregated.stream()
                .map(f -> f.getRowIndex() + "|" + f.getReason())
                .collect(Collectors.toSet());
            for (ExcelAiImportFailure itemFailure : attemptService.aggregateItemFailures(doneAttempt.getAttemptId())) {
                String key = itemFailure.getRowIndex() + "|" + itemFailure.getReason();
                if (existingKeys.add(key)) {
                    aggregated.add(itemFailure);
                }
            }
            result.setFailures(aggregated);
        } catch (Exception e) {
            log.warn("应用 Attempt outcome 汇总失败（保留行级计数）: attemptId={}",
                doneAttempt.getAttemptId(), e);
        }
    }

    private void updateBatchResult(ExcelImportBatch batch, ExcelAiMappingRequest request, ExcelAiImportResult result) {
        ExcelImportExecution.applyBatchFactoryInfo(batch, request);
        batch.setStatus("done");
        batch.setSuccessCount(result.getSuccessCount());
        batch.setFailedCount(result.getFailedCount());
        batch.setProcessedAt(LocalDateTime.now());
        batch.setUpdatedAt(LocalDateTime.now());
        try {
            batch.setFailures(objectMapper.writeValueAsString(result.getFailures()));
        } catch (Exception e) {
            log.warn("序列化失败明细失败，batchId={}", batch.getBatchId(), e);
        }
        batchMapper.updateById(batch);
    }

    /**
     * 统一执行输入（行准备结果）：最终参与导入的数据行、与行对齐的物理布局
     * （旧批次跳过行过滤后同步收缩；原始文件读取失败时为 null）及行物理行号解析器。
     * snapshot 路径与旧批次路径各自在 {@link #doConfirmImport} 入口构建，
     * 主流程只消费本模型，不再感知两套行来源。
     */
    private record RowPreparation(List<Map<String, String>> rows, PhysicalLayout physicalLayout,
                                  PhysicalRowIndexResolver rowIndexResolver) {

        /**
         * 解析数据行的 Excel 物理行号（0-based）。
         *
         * @param row           数据行
         * @param rowIndex      行序号回退值（第 1 行为表头，首数据行为 2）
         * @param dataRowOrdinal 数据行在 rows 中的 0-based 序号
         * @return 物理行号；不可得时为 null
         */
        Integer resolvePhysicalRowIndex(Map<String, String> row, int rowIndex, int dataRowOrdinal) {
            return rowIndexResolver.resolve(row, rowIndex, dataRowOrdinal);
        }
    }

    /**
     * 行物理行号解析器：snapshot 路径从 Revision 固化源行的 {@code __rowIndex__} 解析；
     * 旧批次从（可能随跳过行过滤收缩的）物理布局按下标取。
     */
    @FunctionalInterface
    private interface PhysicalRowIndexResolver {
        Integer resolve(Map<String, String> row, int rowIndex, int dataRowOrdinal);
    }

    /**
     * P0-F Attempt 行级治理 tracker（§49.2/§50.2）：封装行 → AttemptItem（Group）映射预计算、
     * 组生命周期（beginGroup / 终态组判定 / 心跳）、Issue Target 过滤、行级终态记录与
     * 批次末 outcome 汇总。旧批次（无 Attempt）以 {@code ctx == null} 构造，
     * 全部方法退化为 NOOP（组 ID 恒 null），主流程不感知两套状态。
     */
    private final class AttemptRunTracker {

        private final AttemptContext ctx;
        /** 行（rawDataRows 下标）→ AttemptItem 组 ID；旧批次为空列表。 */
        private final List<String> rowGroupIds;
        /** 组末行标记：「领域写入与 AttemptItem 终态同事务」的终态物化时机。 */
        private final List<Boolean> lastRowFlags;
        private String currentGroupId;
        private ExcelImportAttemptItem currentItem;
        private boolean currentGroupTerminal;

        AttemptRunTracker(AttemptContext ctx, List<Map<String, String>> rows) {
            this.ctx = ctx;
            if (ctx == null) {
                this.rowGroupIds = List.of();
                this.lastRowFlags = List.of();
                return;
            }
            List<String> groupIds = new ArrayList<>(rows.size());
            for (int i = 0; i < rows.size(); i++) {
                int displayIdx = ExcelRowRules.resolveDisplayRowIndex(rows.get(i), i + 2);
                groupIds.add(ctx.groupIdByRowIndex().get(displayIdx));
            }
            this.rowGroupIds = groupIds;
            List<Boolean> flags = new ArrayList<>(groupIds.size());
            for (int i = 0; i < groupIds.size(); i++) {
                String gid = groupIds.get(i);
                boolean last = gid != null && (i == groupIds.size() - 1
                    || !gid.equals(groupIds.get(i + 1)));
                flags.add(last);
            }
            this.lastRowFlags = flags;
        }

        /**
         * 行进入：组切换时 beginGroup（SELECT FOR UPDATE；终态组 = Recovery 重放，
         * §50.2 Commit 后崩溃场景）并心跳续约（lease 易主时返回 false，不阻断当前行——
         * 行内计数更新经 AttemptItem 状态条件兜底，见 applyRowOutcome 的 status='running' 守卫）。
         *
         * @param ordinal 数据行 0-based 序号
         * @return 当前行所属组 ID；旧批次恒为 null
         */
        String enterRow(int ordinal) {
            if (ctx == null) {
                return null;
            }
            String gid = rowGroupIds.get(ordinal);
            if (!Objects.equals(gid, currentGroupId)) {
                currentGroupId = gid;
                currentItem = null;
                currentGroupTerminal = false;
                if (gid != null) {
                    if (attemptService.beginGroup(ctx.attempt().getAttemptId(), gid, ctx.taskId())) {
                        currentItem = attemptService.getItem(ctx.attempt().getAttemptId(), gid);
                    } else {
                        currentGroupTerminal = true;
                    }
                }
            }
            // §49.1：心跳发现租约易主立即中止（返回 false = lease_owner 已非本 Worker）
            if (!attemptService.heartbeat(ctx.attempt().getAttemptId(), ctx.taskId())) {
                throw new AttemptLeaseLostException(ctx.attempt().getAttemptId(), ctx.taskId());
            }
            return gid;
        }

        /** 当前行是否组末行（旧批次恒 false）。 */
        boolean isLastRowOfGroup(int ordinal) {
            return ctx != null && lastRowFlags.get(ordinal);
        }

        /** 当前组是否已终态（Recovery 重放跳过）；旧批次恒 false。 */
        boolean isCurrentGroupTerminal() {
            return currentGroupTerminal;
        }

        /**
         * 恢复行判定（§50.2 重跑）：组重跑时上轮已提交的行不重做领域写入，
         * 仅返回其 rspuId/groupKey 供调用方恢复组上下文（模块行继续挂靠），
         * 区分「导入前已存在」（不在清单，走原有已存在分支）与「本 Attempt 已创建」。
         *
         * @return 命中恢复清单返回行信息；否则 null
         */
        RecoveredRow recoveredRow(String groupId, int displayRowIndex) {
            if (ctx == null || groupId == null || currentItem == null) {
                return null;
            }
            try {
                for (JsonNode r : objectMapper.readTree(currentItem.getResultSummary())
                        .path("recoveredRows")) {
                    if (r.path("row").asInt(-1) == displayRowIndex && r.path("rspuId").isTextual()) {
                        return new RecoveredRow(r.path("rspuId").asText(),
                            r.path("groupKey").asText(null));
                    }
                }
            } catch (Exception e) {
                log.warn("解析 AttemptItem 恢复清单失败，按未恢复处理: groupId={}", groupId, e);
            }
            return null;
        }

        /** 恢复行信息：上轮已提交行产出的 RSPU 与组键。 */
        record RecoveredRow(String rspuId, String groupKey) {
        }

        /** 构建行级 Attempt 上下文；旧批次、无组行或终态组返回 null。 */
        AttemptRowContext rowContext(String groupId, boolean lastRow) {
            if (ctx == null || groupId == null || currentItem == null) {
                return null;
            }
            return new AttemptRowContext(ctx.attempt().getAttemptId(), groupId,
                currentItem, lastRow, ctx.policy(), ctx.taskId());
        }

        /**
         * 记录行失败（§31/§49.2.1：业务失败 rejected/partial，技术失败 failed 可重试）；
         * 旧批次、无组行、终态组为 NOOP。
         */
        void recordRowFailure(String groupId, int displayRowIndex, String message,
                              boolean businessFailure, boolean lastRow) {
            if (ctx == null || groupId == null || currentGroupTerminal) {
                return;
            }
            attemptService.recordRowFailure(ctx.attempt().getAttemptId(), groupId,
                displayRowIndex, message, businessFailure, lastRow, ctx.taskId());
        }

        /** 所有非终态组的末行都经过此处，包括恢复跳过行。 */
        void completeGroup(String groupId, boolean lastRow) {
            if (ctx != null && groupId != null && !currentGroupTerminal && lastRow) {
                attemptService.completeGroup(ctx.attempt().getAttemptId(), groupId, ctx.taskId());
            }
        }

        /**
         * 批次末 outcome 汇总与批次结果写回（§49.2.3）：Attempt 路径 finalize 与
         * {@link #updateBatchResult} 同事务；旧批次直写批次结果。
         *
         * <p>只有 Attempt 确认完成（本 Worker finalize 成功，或并发接管方已完成、
         * 重放其存储口径）才同步批次为 done；Attempt 未完成或租约已易主时批次保持
         * importing，由接管方续跑收尾或收割器复位——不把未完成导入标记为完成。</p>
         *
         * @return true = 批次结果已写回（导入完成）；false = Attempt 未完成/租约易主
         */
        boolean finalizeOutcome(ExcelImportBatch batch, ExcelAiMappingRequest request,
                                ExcelAiImportResult result) {
            if (ctx == null) {
                updateBatchResult(batch, request, result);
                return true;
            }
            final boolean[] completed = {false};
            new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                java.util.Optional<ExcelImportAttempt> done = attemptService.finalizeAttemptIfComplete(
                    ctx.attempt().getAttemptId(), ctx.taskId());
                if (done.isEmpty()) {
                    ExcelImportAttempt current = attemptService.getAttempt(ctx.attempt().getAttemptId());
                    if (current != null && ExcelImportAttempt.STATUS_DONE.equals(current.getStatus())) {
                        // 并发接管方已完成：重放其存储口径同步批次
                        done = java.util.Optional.of(current);
                    }
                }
                if (done.isPresent()) {
                    applyAttemptOutcomeToResult(done.get(), result);
                    updateBatchResult(batch, request, result);
                    completed[0] = true;
                } else {
                    log.warn("Attempt 未完成或租约已易主，批次保持 importing 等待续跑: attemptId={}",
                        ctx.attempt().getAttemptId());
                }
            });
            return completed[0];
        }
    }
}
