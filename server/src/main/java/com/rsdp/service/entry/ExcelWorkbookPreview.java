package com.rsdp.service.entry;

import com.rsdp.service.ai.VisionService;

import static com.rsdp.service.entry.ExcelAiImportService.MAX_FILE_SIZE;
import static com.rsdp.service.entry.ExcelAiImportService.PREVIEW_ROW_COUNT;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.ExcelSheetInfo;
import com.rsdp.dto.response.ImageColumnHint;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportMappingTemplate;
import com.rsdp.entity.ExcelImportPreviewRevision;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.mapper.FactoryMasterMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.entry.ExcelMappingTemplates.AiMappingResult;
import com.rsdp.service.entry.ExcelSheetLayout.HeaderLayout;
import com.rsdp.service.entry.ExcelWorkbookReader.IndexedRow;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.ExcelFileValidator;
import com.rsdp.util.ExcelHeaderNormalizer;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelWorkbookPreview {

    private final ExcelImportBatchMapper batchMapper;
    private final VisionService visionService;
    private final StorageService storageService;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager transactionManager;
    private final FactoryMasterMapper factoryMasterMapper;
    private final ExcelCategoryReview excelCategoryReview;
    private final ExcelCategorySuggestions excelCategorySuggestions;
    private final ExcelMappingTemplates excelMappingTemplates;
    private final ExcelWorkbookFiles excelWorkbookFiles;

    private static final String MAPPING_SYSTEM_PROMPT = """
        你是家具产品目录结构化专家。用户上传的是工厂报价单 Excel，表头可能包含中英双语、括号单位、多行父子表头。
        我会先对表头做清洗：去掉英文备注、括号及单位、合并多行表头。你收到的表头已经是清洗后的版本。

        标准字段列表及常见中文表头同义词：
        - categoryCode（品类码，如 FS/SF/DT/BS/OF；对应：品类、分类、产品类别）
        - externalCode（外部编码/型号；对应：型号、编码、编号、ITEM NO）
        - productName（产品名称；对应：品名、名称、产品名称、DESCRIPTION）
        - positioningLabel（风格，如中古风/意式/奶油风；对应：风格、定位标签、STYLE）
        - colorPrimaryName（主色；对应：颜色、主色、COLOR、色系）
        - materialTags（材质标签，多个用逗号分隔；对应：材质、材质说明、面料、布料、皮质、MATERIAL）
        - sceneTags（场景，多个用逗号分隔；对应：场景、空间、SCENE、ROOM）
        - productLevel（产品等级，如 S/A/B/C；对应：等级、产品等级、LEVEL、GRADE）
        - warrantyYears（保修年限，数字；对应：保修、保修年限、WARRANTY）
        - referencePriceBand（价格带 low/mid/high；对应：价格带、参考价格带、PRICE、价格）
        - productTypeCode（二级品类编码或名称，只读取明确的二级品类列，不从商品名推断）
        - sixDimTags（六维标签 JSON；对应：六维标签、标签、TAGS）
        - keySpecs（关键规格 JSON；对应：规格、关键规格、SPEC、参数）
        - primaryImageUrl（主图 URL；对应：主图、图片、IMAGE、产品图样）
        - detailImageUrls（详情图 URLs，多个用逗号分隔；对应：详情图、附图、DETAIL IMAGES）
        - variantDisplayName（变体显示名称；对应：变体、规格/模块、Modular Components、变体名称）
        - sizeCode（尺寸码，仅限字典码 S/M/L/SINGLE/DOUBLE/TRIPLE；对应：尺寸码、尺码、SIZE CODE。注意：W*D*H 形式的尺寸数值不是尺寸码，必须映射为 dimensions）
        - colorCode（颜色码，仅限字典码；对应：颜色码、COLOR CODE。颜色名称请映射 colorPrimaryName）
        - materialCode（材质码，仅限字典码如 WO/PE/FA；对应：材质码、面料码、MATERIAL CODE。材质名称/说明请映射 materialTags）
        - dimensions（尺寸文字，如 800*900*1000mm；对应：尺寸、产品尺寸、规格（数值尺寸）、SIZE CM、DIMENSIONS）。包装、外箱、体积、产品尺寸图不得映射为 dimensions。
        - leadTimeDays（交期天数，数字，单位天；对应：交期、货期、生产周期、交货期、PRODUCTION CYCLE、LEAD TIME）
        - description（长文本描述/配置说明原文，原样保留不加工；对应：材质解析、材质说明、功能配置、配置说明、配置、说明、产品说明、DISPOSE）
        - quantity（数量/件数，仅限单元格为数字时；对应：数量、件数、qty、quantity。当「备注」列单元格为纯数字时映射为 quantity，文本备注仍映射为 description）

        复合表头处理规则：
        - 「型号品名」这类同时包含型号和名称的列，请映射为 "externalCode,productName"（用英文逗号分隔）。
        - 「规格/模块」映射为 variantDisplayName。
        - 「产品尺寸」及明确为成品外廓的 W*D*H 数值尺寸列映射为 dimensions，严禁映射为 sizeCode。

        价格列处理规则（非常重要）：
        - 工作簿由用户事先整理。只导入含税出厂金额，销售、零售或未税金额跳过。
        - 清洗后的表头可能是「价格-A级布」「价格-AA级布」「价格-S级布」「价格-半皮」等父子表头。
        - 每一列价格都对应一个材质版本的变体，请把这种列映射为特殊字段："__PRICE__:材质名"。
        - 例如：「价格-A级布」→ "__PRICE__:A级布"；「价格-半皮」→ "__PRICE__:半皮"。
        - 不要把价格列映射为 referencePriceBand。

        无需映射的列：
        - 产品图样/PICTURE/图片/IMAGE 等含图片列：value 填 null，系统会自动提取内嵌图片。

        输出 JSON：
        {
          "mapping": {"清洗后表头1": "标准字段", "清洗后表头2": "标准字段"},
          "categoryGuess": "FS",
          "notes": "说明"
        }
        约束：
        - 只能使用上面列出的标准字段作为 value；复合映射用英文逗号分隔多个字段。
        - 无法映射或无需映射的表头 value 填 null。
        - 不要输出任何其他文字。
        """;

    ExcelAiMappingResponse previewWorkbook(byte[] fileBytes, String fileName, int sheetIndex,
                                                    boolean entryTask, int sectionIndex) {
        List<ExcelSheetInfo> sheets = ExcelWorkbookReader.listSheets(fileBytes, fileName,sheetIndex);
        if (sheetIndex < 0 || sheetIndex >= sheets.size()) {
            throw new BusinessException("工作表不存在: sheetIndex=" + sheetIndex);
        }
        List<IndexedRow> rawRows = ExcelWorkbookReader.parseExcelRaw(fileBytes, sheetIndex);
        if (rawRows.isEmpty()) {
            throw new BusinessException("Excel 文件为空");
        }

        var workbookValues = ExcelSheetLayout.valuesOf(rawRows);
        var sections = entryTask ? ExcelSheetLayout.entrySections(rawRows) : List.of(rawRows);
        if (sectionIndex<0 || sectionIndex>=sections.size()) throw new BusinessException("工作表区段不存在");
        rawRows = sections.get(sectionIndex);
        // 定位真表头行（跳过公司标题行），识别单行/双行表头与英文对照副表头行
        List<Map<Integer, String>> rawValues = ExcelSheetLayout.valuesOf(rawRows);
        HeaderLayout headerLayout = ExcelSheetLayout.detectHeaderLayout(rawValues);
        // 数据行数上限按实际表头行数判断，不再写死单行表头（P2-5 off-by-one）
        if (rawRows.size() - headerLayout.dataStartIndex() > ExcelWorkbookReader.MAX_ROWS) {
            throw new BusinessException("单次导入不能超过 " + ExcelWorkbookReader.MAX_ROWS + " 行数据");
        }
        List<Map<Integer, String>> dataRows = rawValues.subList(headerLayout.dataStartIndex(), rawRows.size());
        List<Integer> dataRowPhysicalIndexes = rawRows.subList(headerLayout.dataStartIndex(), rawRows.size())
            .stream().map(IndexedRow::physicalRowIndex).toList();

        // 同名表头自动加消歧后缀（如两个「价格」→「价格」「价格#2」），
        // 避免以表头为 key 时同名列互相覆盖、前一列数据静默丢失（P2-11）
        Map<Integer, String> mergedHeaders = headerLayout.mergedHeaders(rawValues);
        if (entryTask && mergedHeaders.values().stream().anyMatch(h -> h!=null && h.startsWith("__")))
            throw new BusinessException("表头使用了保留前缀，请调整以双下划线开头的列");
        Map<Integer, String> cleanHeaders = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> entry : mergedHeaders.entrySet()) {
            cleanHeaders.put(entry.getKey(), ExcelHeaderNormalizer.clean(entry.getValue()));
        }

        // 标准模板直导（V26）：表头指纹命中已保存的映射模板时跳过 AI 识别，
        // 直接使用模板固化的字段映射与价格列角色（模板在确认导入时由用户勾选保存）
        String headerSignature = ExcelMappingTemplates.computeHeaderSignature(mergedHeaders);
        ExcelImportMappingTemplate mappingTemplate = excelMappingTemplates.findMappingTemplate(headerSignature);
        AiMappingResult mappingResult;
        if (mappingTemplate != null) {
            mappingResult = excelMappingTemplates.mappingResultFromTemplate(mappingTemplate);
        } else {
            String headersText = ExcelMappingTemplates.buildHeadersText(cleanHeaders);
            String previewText = ExcelMappingTemplates.buildPreviewText(mergedHeaders, dataRows);
            String imageHint = "如果 Excel 包含内嵌图片，主图无需映射，系统会自动将每行第一个内嵌图片作为主图。";

            String aiResponse = entryTask ? null : visionService.chatText(MAPPING_SYSTEM_PROMPT,
                "表头：\n" + headersText + "\n\n样例数据（前 " + Math.min(dataRows.size(), PREVIEW_ROW_COUNT) + " 行）：\n"
                    + previewText + "\n\n" + imageHint);

            mappingResult = entryTask ? new AiMappingResult() : excelMappingTemplates.parseMappingResponse(aiResponse);
            if (entryTask) mappingResult.mapping = Map.of();
            var processed = ExcelHeaderMapping.postProcessMapping(mappingResult.mapping, cleanHeaders, mergedHeaders);
            mappingResult.mapping = processed.mapping();
            mappingResult.priceColumns = processed.priceColumns();
            ExcelHeaderMapping.inferSplitModuleColumn(mappingResult.mapping, mergedHeaders, dataRows);
        }
        ExcelHeaderMapping.refineProductColumnMappings(mappingResult.mapping, cleanHeaders, mergedHeaders, dataRows);

        // 首次上传按批次命名原件，后续切换表或区段复用原件，独立记录预览版本。
        String batchId = IdGenerator.batchId();
        if (entryTask) {
            mappingResult.entry = true;
            if (!ExcelWorkbookReader.isCsvContent(fileBytes,fileName))
                mappingResult.pictureRows=EntryWorkbookCheck.imageRows(
                    excelWorkbookFiles.loadEmbeddedImages(fileBytes,fileName,batchId),sheetIndex,"上传预检");
            mappingResult.mapping=new LinkedHashMap<>(mappingResult.mapping);
            if (mappingTemplate == null) EntryColumns.suggestModel(mappingResult.mapping);
            for (var h:mergedHeaders.values()) {
                String cleaned=h.replaceAll("\\s+","");
                if (cleaned.startsWith("配置")) mappingResult.mapping.putIfAbsent(h,"description");
                if (cleaned.startsWith("类别")) mappingResult.mapping.putIfAbsent(h,"categoryCode");
            }
            mappingResult.priceColumns=mappingResult.priceColumns==null?new ArrayList<>():new ArrayList<>(mappingResult.priceColumns);
            for (var cell:mergedHeaders.entrySet()) {
                String header=cell.getValue();
                if (header.matches(".*(另行报价|另询|另议).*")) {
                    mappingResult.mapping.remove(header);
                    mappingResult.priceColumns.removeIf(col->header.equals(col.getHeader()));
                    continue;
                }
                if (mappingResult.priceColumns.stream().anyMatch(col->header.equals(col.getHeader()))) continue;
                if (ExcelPriceRules.PRICE_ROLE_NONE.equals(ExcelPriceRules.resolvePriceRole(header))) continue;
                var values=dataRows.stream().map(row->row.get(cell.getKey())).filter(StringUtils::hasText).toList();
                String grade = ExcelPriceRules.entryGradeHeader(header, values);
                if (grade==null) continue;
                mappingResult.mapping.remove(header);
                var column=new PriceColumnInfo();
                column.setHeader(header);
                column.setMaterialName(grade);
                column.setSuggestedField("__PRICE__:"+grade);
                column.setRole(ExcelPriceRules.PRICE_ROLE_FACTORY);
                mappingResult.priceColumns.add(column);
            }
            var priceCandidates=mappingResult.priceColumns.stream().filter(c -> !ExcelPriceRules.PRICE_ROLE_NONE.equals(c.getRole())).toList();
            for (var column:priceCandidates) {
                if (!ExcelPriceRules.PRICE_ROLE_REVIEW.equals(column.getRole())) continue;
                String header=column.getHeader().replaceAll("\\s+","");
                if ((priceCandidates.size()==1 && header.matches("(?i).*(价格|单价|报价|price).*"))
                        || header.matches(".*(级布|级皮|全皮|半皮|进口布|面料|布艺|真皮).*"))
                    column.setRole(ExcelPriceRules.PRICE_ROLE_FACTORY);
            }
            // 仅建议的档位不能经过上面的自动选用逻辑。模板中的人工列按本次数据重新检查。
            mappingResult.priceColumns.removeIf(p -> Boolean.TRUE.equals(p.getManualOnly()));
            EntryColumns.addPriceOptions(mergedHeaders, dataRows, mappingResult.mapping, mappingResult.priceColumns);
            mappingResult.rawRows = rawRows.subList(headerLayout.dataStartIndex(), rawRows.size());
            mappingResult.fileHash = ContentHashes.sha256Hex(fileBytes);
            mappingResult.factory = EntryFactoryMatcher.match(workbookValues, ExcelSheetLayout.detectHeaderLayout(workbookValues).headerStartIndex(),
                factoryMasterMapper.selectList(null));
            if (mappingResult.factory!=null) excelWorkbookFiles.checkEntryFactory(mappingResult.factory);
        }
        ExcelImportBatch batch = saveBatch(batchId, fileName, fileBytes, mappingResult,
            mergedHeaders, dataRows, dataRowPhysicalIndexes, sheetIndex,
            ExcelSheetLayout.repeatedPreambleValues(rawValues, headerLayout, mergedHeaders), headerSignature);

        // P0-B2（v3.3 §4.1/§46）：预览即生成首版 immutable Snapshot（revision=1，尚无品类策略），
        // 后续 mode/categoryHint/candidates/rowCategorySelections 的修改经编辑命令推进 Revision
        ExcelImportPreviewRevision firstRevision = excelCategoryReview.createInitialPreviewRevision(batch, mappingResult.mapping,
            sheets.get(sheetIndex).getName());

        // 内嵌图片列提示（2026-11-05）：扫描图片锚点列（只读锚点不读图，代价低），
        // 录入人在映射页即可知"该列图片自动提取、无需映射"
        List<ImageColumnHint> imageColumnHints = ExcelWorkbookReader.scanImageColumnHints(fileBytes, sheetIndex, mergedHeaders);
        ExcelAiMappingResponse response = excelMappingTemplates.buildMappingResponse(batch, mergedHeaders, mappingResult);
        response.setImageColumnHints(imageColumnHints);
        response.setTemplateHit(mappingTemplate != null);
        response.setTemplateName(mappingTemplate != null ? mappingTemplate.getTemplateName() : null);
        response.setPreviewRevision(firstRevision != null ? firstRevision.getPreviewRevision() : null);
        response.setSheetIndex(sheetIndex);
        response.setSheets(sheets);
        // 品类中文名映射建议：字典/别名命中 + AI 批量归一（用户确认后写回别名库自学习）；
        // 工作表名作为品类线索注入（无品类列的多 Sheet 文件常按品类分 sheet）
        response.setEntryTask(entryTask);
        response.setReusableWorkbook(entryTask);
        if (entryTask) {
            response.setSectionIndex(sectionIndex);
            response.setSections(sections.stream().map(part -> new ExcelAiMappingResponse.Section(
                part.get(ExcelSheetLayout.detectHeaderLayout(ExcelSheetLayout.valuesOf(part)).headerStartIndex()).physicalRowIndex()+1,
                part.getLast().physicalRowIndex()+1,part.size())).toList());
        }
        response.setSuggestedFactoryCode(mappingResult.factory);
        if (!entryTask) response.setCategoryMappings(excelCategorySuggestions.suggestCategoryMappings(mappingResult.mapping, mergedHeaders, dataRows,
            sheets.get(sheetIndex).getName()));
        return response;
    }

    // ==================== 私有方法 ====================

    static void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("上传文件不能为空");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException("文件大小不能超过 " + (MAX_FILE_SIZE / 1024 / 1024) + "MB");
        }
        if (!ExcelFileValidator.isExcelOrCsv(file)) {
            throw new BusinessException("仅支持 Excel (.xlsx/.xls) 或 CSV 文件");
        }
    }

    static byte[] readFileBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            log.error("读取上传文件失败", e);
            throw new BusinessException("读取上传文件失败");
        }
    }

    private String storeOriginalFile(byte[] fileBytes, String originalFilename, String batchId) {
        String extension = resolveFileExtension(originalFilename);
        String objectKey = "excel-imports/" + batchId + "." + extension;
        try {
            storageService.store(new ByteArrayInputStream(fileBytes), objectKey, fileBytes.length,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            return objectKey;
        } catch (IOException e) {
            log.error("保存原始 Excel 文件失败", e);
            throw new BusinessException("保存原始 Excel 文件失败");
        }
    }

    void deleteWorkbookOnRollback(String path) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** 仅回收本次新建且已确认回滚的对象。 */
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        storageService.delete(path);
                    } catch (IOException ex) {
                        log.warn("回收未保存的工作簿失败，path={}", path, ex);
                    }
                }
            }
        });
    }

    private static String resolveFileExtension(String filename) {
        if (filename == null || filename.lastIndexOf(".") == -1) {
            return "xlsx";
        }
        return filename.substring(filename.lastIndexOf(".") + 1).toLowerCase();
    }

    private ExcelImportBatch saveBatch(String batchId, String fileName, byte[] fileBytes, AiMappingResult mappingResult,
                                       Map<Integer, String> headerMap, List<Map<Integer, String>> dataRows,
                                       List<Integer> dataRowPhysicalIndexes, int sheetIndex,
                                       Set<String> preambleValues, String headerSignature) {
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId(batchId);
        batch.setFileName(fileName);
        batch.setStatus(mappingResult.entry ? "entry_draft" : "pending");
        batch.setFactoryCode(mappingResult.factory);
        batch.setEntryFileHash(mappingResult.fileHash);
        if (mappingResult.entry) {
            batch.setRetentionHold(false);
            if (!dataRowPhysicalIndexes.isEmpty()) batch.setDataStartRow(dataRowPhysicalIndexes.getFirst()+1);
        }
        batch.setSheetIndex(sheetIndex);
        batch.setHeaderSignature(headerSignature);
        batch.setTotalRows(dataRows.size());
        batch.setSuccessCount(0);
        batch.setFailedCount(0);
        batch.setCreatedBy(SecurityOperatorContext.currentUserId());
        batch.setCreatedAt(LocalDateTime.now());
        batch.setUpdatedAt(LocalDateTime.now());
        // AI 品类猜测暂存 category_hint 列：确认导入时作为行类别列/sheet 名/用户提示之后的最后兜底；
        // 确认时会被请求中的用户品类提示覆盖（applyBatchFactoryInfo），无需新增字段
        if (StringUtils.hasText(mappingResult.categoryGuess)) {
            // category_hint 列宽 VARCHAR(16)，超长截断防御
            String guess = mappingResult.categoryGuess.trim();
            batch.setCategoryHint(guess.length() > 16 ? guess.substring(0, 16) : guess);
        }

        try {
            batch.setColumnMapping(objectMapper.writeValueAsString(mappingResult.mapping));
            batch.setPriceColumns(objectMapper.writeValueAsString(mappingResult.priceColumns));
            List<Map<String, String>> keyedRows = new ArrayList<>();
            Integer modelColumn = headerMap.entrySet().stream()
                .filter(entry -> entry.getValue().contains("型号") || entry.getValue().contains("品名"))
                .map(Map.Entry::getKey).findFirst().orElse(null);
            int section = 0;
            boolean changedHeader = false;
            for (int i = 0; i < dataRows.size(); i++) {
                Map<String, String> keyedRow = ExcelSheetLayout.convertRowToKeyMap(dataRows.get(i), headerMap);
                int physicalIndex = dataRowPhysicalIndexes.get(i);
                keyedRow.put("__rowIndex__", String.valueOf(physicalIndex + 1));
                if (mappingResult.entry) {
                    if (ExcelSheetLayout.isRepeatedHeaderRow(keyedRow)) {
                        section++;
                        changedHeader = keyedRow.entrySet().stream().anyMatch(e -> !e.getKey().startsWith("__")
                            && StringUtils.hasText(e.getValue()) && !ExcelHeaderNormalizer.clean(e.getKey())
                            .contains(ExcelHeaderNormalizer.clean(e.getValue())));
                    }
                    keyedRow.put("__entrySection__",String.valueOf(section));
                    if (mappingResult.pictureRows.contains(physicalIndex+1)) keyedRow.put("__hasPicture__","true");
                    if (changedHeader) keyedRow.put("__entryHeaderChanged__","true");
                    mappingResult.rawRows.get(i).formulas().forEach((col,formula) -> {
                        if (headerMap.containsKey(col)) keyedRow.put("__formula__"+headerMap.get(col),formula);
                    });
                }
                String modelValue = modelColumn != null ? dataRows.get(i).get(modelColumn) : null;
                boolean repeatedPreamble = StringUtils.hasText(modelValue) && preambleValues.contains(modelValue.trim());
                if (repeatedPreamble || ExcelRowRules.isSectionTitleBeforeRepeatedHeader(dataRows, i, headerMap)) {
                    keyedRow.put("__sourceRowType__", "repeated_preamble");
                } else if (StringUtils.hasText(modelValue)) {
                    keyedRow.put("__modelStart__", "true");
                }
                keyedRows.add(keyedRow);
            }
            if (mappingResult.entry) {
                if (!ExcelWorkbookReader.isCsvContent(fileBytes,fileName)) {
                    var hidden=EntrySheetFacts.inspect(fileBytes,sheetIndex,headerMap,keyedRows,mappingResult.priceColumns);
                    if (!hidden.isEmpty()) {
                        // 隐藏列只留作公式依赖与原件证据，不默认采用隐藏的历史单价或数量。
                        mappingResult.priceColumns.removeIf(col->hidden.contains(col.getHeader()));
                        mappingResult.mapping.keySet().removeAll(hidden);
                        var active=mappingResult.priceColumns.stream().filter(v->!ExcelPriceRules.PRICE_ROLE_NONE.equals(v.getRole())).toList();
                        if (active.size()==1 && ExcelPriceRules.PRICE_ROLE_REVIEW.equals(active.getFirst().getRole())
                                && active.getFirst().getHeader().matches("(?i).*(单价|报价|价格|price).*"))
                            active.getFirst().setRole(ExcelPriceRules.PRICE_ROLE_FACTORY);
                        batch.setColumnMapping(objectMapper.writeValueAsString(mappingResult.mapping));
                        batch.setPriceColumns(objectMapper.writeValueAsString(mappingResult.priceColumns));
                    }
                }
                for (var row : keyedRows) {
                    row.put("__entryRole__",EntrySheetFacts.role(row));
                    if (mappingResult.priceColumns.stream().anyMatch(c -> ExcelPriceRules.parseEntryPrice(row.get(c.getHeader()))!=null))
                        row.put("__hasQuote__","true");
                }
                EntryRowChoices.classify(keyedRows,mappingResult.mapping,null);
            }
            batch.setPreviewRows(objectMapper.writeValueAsString(keyedRows));
            batch.setFailures("[]");
        } catch (Exception e) {
            log.error("序列化批次数据失败", e);
            throw new BusinessException("保存导入批次失败");
        }

        if (!mappingResult.entry) batch.setStoragePath(storeOriginalFile(fileBytes, fileName, batchId));
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            if (mappingResult.entry) {
                batchMapper.lockWorkbook(batch.getCreatedBy(), batch.getEntryFileHash());
                String path = batchMapper.workbookPath(batch.getCreatedBy(), batch.getEntryFileHash());
                try {
                    if (path == null || !storageService.exists(path)) {
                        path = storeOriginalFile(fileBytes, fileName, batchId);
                        deleteWorkbookOnRollback(path);
                    }
                } catch (IOException ex) {
                    throw new BusinessException("无法核对工作簿原件，请稍后重试");
                }
                batch.setStoragePath(path);
            }
            batchMapper.insert(batch);
        });
        return batch;
    }
}
