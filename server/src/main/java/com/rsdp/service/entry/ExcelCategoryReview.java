package com.rsdp.service.entry;

import com.rsdp.service.dictionary.DictService;

import static com.rsdp.service.entry.ExcelAiImportService.EXCEL_NORMALIZER_VERSION;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.CategoryMode;
import com.rsdp.dto.request.ExcelAiCategoryRevisionRequest;
import com.rsdp.dto.request.ExcelAiClassifyCategoriesRequest;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiCategoryRevisionResponse;
import com.rsdp.dto.response.ExcelAiClassifyCategoriesResponse;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportPreviewRevision;
import com.rsdp.entity.ExcelImportProductGroup;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.PreviewRevisionConflictException;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.entry.ExcelPhysicalLayout.PhysicalLayout;
import com.rsdp.service.entry.ExcelSnapshotGroups.SnapshotGroupsBuild;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 执行逐组品类复核并校验已确认的快照。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelCategoryReview {

    private final ExcelImportBatchMapper batchMapper;
    private final DictService dictService;
    private final ObjectMapper objectMapper;
    private final ExcelImportPreviewSnapshotService previewSnapshotService;
    private final ExcelBatchCodec excelBatchCodec;
    private final ExcelCategoryCodes excelCategoryCodes;
    private final ExcelCategorySuggestions excelCategorySuggestions;
    private final ExcelPhysicalLayout excelPhysicalLayout;
    private final ExcelSnapshotGroups excelSnapshotGroups;

    // 新任务只提交优先项，快照仍记录本次可用的完整字典范围。旧批次沿用显式候选集。
    private static List<String> mixedCandidates(ExcelImportBatch batch, List<String> requested,
                                                List<CategoryDict> categories) {
        List<String> codes = requested;
        if ("entry_draft".equals(batch.getStatus())) {
            if (categories.size() < 2) throw new BusinessException("启用的商品品类不足两个，请检查品类字典或选用单一品类");
            codes = new ArrayList<>();
            if (requested != null) codes.addAll(requested);
            // listByType 已过滤停用项及当前环境不开放的扩展品类。
            for (var category : categories) codes.add(category.getDictCode());
        }
        ExcelSnapshotGroups.normalizeCategoryPolicy(CategoryMode.MIXED, null, codes, categories);
        List<String> normalized = ExcelSnapshotGroups.normalizeCandidates(codes);
        if (normalized.size() < 2) throw new BusinessException("混合品类导入请至少选择两个不同的商品品类");
        return normalized;
    }

    ExcelAiClassifyCategoriesResponse classifyRowCategories(String batchId,
                                                                   ExcelAiClassifyCategoriesRequest request) {
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        CategoryMode mode = request.getMode();
        if (mode == null) {
            throw new BusinessException("导入方式不能为空");
        }
        List<CategoryDict> categories = ExcelBatchData.safeList(dictService.listByType("category"));
        String singleDefaultCategory = null;
        Set<String> candidateSet = new LinkedHashSet<>();
        if (mode == CategoryMode.SINGLE) {
            if (!StringUtils.hasText(request.getCategoryHint())
                || !ExcelRowValidation.isValidDictCode(request.getCategoryHint().trim().toUpperCase(), categories)) {
                throw new BusinessException("请选择默认商品品类");
            }
            singleDefaultCategory = request.getCategoryHint().trim().toUpperCase();
        } else {
            candidateSet.addAll(mixedCandidates(batch, request.getCandidateCategoryCodes(), categories));
        }

        // 映射优先取请求中用户确认的字段映射，缺省回退批次预览时保存的映射
        Map<String, String> mapping = request.getMapping() != null && !request.getMapping().isEmpty()
            ? ExcelHeaderMapping.sanitizeMapping(request.getMapping())
            : excelBatchCodec.loadColumnMapping(batch);
        List<Map<String, String>> rows = excelBatchCodec.loadRawDataRows(batch);
        ExcelAiClassifyCategoriesResponse response = new ExcelAiClassifyCategoriesResponse();
        if (rows.isEmpty()) {
            return response;
        }
        // 复用正式导入的纵向合并分组规则，保证人工选定品类能应用到同组变体。
        ExcelRowCleaning.forwardFillKeyColumns(rows, mapping, excelPhysicalLayout.loadPhysicalLayout(batch));
        Map<String, List<CategoryDict>> dictCache = Map.of("category", categories);
        List<String> groupKeys = ExcelRowRules.computeLogicalGroupKeys(rows, mapping);

        // 逻辑产品组 → 成员行下标（保持行顺序）；系统过滤行不归组
        Map<String, List<Integer>> groupMembers = new LinkedHashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            String groupKey = groupKeys.get(i);
            if (groupKey != null) {
                groupMembers.computeIfAbsent(groupKey, k -> new ArrayList<>()).add(i);
            }
        }

        Map<String, String> groupCategory = new HashMap<>();
        Map<String, String> groupSource = new HashMap<>();
        List<String> aiGroupKeys = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> entry : groupMembers.entrySet()) {
            // 行内类别列确定性归一（用户确认映射 > 字典码 > 字典名 > 别名库），
            // 命中不受候选集限制直接采用（§9）；组内取首个可归一的非空类别值
            String hit = null;
            for (Integer rowIdx : entry.getValue()) {
                String rawValue = ExcelRowRules.getMappedCellValue(rows.get(rowIdx), mapping, "categoryCode");
                if (!StringUtils.hasText(rawValue)) {
                    continue;
                }
                String normalized = excelCategoryCodes.normalizeCategoryCode(rawValue, request.getCategoryMapping(), dictCache, null);
                if (ExcelRowValidation.isValidDictCode(normalized, categories)) {
                    hit = normalized;
                    break;
                }
            }
            if (hit != null) {
                groupCategory.put(entry.getKey(), hit);
                groupSource.put(entry.getKey(), "dict");
            } else if (mode == CategoryMode.SINGLE) {
                // SINGLE 不调 AI：默认品类只补无行内命中的组（§18 默认品类语义）
                groupCategory.put(entry.getKey(), singleDefaultCategory);
                groupSource.put(entry.getKey(), "default");
            } else {
                aiGroupKeys.add(entry.getKey());
            }
        }
        if (!aiGroupKeys.isEmpty() && !"entry_draft".equals(batch.getStatus())) {
            excelCategorySuggestions.classifyGroupsByAi(aiGroupKeys, groupMembers, rows, mapping, candidateSet, categories,
                request.getSheetName(), groupCategory, groupSource);
        }

        for (int i = 0; i < rows.size(); i++) {
            int displayRowIndex = ExcelRowRules.resolveDisplayRowIndex(rows.get(i), i + 2);
            String groupKey = groupKeys.get(i);
            if (groupKey == null) {
                response.getSuggestions().add(new ExcelAiClassifyCategoriesResponse.RowCategorySuggestion(
                    displayRowIndex, true, null, "none"));
                continue;
            }
            response.getSuggestions().add(new ExcelAiClassifyCategoriesResponse.RowCategorySuggestion(
                displayRowIndex, false, groupCategory.get(groupKey),
                groupSource.getOrDefault(groupKey, "none")));
        }
        return response;
    }

    // ------------------------------------------------------------------
    // P0-B2：品类策略 / 行级最终品类经 Immutable Snapshot 固化
    // （09 方案 v2.3 §16/§17 + 设计文档 v3.3 §4.1/§46/§47）
    // ------------------------------------------------------------------

    /**
     * 预览首版 Snapshot（revision=1，v3.3 §46）：尚无品类策略（categoryMode=null），
     * 行级 finalCategoryCode 均未确定；分组复用 RSPU 归组规则（§14/结论 14）。
     *
     * @param batch     刚保存的预览批次
     * @param mapping   AI 建议并经后处理的字段映射
     * @param sheetName 当前工作表名（Snapshot 元数据）
     * @return 创建的 Revision Header
     */
    ExcelImportPreviewRevision createInitialPreviewRevision(ExcelImportBatch batch,
                                                                    Map<String, String> mapping,
                                                                    String sheetName) {
        List<Map<String, String>> rows = excelBatchCodec.loadRawDataRows(batch);
        ExcelRowCleaning.forwardFillKeyColumns(rows, mapping, excelPhysicalLayout.loadPhysicalLayout(batch));
        SnapshotGroupsBuild build = excelSnapshotGroups.buildSnapshotGroups(rows, mapping, null, null, null);
        return previewSnapshotService.createNextRevision(
            new ExcelImportPreviewSnapshotService.CreateRevisionCommand(
                batch.getBatchId(), null,
                batch.getSheetIndex() != null ? batch.getSheetIndex() : 0, sheetName,
                null, null, null,
                excelSnapshotGroups.computeMappingHash(mapping, null), EXCEL_NORMALIZER_VERSION,
                build.groups(), SecurityOperatorContext.currentUserId()));
    }

    ExcelAiCategoryRevisionResponse applyCategoryRevision(String batchId,
                                                                 ExcelAiCategoryRevisionRequest request) {
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        if ("entry_draft".equals(batch.getStatus())) {
            batch = batchMapper.selectForUpdate(batchId);
            if (batchMapper.isEntryLocked(batchId,-1)) throw new BusinessException("执行中不能修改品类");
        }
        // 仅 pending 批次允许编辑（与清洗页其它写操作同口径，A8）
        ExcelPreviewEdits.assertBatchEditable(batch);
        CategoryMode mode = request.getCategoryMode();
        if (mode == null) {
            throw new BusinessException("导入方式不能为空");
        }

        List<CategoryDict> categories = ExcelBatchData.safeList(dictService.listByType("category"));
        String categoryHint = mode == CategoryMode.SINGLE
            ? ExcelSnapshotGroups.normalizeCategoryPolicy(mode, request.getCategoryHint(), null, categories) : null;
        List<String> candidates = mode == CategoryMode.MIXED
            ? mixedCandidates(batch, request.getCandidateCategoryCodes(), categories) : List.of();

        // 行级选择值合法性（防绕过前端提交非法品类码，与 confirm 兜底同口径）
        Map<Integer, String> selections = request.getRowCategorySelections() != null
            ? request.getRowCategorySelections() : Map.of();
        for (Map.Entry<Integer, String> entry : selections.entrySet()) {
            if (!StringUtils.hasText(entry.getValue())
                || !ExcelRowValidation.isValidDictCode(entry.getValue().trim().toUpperCase(), categories)) {
                throw new BusinessException("行级品类选择包含非法品类码: " + entry.getValue()
                    + "（行号 " + entry.getKey() + "）");
            }
        }

        // 映射优先取请求中用户确认的字段映射，缺省回退批次预览时保存的映射（与 classify 同口径）
        Map<String, String> mapping = request.getMapping() != null && !request.getMapping().isEmpty()
            ? ExcelHeaderMapping.sanitizeMapping(request.getMapping())
            : excelBatchCodec.loadColumnMapping(batch);
        List<Map<String, String>> rows = excelBatchCodec.loadRawDataRows(batch);
        PhysicalLayout revisionLayout = excelPhysicalLayout.loadPhysicalLayout(batch);
        ExcelRowCleaning.forwardFillKeyColumns(rows, mapping, revisionLayout);
        ExcelRowCleaning.applyPreviewEdits(rows, request.getPreviewEdits());
        ExcelRowCleaning.propagateGroupFields(rows, mapping, revisionLayout);
        if (request.getSkipRows() != null && !request.getSkipRows().isEmpty()) {
            Set<Integer> skipped = new HashSet<>(request.getSkipRows());
            rows.removeIf(row -> skipped.contains(ExcelRowRules.resolveDisplayRowIndex(row, 0)));
        }

        SnapshotGroupsBuild build = excelSnapshotGroups.buildSnapshotGroups(rows, mapping, selections,
            request.getCategoryMapping(), mode == CategoryMode.SINGLE ? categoryHint : null);

        var command = new ExcelImportPreviewSnapshotService.CreateRevisionCommand(
            batchId, request.getExpectedRevision(),
            batch.getSheetIndex() != null ? batch.getSheetIndex() : 0, null,
            mode, categoryHint, candidates,
            excelSnapshotGroups.computeMappingHash(mapping, request.getCategoryMapping()), EXCEL_NORMALIZER_VERSION,
            build.groups(), SecurityOperatorContext.currentUserId());
        ExcelImportPreviewRevision revision = previewSnapshotService.replayCategoryRevision(command, batch.getPreviewRevision())
            .map(replay -> replay.needsReseal()
                ? previewSnapshotService.createNextRevision(command.withExpectedRevision(replay.revision().getPreviewRevision()))
                : replay.revision())
            .orElseGet(() -> previewSnapshotService.createNextRevision(command));

        // 品类门禁（§20）：品类未确定 / 同组多品类不再物化 Issue 表，改为 confirm 时
        // 直接校验 confirmed Snapshot 负载（assertConfirmedSnapshotCategoryGate）
        log.info("品类 Preview Revision 已固化: batchId={}, revision={}, mode={}, rows={}",
            batchId, revision.getPreviewRevision(), mode, build.rows().size());
        ExcelAiCategoryRevisionResponse response = new ExcelAiCategoryRevisionResponse();
        response.setBatchId(batchId);
        response.setPreviewRevision(revision.getPreviewRevision());
        response.setRows(build.rows());
        return response;
    }

    /**
     * 确认导入的 Snapshot 接管（P0-B2）：请求携带 expectedRevision 时，
     * 品类完整性 / 同一逻辑产品品类唯一性校验直接读 Snapshot 固化的 finalCategoryCode
     * （不再从前端内存重算），并用快照值覆盖请求携带的 rowCategorySelections——
     * 导入事实只读 Snapshot（v3.3 §4.1 规则 3/4）。
     *
     * @param batch   导入批次（confirmAndImport 已加载）
     * @param request 确认导入请求（返回时 rowCategorySelections 已被快照值覆盖）
     * @throws PreviewRevisionConflictException expectedRevision 与当前指针不一致（409）
     * @throws BusinessException                Snapshot 缺失 / 哈希失配 / 策略不一致 / 品类校验失败
     */
    void applyConfirmedCategorySnapshot(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        Long expectedRevision = request.getExpectedRevision();
        // 归档先行判定（§44.2）：受限 GC 已清空指针并留下归档摘要 → 410 snapshot_expired
        if (batch.getPreviewRevision() == null && hasArchiveSummary(batch)) {
            throw new BusinessException(410, "snapshot_expired: Preview Snapshot 已过保留期被归档"
                + "（batchId=" + batch.getBatchId() + "），请重新上传预览");
        }
        if (!Objects.equals(batch.getPreviewRevision(), expectedRevision)) {
            throw new PreviewRevisionConflictException(batch.getBatchId(), expectedRevision,
                batch.getPreviewRevision());
        }
        ExcelImportPreviewSnapshotService.SnapshotView snapshot = previewSnapshotService
            .getSnapshot(batch.getBatchId(), expectedRevision)
            .orElseThrow(() -> new BusinessException(410, "snapshot_expired: Preview Snapshot 不存在或已过期"
                + "（batchId=" + batch.getBatchId() + ", revision=" + expectedRevision + "），请重新预览"));
        // 品类策略一致性：请求携带的策略必须与 Snapshot 固化的策略一致（防旧页面/并发编辑提交）
        ExcelImportPreviewRevision header = snapshot.getRevision();
        if (StringUtils.hasText(header.getNormalizerVersion())
            && !EXCEL_NORMALIZER_VERSION.equals(header.getNormalizerVersion())) {
            throw new BusinessException(409, "该批次使用旧版 Excel 归一规则，请重新上传文件并预览后导入");
        }
        if (StringUtils.hasText(header.getMappingHash())
            && !Objects.equals(header.getMappingHash(), excelSnapshotGroups.computeMappingHash(
                ExcelHeaderMapping.sanitizeMapping(request.getMapping()), request.getCategoryMapping()))) {
            throw new BusinessException(409, "字段映射与当前 Preview Snapshot 不一致，请重新保存预览后确认导入");
        }
        List<String> snapshotCandidates = excelSnapshotGroups.parseStringArray(header.getCandidateCategoryCodes());
        boolean policyMatches = Objects.equals(header.getCategoryMode(), request.getCategoryMode().name())
            && Objects.equals(header.getCategoryHint(),
                StringUtils.hasText(request.getCategoryHint()) ? request.getCategoryHint().trim().toUpperCase() : null)
            && (request.getCategoryMode() != CategoryMode.MIXED
                || new HashSet<>(snapshotCandidates).equals(new HashSet<>(
                    ExcelSnapshotGroups.normalizeCandidates(request.getCandidateCategoryCodes()))));
        if (!policyMatches) {
            throw new BusinessException(409, "请求的品类策略与当前 Snapshot 不一致，请刷新页面后重试");
        }
        // confirmed snapshot hash 校验（§77.3）：任何字段被篡改都会失配
        if (!previewSnapshotService.verifySnapshotHash(batch.getBatchId(), expectedRevision)) {
            throw new BusinessException("Preview Snapshot 完整性校验失败（snapshot_hash 不匹配），请刷新页面后重试");
        }
        for (ExcelImportProductGroup group : snapshot.getGroups()) {
            try {
                JsonNode payload = objectMapper.readTree(group.getNormalizedPayload());
                if (payload == null || !payload.path("sourceRowsRef").isTextual()) {
                    throw new BusinessException(409, "当前 Preview Revision 未固化源行，请重新保存预览后确认导入");
                }
            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                throw new BusinessException("Preview Snapshot 负载解析失败");
            }
        }

        Map<String, Map<String, List<Integer>>> modelNames = new LinkedHashMap<>();
        for (ExcelImportProductGroup group : snapshot.getGroups()) {
            try {
                JsonNode payload = objectMapper.readTree(group.getNormalizedPayload());
                String code = payload.path("externalCode").asText("").trim();
                String name = payload.path("productName").asText("").trim();
                if (StringUtils.hasText(code) && StringUtils.hasText(name)) {
                    List<Integer> indexes = new ArrayList<>();
                    for (JsonNode rowNode : excelSnapshotGroups.readSnapshotRows(group)) {
                        indexes.add(rowNode.path("sourceRowIndex").asInt());
                    }
                    modelNames.computeIfAbsent(code, ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(name, ignored -> new ArrayList<>()).addAll(indexes);
                }
            } catch (Exception e) {
                throw new BusinessException("Preview Snapshot 型号校验失败");
            }
        }
        for (Map.Entry<String, Map<String, List<Integer>>> entry : modelNames.entrySet()) {
            if (entry.getValue().size() > 1) {
                List<Integer> indexes = entry.getValue().values().stream().flatMap(List::stream).sorted().toList();
                throw new BusinessException("型号 " + entry.getKey() + " 对应多个商品名称（行号："
                    + ExcelRowRules.joinRowIndexes(indexes) + "），请在数据清洗页修正型号后重新保存预览");
            }
        }

        Map<Integer, String> finalSelections = new LinkedHashMap<>();
        List<Integer> missingRows = new ArrayList<>();
        Map<String, Map<String, List<Integer>>> groupCategoryRows = new LinkedHashMap<>();
        for (ExcelImportProductGroup group : snapshot.getGroups()) {
            for (JsonNode rowNode : excelSnapshotGroups.readSnapshotRows(group)) {
                int rowIndex = rowNode.get("sourceRowIndex").asInt();
                JsonNode codeNode = rowNode.get("finalCategoryCode");
                String code = codeNode != null && codeNode.isTextual() && StringUtils.hasText(codeNode.asText())
                    ? codeNode.asText().trim().toUpperCase() : null;
                if (code == null) {
                    missingRows.add(rowIndex);
                    continue;
                }
                finalSelections.put(rowIndex, code);
                groupCategoryRows.computeIfAbsent(group.getProductGroupKey(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(code, k -> new ArrayList<>())
                    .add(rowIndex);
            }
        }
        // 品类完整性门禁（§20）：非跳过、非系统过滤行必须有最终品类（与旧校验同一文案）
        if (!missingRows.isEmpty()) {
            throw new BusinessException("仍有 " + missingRows.size() + " 行商品品类未确定（行号："
                + ExcelRowRules.joinRowIndexes(missingRows) + "），请完成数据清洗后再执行导入");
        }
        // 同一逻辑产品只能有一个品类（§20）
        List<Integer> conflictRows = new ArrayList<>();
        for (Map<String, List<Integer>> byCategory : groupCategoryRows.values()) {
            if (byCategory.size() > 1) {
                byCategory.values().forEach(conflictRows::addAll);
            }
        }
        if (!conflictRows.isEmpty()) {
            conflictRows.sort(Integer::compareTo);
            throw new BusinessException("同一逻辑产品存在多个品类（行号：" + ExcelRowRules.joinRowIndexes(conflictRows)
                + "），一个产品只能有一个品类，请在数据清洗页统一后再执行导入");
        }
        // 字典合法性兜底：字典可能在快照固化后被停用/删除
        List<CategoryDict> categories = ExcelBatchData.safeList(dictService.listByType("category"));
        for (Map.Entry<Integer, String> entry : finalSelections.entrySet()) {
            if (!ExcelRowValidation.isValidDictCode(entry.getValue(), categories)) {
                throw new BusinessException("行级品类选择包含非法品类码: " + entry.getValue()
                    + "（行号 " + entry.getKey() + "）");
            }
        }
        // 快照值覆盖请求携带的行级选择：导入循环只认 Snapshot 固化的 finalCategoryCode
        request.setRowCategorySelections(finalSelections);
    }

    /**
     * Import 执行的 Revalidate（P0-B3，§22/§23/§72）：Import 只读 confirmed snapshot。
     *
     * <p>语义：批次已处 importing（confirm 时已写 confirmed_revision 指针），执行前复核——</p>
     * <ul>
     *   <li>指针一致性：confirmed_revision 必须等于请求 expectedRevision，否则 409
     *       （confirm 之后 Snapshot 被新编辑取代，confirmed_revision 已被清空/改写）；</li>
     *   <li>快照存在性：指针被受限 GC 归档清空（留有归档摘要）→ 410 snapshot_expired；</li>
     *   <li>哈希 / 策略一致性 / 品类门禁 / 阻断 Issue 复检：复用
     *       {@link #applyConfirmedCategorySnapshot}（LOAD immutable snapshot 只读校验，
     *       不重新解释 Normalize 结果）。</li>
     * </ul>
     *
     * @throws BusinessException 指针失效 / 归档过期 / 校验失败（410 / 409 / 400）
     */
    void revalidateConfirmedSnapshot(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        Long expected = request.getExpectedRevision();
        Long confirmed = batch.getConfirmedRevision();
        if (confirmed == null) {
            // confirm 后发生任何编辑都会清空 confirmed_revision；若指针整体被归档则 410
            if (batch.getPreviewRevision() == null && hasArchiveSummary(batch)) {
                throw new BusinessException(410, "snapshot_expired: Preview Snapshot 已过保留期被归档"
                    + "（batchId=" + batch.getBatchId() + "），请重新上传预览");
            }
            throw new BusinessException(409, "Preview 确认状态已失效（confirmed_revision 为空，"
                + "confirm 后 Snapshot 可能被修改），请重新确认导入");
        }
        if (!confirmed.equals(expected)) {
            throw new BusinessException(409, "confirmed_revision 与导入请求不一致（confirmed=" + confirmed
                + ", expected=" + expected + "），请重新确认导入");
        }
        // REVALIDATE：LOAD confirmed snapshot + 哈希 / 策略 / 品类门禁 + 阻断 Issue 复检
        applyConfirmedCategorySnapshot(batch, request);
        assertConfirmedSnapshotCategoryGate(batch.getBatchId(), expected);
    }

    /**
     * 已确认快照的品类门禁（§20，替代原 import_data_issue 阻断检查——Issue 表已于
     * 2026-09-24 评审后摘除，改为直接校验快照负载）：带品类策略的 Revision
     * （categoryMode 非空）中，任一行 finalCategoryCode 未确定、或同一逻辑产品组
     * 出现多个品类，拒绝导入；无品类策略的快照维持旧语义不拦截。
     * 快照篡改由 verifySnapshotHash 覆盖，不在本门禁范围。
     *
     * @param batchId  批次 ID
     * @param revision 已确认的 Revision 号
     */
    void assertConfirmedSnapshotCategoryGate(String batchId, long revision) {
        ExcelImportPreviewSnapshotService.SnapshotView snapshot = previewSnapshotService
            .getSnapshot(batchId, revision)
            .orElseThrow(() -> new BusinessException(410,
                "snapshot_expired: 已确认的 Preview Snapshot 不存在"));
        if (snapshot.getRevision().getCategoryMode() == null) {
            return;
        }
        List<String> problems = new ArrayList<>();
        for (ExcelImportProductGroup group : snapshot.getGroups()) {
            final JsonNode payload;
            try {
                payload = objectMapper.readTree(group.getNormalizedPayload());
            } catch (Exception e) {
                throw new BusinessException("Preview Snapshot 负载解析失败: groupId=" + group.getGroupId());
            }
            Set<String> distinctCodes = new LinkedHashSet<>();
            for (JsonNode rowNode : payload.path("rows")) {
                JsonNode code = rowNode.get("finalCategoryCode");
                if (code == null || !code.isTextual() || !StringUtils.hasText(code.asText())) {
                    problems.add("行 " + rowNode.path("sourceRowIndex").asInt(-1) + " 商品品类未确定");
                } else {
                    distinctCodes.add(code.asText());
                }
            }
            if (distinctCodes.size() > 1) {
                problems.add("同一逻辑产品存在多个品类: " + String.join(" / ", distinctCodes)
                    + "（一个产品只能有一个品类）");
            }
        }
        if (!problems.isEmpty()) {
            throw new BusinessException("已确认快照存在未解决的品类问题，禁止导入："
                + String.join("；", problems));
        }
    }

    /** 批次是否留有受限 GC 的归档摘要（指针已归档的判据，§44.2）。 */
    private static boolean hasArchiveSummary(ExcelImportBatch batch) {
        String summary = batch.getSnapshotArchiveSummary();
        return StringUtils.hasText(summary) && !"{}".equals(summary.trim());
    }

    /**
     * 新模式（SINGLE/MIXED）的导入前置品类校验（§20，confirmAndImport 兜底，防前端绕过）。
     *
     * <p>两道校验：①品类完整性——所有非跳过、非系统过滤行（说明行/重复表头行/组合汇总价行）
     * 必须有最终品类；②同一逻辑产品（边界判定复用 RSPU 分组规则
     * {@link #computeLogicalGroupKeys}）下的所有非跳过行必须共享同一个最终品类。
     * 任一不满足整批拒绝并返回行号清单；校验通过后的导入保持逐行容错（失败清单机制不变）。</p>
     *
     * @param batch   导入批次
     * @param request 确认导入请求
     * @param mapping 已清洗的字段映射
     */
    void validateCategoryConfigBeforeImport(ExcelImportBatch batch, ExcelAiMappingRequest request,
                                                    Map<String, String> mapping) {
        CategoryMode mode = request.getCategoryMode();
        if (mode == null) {
            return; // 旧路径（未选导入方式）不校验，维持现状
        }
        List<CategoryDict> categories = ExcelBatchData.safeList(dictService.listByType("category"));
        // 配置校验（§22 后端兜底）：SINGLE 默认品类必填且合法；MIXED 候选集 ≥2 且全部合法
        if (mode == CategoryMode.SINGLE) {
            if (!StringUtils.hasText(request.getCategoryHint())) {
                throw new BusinessException("请选择默认商品品类");
            }
            if (!ExcelRowValidation.isValidDictCode(request.getCategoryHint().trim().toUpperCase(), categories)) {
                throw new BusinessException("默认商品品类不是合法品类码: " + request.getCategoryHint());
            }
        } else {
            List<String> candidates = request.getCandidateCategoryCodes();
            if (candidates == null || candidates.size() < 2) {
                throw new BusinessException("混合品类导入请至少选择两个商品品类");
            }
            for (String code : candidates) {
                if (!StringUtils.hasText(code) || !ExcelRowValidation.isValidDictCode(code.trim().toUpperCase(), categories)) {
                    throw new BusinessException("候选品类包含非法品类码: " + code);
                }
            }
        }
        // 行级选择值合法性（防绕过前端提交非法品类码）
        Map<Integer, String> selections = request.getRowCategorySelections() != null
            ? request.getRowCategorySelections()
            : Map.of();
        for (Map.Entry<Integer, String> entry : selections.entrySet()) {
            if (!StringUtils.hasText(entry.getValue())
                || !ExcelRowValidation.isValidDictCode(entry.getValue().trim().toUpperCase(), categories)) {
                throw new BusinessException("行级品类选择包含非法品类码: " + entry.getValue()
                    + "（行号 " + entry.getKey() + "）");
            }
        }

        // 与正式导入同口径的行准备：合并单元格处理 → 预览编辑 → 跳过行过滤
        List<Map<String, String>> rows = excelBatchCodec.loadRawDataRows(batch);
        ExcelRowCleaning.forwardFillKeyColumns(rows, mapping, excelPhysicalLayout.loadPhysicalLayout(batch));
        ExcelRowCleaning.applyPreviewEdits(rows, request.getPreviewEdits());
        Set<Integer> skipRowSet = request.getSkipRows() != null ? new HashSet<>(request.getSkipRows()) : Set.of();
        rows = rows.stream()
            .filter(row -> !skipRowSet.contains(ExcelRowRules.resolveDisplayRowIndex(row, -1)))
            .collect(Collectors.toCollection(ArrayList::new));
        Map<String, List<CategoryDict>> dictCache = Map.of("category", categories);
        List<String> groupKeys = ExcelRowRules.computeLogicalGroupKeys(rows, mapping);

        List<Integer> missingRows = new ArrayList<>();
        // 逻辑产品组 → 品类 → 行号清单（品类唯一性校验用）
        Map<String, Map<String, List<Integer>>> groupCategoryRows = new LinkedHashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            String groupKey = groupKeys.get(i);
            if (groupKey == null) {
                continue; // 系统过滤行不要求品类（导入时自动跳过）
            }
            Map<String, String> row = rows.get(i);
            int displayRowIndex = ExcelRowRules.resolveDisplayRowIndex(row, i + 2);
            String resolved = excelCategoryCodes.resolveFinalCategoryCode(row, mapping, selections.get(displayRowIndex),
                request.getCategoryMapping(), dictCache,
                mode == CategoryMode.SINGLE ? request.getCategoryHint() : null, null);
            if (!StringUtils.hasText(resolved)) {
                missingRows.add(displayRowIndex);
                continue;
            }
            groupCategoryRows.computeIfAbsent(groupKey, k -> new LinkedHashMap<>())
                .computeIfAbsent(resolved.trim().toUpperCase(), k -> new ArrayList<>())
                .add(displayRowIndex);
        }
        if (!missingRows.isEmpty()) {
            throw new BusinessException("仍有 " + missingRows.size() + " 行商品品类未确定（行号："
                + ExcelRowRules.joinRowIndexes(missingRows) + "），请完成数据清洗后再执行导入");
        }
        // 同一逻辑产品只能有一个品类：人工把同组多行改成不同品类时整批拦截并给出行号（§20）
        List<Integer> conflictRows = new ArrayList<>();
        for (Map<String, List<Integer>> byCategory : groupCategoryRows.values()) {
            if (byCategory.size() > 1) {
                byCategory.values().forEach(conflictRows::addAll);
            }
        }
        if (!conflictRows.isEmpty()) {
            conflictRows.sort(Integer::compareTo);
            throw new BusinessException("同一逻辑产品存在多个品类（行号：" + ExcelRowRules.joinRowIndexes(conflictRows)
                + "），一个产品只能有一个品类，请在数据清洗页统一后再执行导入");
        }
    }
}
