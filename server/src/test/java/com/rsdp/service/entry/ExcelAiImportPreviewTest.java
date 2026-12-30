package com.rsdp.service.entry;

import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.ExcelAiPreviewDataResponse;
import com.rsdp.dto.response.PreviewDataRow;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportRow;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.SecurityOperatorContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExcelAiImportPreviewTest extends ExcelAiImportScenario {

    private byte[] createExcelWithDelayedProductPicture() {
        try (var out = new java.io.ByteArrayOutputStream();
             var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("产品图样 PICTURE");
            header.createCell(1).setCellValue("型号品名");
            header.createCell(2).setCellValue("规格/模块");
            header.createCell(3).setCellValue("模块示意图");
            var first = sheet.createRow(1);
            first.createCell(1).setCellValue("MJ-S96欧拉沙发");
            first.createCell(2).setCellValue("模块组合A");
            var second = sheet.createRow(2);
            second.createCell(2).setCellValue("贵妃A位");
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(1, 2, 1, 1));

            var helper = workbook.getCreationHelper();
            var drawing = sheet.createDrawingPatriarch();
            var moduleAnchor = helper.createClientAnchor();
            moduleAnchor.setRow1(1); moduleAnchor.setCol1(3);
            moduleAnchor.setRow2(2); moduleAnchor.setCol2(4);
            drawing.createPicture(moduleAnchor,
                workbook.addPicture(createPng(0x00FF00), org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG));
            var productAnchor = helper.createClientAnchor();
            productAnchor.setRow1(2); productAnchor.setCol1(0);
            productAnchor.setRow2(3); productAnchor.setCol2(1);
            drawing.createPicture(productAnchor,
                workbook.addPicture(createPng(0xFF0000), org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG));
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void getPreviewData_shouldReturnRawValuesAndMapping() throws IOException {
        // 全量预览：返回原始表头、原始值、以及每个表头映射到的系统字段
        byte[] excelBytes = createMinimalExcelBytes();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\",\"风格\":\"positioningLabel\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");

        ExcelImportBatch savedBatch = new ExcelImportBatch();
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            savedBatch.setBatchId(batch.getBatchId());
            savedBatch.setStoragePath(batch.getStoragePath());
            savedBatch.setStatus(batch.getStatus());
            savedBatch.setPreviewRows(batch.getPreviewRows());
            savedBatch.setColumnMapping(batch.getColumnMapping());
            savedBatch.setPriceColumns(batch.getPriceColumns());
            savedBatch.setTotalRows(batch.getTotalRows());
            savedBatch.setCreatedBy(batch.getCreatedBy());
            return 1;
        });

        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file);
        }

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);

        ExcelAiPreviewDataResponse response = excelAiImportService.getPreviewData(preview.getBatchId());

        assertEquals(preview.getBatchId(), response.getBatchId());
        assertEquals(1, response.getTotalRows());
        assertEquals(List.of("品类", "名称", "风格"), response.getHeaders());
        PreviewDataRow row = response.getRows().get(0);
        assertEquals(2, row.getRowIndex(), "数据行物理行号应为 2（1-based）");
        assertEquals("FS", row.getRawValues().get("品类"));
        assertEquals("休闲椅 A", row.getRawValues().get("名称"));
        assertEquals("中古风", row.getRawValues().get("风格"));
        assertEquals("categoryCode", row.getMappedFieldByHeader().get("品类"));
        assertEquals("productName", row.getMappedFieldByHeader().get("名称"));
        assertEquals("positioningLabel", row.getMappedFieldByHeader().get("风格"));
        assertEquals("休闲椅 A", response.getGroups().getFirst().getProductName());
    }

    @Test
    void getPreviewData_shouldDisplayProductNameSeparatelyFromModel() throws IOException {
        String header = "型号品名";
        String glued = "MJ-S101山野沙发";
        String multiline = "MJ-S06\n新版普拉达沙发";
        var batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-NAME-PREVIEW");
        batch.setColumnMapping(objectMapper.writeValueAsString(Map.of(header, "externalCode,productName")));
        batch.setPreviewRows(objectMapper.writeValueAsString(List.of(
            Map.of(header, glued, "__rowIndex__", "127"),
            Map.of(header, multiline, "__rowIndex__", "215"))));
        when(batchMapper.selectById(batch.getBatchId())).thenReturn(batch);

        var groups = excelAiImportService.getPreviewData(batch.getBatchId()).getGroups();

        assertEquals(2, groups.size());
        assertEquals("MJ-S101", groups.get(0).getExternalCode());
        assertEquals("山野沙发", groups.get(0).getProductName());
        assertEquals(glued, groups.get(0).getProductRawValues().get(header));
        assertEquals("MJ-S06", groups.get(1).getExternalCode());
        assertEquals("新版普拉达沙发", groups.get(1).getProductName());
        assertEquals(multiline, groups.get(1).getProductRawValues().get(header));
    }

    @Test
    void getPreviewData_shouldGroupMergedModelRowsWithCompositeMapping() throws IOException {
        byte[] excelBytes = createExcelWithMergedCellsAndRepeatedHeader();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);
        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"规格/模块\":\"variantDisplayName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString()))
            .thenReturn("excel-imports/BATCH-TEST.xlsx");

        ExcelImportBatch savedBatch = new ExcelImportBatch();
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            savedBatch.setBatchId(batch.getBatchId());
            savedBatch.setStoragePath(batch.getStoragePath());
            savedBatch.setPreviewRows(batch.getPreviewRows());
            savedBatch.setColumnMapping(batch.getColumnMapping());
            return 1;
        });

        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file);
        }
        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(excelBytes));

        ExcelAiPreviewDataResponse response = excelAiImportService.getPreviewData(preview.getBatchId());

        List<com.rsdp.dto.response.PreviewDataGroup> modelGroups = response.getGroups().stream()
            .filter(group -> "MJ-S96".equals(group.getExternalCode()))
            .toList();
        assertEquals(1, modelGroups.size());
        assertEquals(2, modelGroups.get(0).getVariants().size());
        assertTrue(response.getProductHeaders().contains("型号品名 ITEM NO/DESCRIPTION"));
    }

    @Test
    void getPreviewData_shouldGroupOnlyRowsInTheSameMergedProductName() throws IOException {
        byte[] excelBytes;
        try (var out = new java.io.ByteArrayOutputStream();
             var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet();
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("名称");
            header.createCell(1).setCellValue("规格尺寸");
            for (int rowIndex = 1; rowIndex <= 5; rowIndex++) {
                var row = sheet.createRow(rowIndex);
                if (rowIndex == 1 || rowIndex == 4) {
                    row.createCell(0).setCellValue("迈克");
                }
                row.createCell(1).setCellValue((500 + rowIndex * 300) + "*930*970");
            }
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(1, 3, 0, 0));
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(4, 5, 0, 0));
            workbook.write(out);
            excelBytes = out.toByteArray();
        }
        var file = new MockMultipartFile("sofa.xlsx", "sofa.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);
        when(visionService.chatText(anyString(), anyString())).thenReturn(
            "{\"mapping\":{\"名称\":\"externalCode,productName\",\"规格尺寸\":\"dimensions\"},\"categoryGuess\":\"SF\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString()))
            .thenReturn("excel-imports/BATCH-TEST.xlsx");
        var saved = new java.util.concurrent.atomic.AtomicReference<ExcelImportBatch>();
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            saved.set(inv.getArgument(0));
            return 1;
        });
        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file);
        }
        when(batchMapper.selectById(preview.getBatchId())).thenReturn(saved.get());
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(excelBytes));

        Map<String, String> mapping = Map.of("名称", "productName", "规格尺寸", "dimensions");
        var data = excelAiImportService.getPreviewData(preview.getBatchId(), mapping);

        assertEquals(List.of(3, 2), data.getGroups().stream().map(group -> group.getVariants().size()).toList());
        assertTrue(data.getGroups().stream().allMatch(group -> "迈克".equals(group.getProductRawValues().get("名称"))));
        assertTrue(data.getGroups().stream().noneMatch(group ->
            org.springframework.util.StringUtils.hasText(group.getExternalCode())));

        var category = new CategoryDict();
        category.setDictCode("SF");
        when(dictService.listByType("category")).thenReturn(List.of(category));
        var revision = new com.rsdp.dto.request.ExcelAiCategoryRevisionRequest();
        revision.setCategoryMode(com.rsdp.dto.request.CategoryMode.SINGLE);
        revision.setCategoryHint("SF");
        revision.setMapping(mapping);
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            excelAiImportService.applyCategoryRevision(preview.getBatchId(), revision);
        }
        var command = ArgumentCaptor.forClass(ExcelImportPreviewSnapshotService.CreateRevisionCommand.class);
        verify(previewSnapshotService, times(2)).createNextRevision(command.capture());
        assertEquals(List.of(3, 2), command.getValue().getGroups().stream()
            .map(group -> group.getNormalizedPayload().path("rows").size()).toList());
    }

    @Test
    void previewMapping_shouldKeepUnlabeledModuleAndExcludeRepeatedPageTitle() throws IOException {
        byte[] excelBytes = createExcelWithUnlabeledModuleAndPageTitle();
        MockMultipartFile file = new MockMultipartFile("sofa.xlsx", "sofa.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);
        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"规格/模块\":\"variantDisplayName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString()))
            .thenReturn("excel-imports/BATCH-TEST.xlsx");
        ExcelImportBatch saved = new ExcelImportBatch();
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            saved.setBatchId(batch.getBatchId());
            saved.setStoragePath(batch.getStoragePath());
            saved.setPreviewRows(batch.getPreviewRows());
            saved.setColumnMapping(batch.getColumnMapping());
            return 1;
        });
        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file);
        }
        when(batchMapper.selectById(preview.getBatchId())).thenReturn(saved);
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(excelBytes));
        ExcelAiPreviewDataResponse data = excelAiImportService.getPreviewData(preview.getBatchId());

        assertEquals("variantDisplayName", objectMapper.readTree(saved.getColumnMapping())
            .path("未命名列C").asText());
        assertEquals(2, data.getGroups().size(), data.getGroups().toString());
        assertEquals("MJ-S96", data.getGroups().get(0).getExternalCode());
        assertEquals(3, data.getGroups().get(0).getVariants().size());
        assertEquals("模块组合A", data.getGroups().get(0).getVariants().get(0).getRawValues().get("未命名列C"));
        assertEquals("贵妃A位", data.getGroups().get(0).getVariants().get(1).getRawValues().get("规格/模块"));
    }

    @Test
    void getPreviewData_shouldUseLaterProductPictureInsteadOfFirstRowModulePicture() throws IOException {
        byte[] excelBytes = createExcelWithDelayedProductPicture();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);
        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"规格/模块\":\"variantDisplayName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString()))
            .thenReturn("excel-imports/BATCH-TEST.xlsx");

        ExcelImportBatch savedBatch = new ExcelImportBatch();
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            savedBatch.setBatchId(batch.getBatchId());
            savedBatch.setStoragePath(batch.getStoragePath());
            savedBatch.setPreviewRows(batch.getPreviewRows());
            savedBatch.setColumnMapping(batch.getColumnMapping());
            return 1;
        });
        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file);
        }
        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(excelBytes));

        ExcelAiPreviewDataResponse response = excelAiImportService.getPreviewData(preview.getBatchId());

        assertEquals(1, response.getGroups().size());
        var group = response.getGroups().get(0);
        assertEquals(2, group.getRepresentativeRowIndex());
        assertEquals(3, group.getImageRowIndex());
        assertEquals(1, group.getImages().size());
        assertTrue(group.getImages().get(0).isPrimaryCandidate());
        assertEquals("0,2,0,0", group.getImages().get(0).getImageKey());
        assertFalse(response.getRows().get(0).getImages().get(0).isPrimaryCandidate());
        assertEquals(1, group.getVariants().get(0).getImages().size());
        assertFalse(group.getVariants().get(0).getImages().get(0).isPrimaryCandidate());
        assertTrue(group.getVariants().get(1).getImages().stream()
            .noneMatch(PreviewDataRow.PreviewRowImage::isPrimaryCandidate));
    }

    @Test
    void getPreviewData_shouldUsePhysicalHeaderOrderWhenJsonbShufflesKeys() throws IOException {
        // A7：previewRows 经 JSONB 存储后键序不保序，表头与行内值顺序必须从原始文件的
        // 物理表头重建（与 preview 接口 buildMappingResponse 的物理列序口径一致）
        byte[] excelBytes = createMinimalExcelBytes();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\",\"风格\":\"positioningLabel\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");

        ExcelImportBatch savedBatch = new ExcelImportBatch();
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            savedBatch.setBatchId(batch.getBatchId());
            savedBatch.setStoragePath(batch.getStoragePath());
            savedBatch.setStatus(batch.getStatus());
            savedBatch.setPreviewRows(batch.getPreviewRows());
            savedBatch.setColumnMapping(batch.getColumnMapping());
            savedBatch.setPriceColumns(batch.getPriceColumns());
            savedBatch.setTotalRows(batch.getTotalRows());
            savedBatch.setCreatedBy(batch.getCreatedBy());
            return 1;
        });

        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file);
        }

        // 模拟 JSONB 乱序：每行键序反转后重新序列化
        List<Map<String, String>> storedRows = objectMapper.readValue(savedBatch.getPreviewRows(),
            new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, String>>>() {
            });
        List<Map<String, String>> shuffledRows = new ArrayList<>();
        for (Map<String, String> storedRow : storedRows) {
            List<String> keys = new ArrayList<>(storedRow.keySet());
            java.util.Collections.reverse(keys);
            Map<String, String> shuffled = new java.util.LinkedHashMap<>();
            for (String key : keys) {
                shuffled.put(key, storedRow.get(key));
            }
            shuffledRows.add(shuffled);
        }
        savedBatch.setPreviewRows(objectMapper.writeValueAsString(shuffledRows));

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(excelBytes));

        ExcelAiPreviewDataResponse response = excelAiImportService.getPreviewData(preview.getBatchId());

        assertEquals(List.of("品类", "名称", "风格"), response.getHeaders(),
            "表头应按物理列序而非 JSONB 键序");
        assertEquals(List.of("品类", "名称", "风格"),
            new ArrayList<>(response.getRows().get(0).getRawValues().keySet()),
            "行内原始值顺序应与表头一致");
        assertEquals("FS", response.getRows().get(0).getRawValues().get("品类"));
    }

    private byte[] createExcelWithUnlabeledModuleAndPageTitle() {
        try (var out = new java.io.ByteArrayOutputStream();
             var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("沙发");
            sheet.createRow(0).createCell(1).setCellValue("MUJU 家居报价单");
            sheet.createRow(1).createCell(1).setCellValue("地址：佛山市顺德区");
            var header = sheet.createRow(2);
            header.createCell(0).setCellValue("产品图样");
            header.createCell(1).setCellValue("型号品名");
            header.createCell(3).setCellValue("规格/模块");
            header.createCell(4).setCellValue("产品尺寸");
            header.createCell(5).setCellValue("价格");
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(2, 2, 1, 2));
            sheet.createRow(3).createCell(5).setCellValue("A级布");
            var first = sheet.createRow(4);
            first.createCell(1).setCellValue("MJ-S96欧拉沙发");
            first.createCell(2).setCellValue("模块组合A");
            first.createCell(4).setCellValue("389*164*72H");
            first.createCell(5).setCellValue("8720");
            var second = sheet.createRow(5);
            second.createCell(3).setCellValue("贵妃A位");
            second.createCell(4).setCellValue("136*164*72H");
            second.createCell(5).setCellValue("3330");
            sheet.createRow(6).createCell(1).setCellValue("MUJU 家居报价单");
            sheet.createRow(7).createCell(1).setCellValue("地址：佛山市顺德区");
            var repeatedHeader = sheet.createRow(8);
            repeatedHeader.createCell(1).setCellValue("型号品名");
            repeatedHeader.createCell(3).setCellValue("规格/模块");
            repeatedHeader.createCell(5).setCellValue("价格");
            var continued = sheet.createRow(9);
            continued.createCell(1).setCellValue("MJ-S96欧拉沙发");
            continued.createCell(3).setCellValue("单扶手B位");
            continued.createCell(5).setCellValue("2800");
            var next = sheet.createRow(10);
            next.createCell(1).setCellValue("MJ-S97菲奥沙发");
            next.createCell(3).setCellValue("单扶手B位");
            next.createCell(5).setCellValue("3100");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void uploadPreviewImage_shouldRejectWhenBatchImporting() throws IOException {
        // A8：清洗页写操作仅 pending 批次允许；importing 批次拒绝且不落存储
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-IMPORTING");
        batch.setStatus("importing");
        batch.setCreatedBy("user-1");
        when(batchMapper.selectById("BATCH-IMPORTING")).thenReturn(batch);

        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png",
            "x".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            BusinessException e = assertThrows(BusinessException.class,
                () -> excelAiImportService.uploadPreviewImage("BATCH-IMPORTING", file));
            assertTrue(e.getMessage().contains("不能再编辑"), "异常信息: " + e.getMessage());
        }
        verify(storageService, never()).store(any(), anyString(), anyLong(), anyString());
    }

    @Test
    void setRowImageOverrides_shouldRejectWhenBatchDone() {
        // A8：done 批次（已结束）不允许再编辑行覆盖图
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-DONE");
        batch.setStatus("done");
        batch.setCreatedBy("user-1");
        when(batchMapper.selectById("BATCH-DONE")).thenReturn(batch);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            BusinessException e = assertThrows(BusinessException.class,
                () -> excelAiImportService.setRowImageOverrides("BATCH-DONE", 5, List.of("IMG-1")));
            assertTrue(e.getMessage().contains("不能再编辑"), "异常信息: " + e.getMessage());
        }
        verify(excelImportRowService, never()).updateImageOverrides(anyLong(), anyList());
        verify(excelImportRowService, never()).createPreviewPlaceholderRow(anyString(), anyInt());
    }

    @Test
    void cloneRowImages_shouldRejectWhenBatchFailed() {
        // A8：failed 批次（异步执行致命失败终态）不允许再克隆行图片
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-FAILED");
        batch.setStatus("failed");
        batch.setCreatedBy("user-1");
        when(batchMapper.selectById("BATCH-FAILED")).thenReturn(batch);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            BusinessException e = assertThrows(BusinessException.class,
                () -> excelAiImportService.cloneRowImages("BATCH-FAILED", 2, 5, Set.of()));
            assertTrue(e.getMessage().contains("不能再编辑"), "异常信息: " + e.getMessage());
        }
        verify(excelImportRowService, never()).updateImageOverrides(anyLong(), anyList());
    }

    @Test
    void safeErrorMessage_shouldFallbackToExceptionClassNameWhenMessageNull() throws Exception {
        // A12：message 为 null 时回退异常类名，避免 "系统异常: null" 文案
        assertEquals("NullPointerException", ExcelImportExecution.safeErrorMessage(new NullPointerException()));
        assertEquals("自定义原因", ExcelImportExecution.safeErrorMessage(new IllegalStateException("自定义原因")));
    }

    @Test
    void setRowImageOverrides_shouldCreatePreviewPlaceholderRowWhenRowNotExists() {
        // P0：数据清洗阶段（导入前）ExcelImportRow 尚未创建，设置覆盖图时应自动创建占位行
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-TEST");
        batch.setStatus("pending");
        batch.setCreatedBy("user-1");
        when(batchMapper.selectById("BATCH-TEST")).thenReturn(batch);

        when(excelImportRowService.findByBatchAndRowNumber("BATCH-TEST", 5)).thenReturn(null);
        when(excelImportRowService.createPreviewPlaceholderRow("BATCH-TEST", 5)).thenReturn(999L);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            excelAiImportService.setRowImageOverrides("BATCH-TEST", 5, List.of("IMG-1", "IMG-2"));
        }

        verify(excelImportRowService).createPreviewPlaceholderRow("BATCH-TEST", 5);
        verify(excelImportRowService).updateImageOverrides(999L, List.of("IMG-1", "IMG-2"));
    }

    @Test
    void cloneRowImages_shouldCreatePreviewPlaceholderRowForTargetWhenRowNotExists() {
        // P0：复制粘贴的目标行在导入前不存在时，应自动创建占位行并写入覆盖图
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-TEST");
        batch.setStatus("pending");
        batch.setCreatedBy("user-1");
        when(batchMapper.selectById("BATCH-TEST")).thenReturn(batch);

        ExcelImportRow sourceRow = new ExcelImportRow();
        sourceRow.setRowId(1L);
        sourceRow.setBatchId("BATCH-TEST");
        sourceRow.setExcelRowNumber(2);
        sourceRow.setOverrideImageAssetIds("[\"IMG-SRC-1\"]");

        when(excelImportRowService.listByBatch("BATCH-TEST")).thenReturn(List.of(sourceRow));
        when(excelImportRowService.findByBatchAndRowNumber("BATCH-TEST", 5)).thenReturn(null);
        when(excelImportRowService.createPreviewPlaceholderRow("BATCH-TEST", 5)).thenReturn(2L);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            List<String> result = excelAiImportService.cloneRowImages("BATCH-TEST", 2, 5, Set.of());
            assertEquals(List.of("IMG-SRC-1"), result);
        }

        verify(excelImportRowService).createPreviewPlaceholderRow("BATCH-TEST", 5);
        verify(excelImportRowService).updateImageOverrides(2L, List.of("IMG-SRC-1"));
    }

    @Test
    void cloneRowImages_shouldCloneEmbeddedImageFromCacheAndStoreToPreviewUpload() throws IOException {
        // P0：复制粘贴应能把源行的 Excel 内嵌图从预览缓存克隆到 preview-upload 临时存储，
        // 并为目标行生成新的覆盖图 key。
        String batchId = "BATCH-CLONE-CACHE";
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId(batchId);
        batch.setStatus("pending");
        batch.setCreatedBy("user-1");
        batch.setFileName("test.xlsx");
        batch.setSheetIndex(0);
        when(batchMapper.selectById(batchId)).thenReturn(batch);

        when(excelImportRowService.listByBatch(batchId)).thenReturn(List.of());
        when(excelImportRowService.findByBatchAndRowNumber(batchId, 5)).thenReturn(null);
        when(excelImportRowService.createPreviewPlaceholderRow(batchId, 5)).thenReturn(2L);

        // 构造预览缓存：源行 sourceRowIndex=2 对应 physicalRow=1，列 2，第 0 张图
        Path cacheDir = Paths.get(System.getProperty("java.io.tmpdir"), "rsdp-preview-images", batchId);
        Files.createDirectories(cacheDir);
        Path cacheFile = cacheDir.resolve("0,1,2,0.jpeg");
        byte[] imageBytes = createJpegBytes(10, 10);
        Files.write(cacheFile, imageBytes);

        try {
            try (var ignored = mockStatic(SecurityOperatorContext.class)) {
                when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
                List<String> result = excelAiImportService.cloneRowImages(batchId, 2, 5, Set.of());
                assertEquals(1, result.size());
                assertTrue(result.get(0).startsWith("IMG-"));
            }

            // 验证写入 preview-upload 临时存储，objectKey 包含 batchId 且扩展名为 jpeg
            verify(storageService).store(
                any(ByteArrayInputStream.class),
                argThat((String objectKey) ->
                    objectKey.startsWith("preview-images/" + batchId + "/") && objectKey.endsWith(".jpeg")),
                eq((long) imageBytes.length),
                eq("image/jpeg")
            );
            verify(excelImportRowService).updateImageOverrides(eq(2L), argThat(keys ->
                keys != null && keys.size() == 1 && keys.get(0).startsWith("IMG-")));
        } finally {
            // 断言失败时也要清理临时缓存，避免污染后续测试
            Files.deleteIfExists(cacheFile);
            Files.deleteIfExists(cacheDir);
        }
    }

    private byte[] createJpegBytes(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        try (var out = new java.io.ByteArrayOutputStream()) {
            ImageIO.write(image, "jpeg", out);
            return out.toByteArray();
        }
    }
}
