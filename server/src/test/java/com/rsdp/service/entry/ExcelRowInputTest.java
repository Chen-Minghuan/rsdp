package com.rsdp.service.entry;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.entity.ExcelImportBatch;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExcelRowInputTest {
    @Test
    void capturesPreviewCategoryBeforeConfirmationUpdatesTheBatch() {
        var batch = new ExcelImportBatch();
        batch.setCategoryHint("SF");
        var request = new ExcelAiMappingRequest();
        request.setCategoryHint("OF");
        var sheet = new ExcelRowInput.Sheet(batch, request, Map.of(), "version", Map.of(), Map.of(), null);

        ExcelImportExecution.applyBatchFactoryInfo(batch, request);

        assertThat(batch.getCategoryHint()).isEqualTo("OF");
        assertThat(sheet.request().getCategoryHint()).isEqualTo("OF");
        assertThat(sheet.categoryGuess()).isEqualTo("SF");
        assertThat(sheet.sheetIndex()).isZero();
        assertThat(sheet.sheetName()).isNull();
    }
}
