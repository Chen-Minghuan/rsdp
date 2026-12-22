package com.rsdp.service.entry;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import com.rsdp.service.entry.ExcelImportExecution.AttemptRowContext;
import com.rsdp.service.entry.ExcelPhysicalLayout.PhysicalLayout;
import com.rsdp.service.entry.ExcelRowWriter.ProductGroup;
import com.rsdp.util.ExcelImageExtractor.EmbeddedImage;

import java.util.List;
import java.util.Map;

/** 预处理和事务写入共用同一行的定位、报价与重试信息。物理行号从 0 开始。 */
record ExcelRowInput(
    Sheet sheet,
    Map<String, String> dataRow,
    List<PriceColumnInfo> priceColumns,
    int rowIndex,
    Long importRowId,
    Integer physicalRowIndex,
    ProductGroup currentGroup,
    BatchImportCache importCache,
    String rowCategorySelection,
    AttemptRowContext attemptRow
) {
    /** 每次打开工作表时组装一次。分组写入的可变缓存属于行所在的组，不在工作表之间共享。 */
    record Sheet(
        String batchId,
        String originalFilename,
        int sheetIndex,
        String categoryGuess,
        ExcelAiMappingRequest request,
        Map<String, String> mapping,
        String mappingVersion,
        Map<String, List<EmbeddedImage>> embeddedImages,
        Map<String, List<CategoryDict>> dictCache,
        PhysicalLayout physicalLayout
    ) {
        // 确认后会把用户的品类提示写回批次，须提前保存预览建议，两者参与不同层级的兜底。
        Sheet(ExcelImportBatch batch, ExcelAiMappingRequest request, Map<String, String> mapping,
              String mappingVersion, Map<String, List<EmbeddedImage>> embeddedImages,
              Map<String, List<CategoryDict>> dictCache, PhysicalLayout physicalLayout) {
            this(batch.getBatchId(), batch.getFileName(), batch.getSheetIndex() == null ? 0 : batch.getSheetIndex(),
                batch.getCategoryHint(), request, mapping, mappingVersion, embeddedImages, dictCache, physicalLayout);
        }

        String sheetName() {
            return physicalLayout == null ? null : physicalLayout.sheetName();
        }
    }
}
