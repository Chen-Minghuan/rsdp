package com.rsdp.service.entry;

import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.service.entry.ExcelSheetLayout.HeaderLayout;
import com.rsdp.service.entry.ExcelWorkbookReader.IndexedRow;
import com.rsdp.service.storage.StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelPhysicalLayout {

    private final StorageService storageService;

    private final Map<LayoutKey, PhysicalLayout> physicalLayouts = Collections.synchronizedMap(
        new LinkedHashMap<LayoutKey, PhysicalLayout>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<LayoutKey, PhysicalLayout> eldest) {
                return size() > 24;
            }
        });

    /**
     * 重建导入数据行的物理布局（与 previewRows 顺序一一对应）。
     *
     * <p>与预览时解析同一原始文件（EasyExcel 行序确定，两次解析必然一致），
     * 用真实物理行号把数据行与 POI 图片锚点行精确对齐，根治「表头行数假设」
     * 导致的图片挂错行问题。同时从合并表头提取图片列的真实物理列索引——
     * previewRows 经 jsonb 存储后键序被打乱，不能用于推断列位置。
     * 失败时返回 null，调用方回退旧的序号换算行为。</p>
     *
     * @param batch 导入批次
     * @return 物理布局（数据行物理行号序列 + 图片列索引 + 数据列边界），失败为 null
     */
    PhysicalLayout loadPhysicalLayout(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getStoragePath())) {
            return null;
        }
        LayoutKey key = layoutKey(batch);
        PhysicalLayout cached = physicalLayouts.get(key);
        if (cached != null) return cached;
        try (InputStream in = storageService.get(batch.getStoragePath())) {
            return loadPhysicalLayout(in.readAllBytes(), batch);
        } catch (Exception e) {
            log.warn("重建数据行物理布局失败，batchId={}", batch.getBatchId(), e);
            return null;
        }
    }

    record LayoutKey(String batchId, String storagePath, int sheetIndex) {}

    private static LayoutKey layoutKey(ExcelImportBatch batch) {
        return new LayoutKey(batch.getBatchId(), batch.getStoragePath(), batch.getSheetIndex() != null ? batch.getSheetIndex() : 0);
    }

    /**
     * 从已经加载的文件重建布局。缓存只保留文件对应的工作表结构，不保留原始数据或图片。
     */
    PhysicalLayout loadPhysicalLayout(byte[] fileBytes, ExcelImportBatch batch) {
        if (fileBytes == null || fileBytes.length == 0) {
            return null;
        }
        LayoutKey key = layoutKey(batch);
        if (StringUtils.hasText(key.storagePath())) {
            PhysicalLayout cached = physicalLayouts.get(key);
            if (cached != null) return cached;
        }
        try {
            PhysicalLayout layout = readPhysicalLayout(fileBytes, key.sheetIndex(),batch);
            if (StringUtils.hasText(key.storagePath())) physicalLayouts.put(key, layout);
            return layout;
        } catch (Exception e) {
            log.warn("重建数据行物理布局失败，batchId={}", batch.getBatchId(), e);
            return null;
        }
    }

    private static PhysicalLayout readPhysicalLayout(byte[] fileBytes, int sheetIndex, ExcelImportBatch batch) {
        List<IndexedRow> rawRows = ExcelWorkbookReader.parseExcelRaw(fileBytes, sheetIndex);
        if ("entry_draft".equals(batch.getStatus()) && batch.getDataStartRow()!=null && !rawRows.isEmpty()) {
            for (var part : ExcelSheetLayout.entrySections(rawRows)) {
                int first = ExcelSheetLayout.detectHeaderLayout(ExcelSheetLayout.valuesOf(part)).dataStartIndex();
                if (first<part.size() && part.get(first).physicalRowIndex()+1==batch.getDataStartRow()
                        && Objects.equals(batch.getTotalRows(),part.size()-first)) {
                    rawRows=part;
                    break;
                }
            }
        }
        List<Map<Integer, String>> rawValues = ExcelSheetLayout.valuesOf(rawRows);
        HeaderLayout headerLayout = ExcelSheetLayout.detectHeaderLayout(rawValues);
        List<Integer> indexes = new ArrayList<>();
        for (int i = headerLayout.dataStartIndex(); i < rawRows.size(); i++) {
            indexes.add(rawRows.get(i).physicalRowIndex());
        }
        Map<Integer, String> headerMap = headerLayout.mergedHeaders(rawValues);
        List<Integer> columns = headerMap.keySet().stream().sorted().toList();
        int minCol = columns.isEmpty() ? Integer.MAX_VALUE : columns.getFirst();
        int maxCol = columns.isEmpty() ? -1 : columns.getLast();
        List<String> orderedHeaders = new ArrayList<>();
        Set<Integer> imageColumns = new HashSet<>();
        for (Integer column : columns) {
            String header = headerMap.get(column);
            if (ExcelHeaderMapping.isEmbeddedImageHeader(header)) imageColumns.add(column);
            if (StringUtils.hasText(header)) orderedHeaders.add(header);
        }
        var merges = readSheetMerges(fileBytes, sheetIndex, headerMap, imageColumns);
        return new PhysicalLayout(indexes, imageColumns, minCol, maxCol, merges.imageGroups(),
            merges.name(), orderedHeaders, merges.byHeader());
    }

    private record SheetMerges(String name, List<RowRange> imageGroups, Map<String, List<RowRange>> byHeader) {}

    private static SheetMerges readSheetMerges(byte[] fileBytes, int sheetIndex, Map<Integer, String> headerMap,
                                       Set<Integer> imageColumns) {
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(fileBytes))) {
            if (sheetIndex < 0 || sheetIndex >= workbook.getNumberOfSheets()) {
                return new SheetMerges(null, List.of(), Map.of());
            }
            Sheet sheet = workbook.getSheetAt(sheetIndex);
            Set<RowRange> imageGroups = new LinkedHashSet<>();
            Map<String, List<RowRange>> byHeader = new HashMap<>();
            for (CellRangeAddress region : sheet.getMergedRegions()) {
                var range = new RowRange(region.getFirstRow(), region.getLastRow());
                int column = region.getFirstColumn();
                if (region.getFirstRow() >= 0 && region.getLastRow() >= region.getFirstRow() && imageColumns.contains(column)) {
                    imageGroups.add(range);
                }
                String header = headerMap.get(column);
                if (region.getFirstRow() != region.getLastRow() && StringUtils.hasText(header)) {
                    byHeader.computeIfAbsent(header, key -> new ArrayList<>()).add(range);
                }
            }
            Comparator<RowRange> byStart = Comparator.comparingInt(RowRange::startRow);
            byHeader.values().forEach(ranges -> ranges.sort(byStart));
            return new SheetMerges(sheet.getSheetName(), imageGroups.stream().sorted(byStart).toList(), byHeader);
        } catch (Exception e) {
            log.warn("读取工作表合并区域失败，sheetIndex={}", sheetIndex, e);
            return new SheetMerges(null, List.of(), Map.of());
        }
    }

    /**
     * 从原始文件重建的物理布局：数据行物理行号序列 + 图片列物理索引 + 数据列边界 + 工作表名。
     *
     * @param dataRowPhysicalIndexes 数据行物理行号（0-based，与 previewRows 一一对应）
     * @param imageColumns           图片列的物理列索引（表头含 图样/picture/image 等）
     * @param minDataColumn          数据区域最小列索引
     * @param maxDataColumn          数据区域最大列索引（界外视为 logo/装饰图）
     * @param sheetName              批次工作表名（品类线索，不可得为 null）
     * @param orderedHeaders         物理表头顺序（按列索引升序、与 previewRows 键同名）：
     *                               previewRows 经 JSONB 存储后键序不保序，表头顺序以此为准（A7）
     * @param mergedRangesByHeader   各表头列的纵向合并单元格物理行范围（自由文本列下填边界，A9）
     */
    record PhysicalLayout(List<Integer> dataRowPhysicalIndexes, Set<Integer> imageColumns,
                                  int minDataColumn, int maxDataColumn, List<RowRange> imageMergedGroups,
                                  String sheetName, List<String> orderedHeaders,
                                  Map<String, List<RowRange>> mergedRangesByHeader) {
    }

    /**
     * 物理行范围（0-based，含 start/end）。
     *
     * @param startRow 起始物理行
     * @param endRow   结束物理行
     */
    record RowRange(int startRow, int endRow) {
    }
}
