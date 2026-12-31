package com.rsdp.service.entry;

import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.dto.request.CategoryMode;
import com.rsdp.exception.BusinessException;
import com.rsdp.service.entry.ExcelRowImages.DownloadedImage;
import com.rsdp.service.entry.ExcelRowWriter.RowResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 从原始行生成待写入数据，校验字段并收集图片。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelRowPreparation {

    private final ExcelImportRowService excelImportRowService;
    private final ExcelCategoryCodes excelCategoryCodes;
    private final ExcelRowFields excelRowFields;
    private final ExcelRowImages excelRowImages;

    /**
     * 行预处理（事务外）：行构建、校验、图片下载/提取、主图策略计算。
     * 返回的 {@link PreparedRow#earlyResult()} 非空时表示该行应直接跳过。
     */
    PreparedRow prepareRow(ExcelRowInput input) {
        var sheet = input.sheet();
        var dataRow = input.dataRow();
        var rowIndex = input.rowIndex();
        var currentGroup = input.currentGroup();
        var importCache = input.importCache();
        var request = sheet.request();
        var mapping = sheet.mapping();
        var dictCache = sheet.dictCache();
        var physicalLayout = sheet.physicalLayout();
        var categoryGuess = sheet.categoryGuess();

        if (ExcelRowRules.isNoteOrEmptyRow(dataRow, mapping)) {
            log.debug("第 {} 行为说明或空行，已跳过", rowIndex);
            return PreparedRow.skip(RowResult.skipped("说明或空行"));
        }
        if (ExcelSheetLayout.isRepeatedHeaderRow(dataRow) || ExcelRowRules.isPriceGradeHeaderRow(dataRow)) {
            log.debug("第 {} 行为重复表头行，已跳过", rowIndex);
            return PreparedRow.skip(RowResult.skipped("重复表头行"));
        }
        if (ExcelRowRules.isComboSummaryRow(dataRow, mapping)) {
            log.debug("第 {} 行为组合汇总价行，已跳过", rowIndex);
            return PreparedRow.skip(RowResult.skipped("组合汇总价行"));
        }

        excelImportRowService.updateStage(input.importRowId(), "build_product_row");
        boolean categoryModeEnabled = request.getCategoryMode() != null;
        // 新模式（SINGLE/MIXED）下 Sheet 名 / 品类提示 / categoryGuess 不走 buildProductImportRow 的旧兜底链，
        // 只保留行内类别列原值，由下方收敛兜底链解析（§26.1）；
        // 旧路径（未选导入方式）参数原样传入，兜底链维持现状（行类别列 → Sheet 名 → 品类提示 → categoryGuess）
        ProductImportRow row = excelRowFields.buildProductImportRow(dataRow, mapping,
            categoryModeEnabled ? null : sheet.request().getCategoryHint(),
            categoryModeEnabled ? null : categoryGuess,
            categoryModeEnabled ? null : sheet.sheetName(),
            dictCache, importCache);
        if (categoryModeEnabled) {
            // 收敛兜底链：清洗页行级最终选择 → 行内类别列确定性归一 → SINGLE 默认品类；
            // MIXED 无更多兜底（品类完整性由 confirmAndImport 前置校验整批拦截）
            row.setCategoryCode(excelCategoryCodes.resolveFinalCategoryCode(dataRow, mapping, input.rowCategorySelection(),
                request.getCategoryMapping(), dictCache,
                request.getCategoryMode() == CategoryMode.SINGLE ? sheet.request().getCategoryHint() : null, importCache));
        } else {
            // 品类分层解析：中文品名/方言 → 字典码（用户确认映射 > 字典码 > 字典名 > 别名库），未命中保留原值
            String normalizedCategory = excelCategoryCodes.normalizeCategoryCode(row.getCategoryCode(), request.getCategoryMapping(),
                dictCache, importCache);
            if (normalizedCategory != null) {
                row.setCategoryCode(normalizedCategory);
            }
        }
        if (importCache.specification!=null && (!StringUtils.hasText(row.getProductName())
                || !StringUtils.hasText(importCache.specification.name())
                    && Objects.equals(row.getProductName(),row.getExternalCode())
                    && !StringUtils.hasText(ExcelRowFields.resolveRowProductName(dataRow,mapping)))) {
            String category=row.getCategoryCode();
            dictCache.getOrDefault("category",List.of()).stream().filter(x->Objects.equals(x.getDictCode(),category))
                .findFirst().ifPresent(x->row.setProductName(x.getDictName() +
                    (StringUtils.hasText(row.getExternalCode()) ? " "+row.getExternalCode() : "")));
        }
        List<String> rowIssues = new ArrayList<>();
        // 风格容错（2026-11-04）：未识别的风格词不再整行失败——可解析值保留，
        // 不可解析值降级为「待识别」（置空由 createRspu 统一兜底），记行级问题。
        // 与 TBD 编码降级、三码容错同一哲学：工厂方言不应阻断建档，AI 看图识别后补风格
        ExcelRowValidation.normalizeRowStylesWithFallback(row, dictCache, rowIssues);
        ExcelRowFields.validateSizePricing(row.getDimensionsText(), (input.priceColumns() != null && !input.priceColumns().isEmpty())
            || StringUtils.hasText(ExcelRowRules.getMappedCellValue(dataRow, mapping, "retailPrice")));
        String error = ExcelRowValidation.validateRow(row, dictCache);
        if (error != null) {
            throw new BusinessException(error);
        }

        // 3.4：stage 中间态（download_images/create_rspu/...）不再逐步落库——processing_stage
        // 全链路无读取方，仅保留行进入处理的首个 stage（build_product_row）作诊断标记；
        // 失败语义由 markFailed 的 failure_stage/failure_reason 承载，不受影响
        // 三码容错解析（V19）：未识别的尺寸/颜色/材质码降级为原文保留并采集待治理，不阻断导入
        ExcelRowValidation.resolveVariantCodeFields(row, dictCache, rowIssues, sheet.batchId(), importCache);
        List<DownloadedImage> images = new ArrayList<>();
        // 数据清洗页用户覆盖图片优先级最高；有覆盖时跳过 Excel 内嵌图与 URL 图
        List<DownloadedImage> overrideImages = excelRowImages.loadOverrideImages(sheet.batchId(), input.importRowId(), rowIndex, rowIssues);
        if (!overrideImages.isEmpty()) {
            images.addAll(overrideImages);
        } else {
            images.addAll(excelRowImages.downloadUrlImages(row, rowIndex));
            images.addAll(ExcelRowImages.extractEmbeddedImagesForRow(sheet.embeddedImages(), rowIndex, input.physicalRowIndex(), physicalLayout,
                sheet.sheetIndex(), rowIssues));
        }

        // 同型号连续行归入上一产品的 RSPU（规格模块共享产品主图，不再创建独立产品）
        String groupKey = ExcelRowFields.trim(row.getExternalCode());
        if (!StringUtils.hasText(groupKey)) {
            groupKey = ExcelRowFields.mergedProductKey(dataRow, row.getProductName());
        }
        if (importCache.specification!=null && importCache.specification.pendingModel()) groupKey="pending";
        // 统一录入只在服务端已冻结的单款事务内沿用组键，完整厂号仍逐行登记。
        if (currentGroup!=null && (dataRow.containsKey("__join__")
                || importCache.specification!=null && EntryModelVariants.prefix(dataRow)!=null))
            groupKey=currentGroup.externalCode;
        boolean sameProduct = currentGroup != null && StringUtils.hasText(groupKey)
            && groupKey.equals(currentGroup.externalCode);

        // 模块行图片：组内已有主图时全部作为详情图；组内尚无主图时允许本行首图升为主图
        boolean allowPrimary = !sameProduct || !currentGroup.hasPrimaryImage;
        // 统一录入先完成逐图决策与共图绑定，再为款式选封面。原始行不得提前提升证据图。
        if (importCache.sourceBatch != null && "entry_draft".equals(importCache.sourceBatch.getStatus())) allowPrimary = false;
        // 表格有图片列时启用严格主图模式：规格模块示例图不兜底升主图，避免示例图被当成产品主图
        boolean strictPrimary = physicalLayout != null && physicalLayout.hasImageColumns();
        // 产品级图：URL 图 + 产品图样列内嵌图 → 挂 RSPU；
        // 变体级图：规格模块示例图（锚在模块列等非图片列）→ 挂本行变体，变体无图时展示层回退产品主图
        List<DownloadedImage> productImages = images.stream().filter(img -> !img.variantLevel()).toList();
        List<DownloadedImage> variantImages = images.stream().filter(DownloadedImage::variantLevel).toList();

        return new PreparedRow(row, rowIssues, productImages, variantImages,
            groupKey, sameProduct, allowPrimary, strictPrimary, images.size(), null);
    }

    /**
     * 行预处理结果（事务外产出）。{@code earlyResult} 非空表示该行应直接跳过（说明行/重复表头）。
     */
    record PreparedRow(ProductImportRow row, List<String> rowIssues,
                               List<DownloadedImage> productImages, List<DownloadedImage> variantImages,
                               String groupKey, boolean sameProduct, boolean allowPrimary, boolean strictPrimary,
                               int imageCount, RowResult earlyResult) {
        static PreparedRow skip(RowResult earlyResult) {
            return new PreparedRow(null, null, null, null, null, false, false, false, 0, earlyResult);
        }
    }
}
