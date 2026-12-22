package com.rsdp.service.entry;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.SecurityOperatorContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExcelAiImportSheetLayoutTest extends ExcelAiImportScenario {

    @Test
    void previewMapping_shouldCountDataRowsAgainstActualHeaderRows() throws IOException {
        // P2-5：双行表头 + 500 数据行 = 502 个非空物理行，按旧「MAX_ROWS+1」会误报超限
        byte[] excelBytes = createExcelWithDoubleHeaderAndRows(500);
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");
        ArgumentCaptor<ExcelImportBatch> batchCaptor = ArgumentCaptor.forClass(ExcelImportBatch.class);
        when(batchMapper.insert(batchCaptor.capture())).thenReturn(1);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            ExcelAiMappingResponse response = excelAiImportService.previewMapping(file);
            assertNotNull(response);
        }
        assertEquals(500, batchCaptor.getValue().getTotalRows(), "500 行数据应全部允许导入");

        // 3001 数据行：超过上限
        byte[] tooManyBytes = createExcelWithDoubleHeaderAndRows(3001);
        MockMultipartFile tooManyFile = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", tooManyBytes);
        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.previewMapping(tooManyFile));
        assertTrue(e.getMessage().contains("不能超过"), "异常信息: " + e.getMessage());
    }

    @Test
    void confirmAndImport_shouldDisambiguateDuplicateHeaders() throws IOException {
        // P2-11：两个同名「价格」表头自动消歧为「价格」「价格#2」，两列数据都保留且价格不串列
        byte[] excelBytes = createExcelWithDuplicatePriceHeaders();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            return 1;
        });

        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file);
        }

        assertEquals(2, preview.getPriceColumns().size(), "两个价格列都应识别");
        assertEquals("价格", preview.getPriceColumns().get(0).getHeader());
        assertEquals("价格#2", preview.getPriceColumns().get(1).getHeader());
        Map<String, String> previewRow = preview.getPreviewRows().get(0);
        assertEquals("1999", previewRow.get("价格"), "第一价格列数据不应丢失");
        assertEquals("2399", previewRow.get("价格#2"), "第二价格列数据不应被同名表头覆盖");

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithDuplicatePriceHeaders()));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-1", "RSKU-2");

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(preview.getPriceColumns().stream()
            .map(PriceColumnInfo::getHeader).toList());

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<com.rsdp.dto.request.RskuCreateRequest> rskuCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RskuCreateRequest.class);
        verify(rskuService, times(2)).upsertRsku(rskuCaptor.capture());
        assertEquals(new java.math.BigDecimal("1999"), rskuCaptor.getAllValues().get(0).getFactoryPrice());
        assertEquals(new java.math.BigDecimal("2399"), rskuCaptor.getAllValues().get(1).getFactoryPrice());
    }

    private byte[] createExcelWithDoubleHeaderAndRows(int dataRows) {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header1 = sheet.createRow(0);
            header1.createCell(0).setCellValue("型号");
            header1.createCell(1).setCellValue("名称");
            header1.createCell(2).setCellValue("价格（PRICE）");
            var header2 = sheet.createRow(1);
            header2.createCell(2).setCellValue("A级布");
            header2.createCell(3).setCellValue("AA级布");
            for (int i = 0; i < dataRows; i++) {
                var row = sheet.createRow(i + 2);
                row.createCell(0).setCellValue("C-" + i);
                row.createCell(1).setCellValue("产品" + i);
                row.createCell(2).setCellValue("100");
                row.createCell(3).setCellValue("200");
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithDuplicatePriceHeaders() {
        // 单行表头含两个同名「价格」列
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("名称");
            header.createCell(2).setCellValue("价格");
            header.createCell(3).setCellValue("价格");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("ABC-001");
            data.createCell(1).setCellValue("休闲椅A");
            data.createCell(2).setCellValue("1999");
            data.createCell(3).setCellValue("2399");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    // ==================== Excel 录入系统性方案（V18）新增测试 ====================

    @Test
    void previewMapping_shouldKeepFirstProductWithTypeAndSixDimCodes() throws IOException {
        String tags = "{\"B\":[\"BS-低靠背\"],\"C\":[\"BS-无扶手\"]}";
        assertFirstProduct("QA-001", tags, "800*600*700");
    }

    @Test
    void previewMapping_shouldKeepFirstProductWithOnlyLetterCodes() throws IOException {
        assertFirstProduct("NOVA", "", "");
    }

    private void assertFirstProduct(String model, String tags, String dimensions) throws IOException {
        MockMultipartFile file;
        try (var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             var out = new java.io.ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Sheet1");
            for (var values : List.of(
                List.of("型号", "品名", "品类", "二级品类", "六维标签", "尺寸", "等级", "材质码"),
                List.of(model, "QA BS", "BS", "BAR_CHAIR", tags, dimensions, "A", "MT"),
                List.of("QA-002", "第二款", "BS", "BAR_CHAIR", tags, "800*600*700", "A", "MT"))) {
                var row = sheet.createRow(sheet.getPhysicalNumberOfRows());
                for (int col = 0; col < values.size(); col++) {
                    row.createCell(col).setCellValue(values.get(col));
                }
            }
            workbook.write(out);
            file = new MockMultipartFile("file", "products.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
        }
        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"品类\":\"categoryCode\",\"六维标签\":\"sixDimTags\"}}");
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/products.xlsx");
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "BS", "吧椅")));
        when(dictAliasService.resolveAliases(eq("category"), any())).thenReturn(Map.of());
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenReturn(1);

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            var rows = excelAiImportService.previewMapping(file).getPreviewRows();
            assertEquals(2, rows.size());
            assertEquals("2", rows.getFirst().get("__rowIndex__"));
            assertEquals(model, rows.getFirst().get("型号"));
            if (!tags.isEmpty()) assertEquals(tags, rows.getFirst().get("六维标签"));
        }
    }

    @Test
    void previewMapping_shouldSkipTitleRowAndEnglishMirrorHeader() throws IOException {
        // 沃高式布局：行1公司标题、行2中文表头、行3英文对照副表头（SERIAL/PICTURE/SORT/ITEM NO.）、行4+数据。
        // 英文对照行应判定为副表头跳过：中文行是唯一表头（不拼「类别-SORT」），英文行不进数据区。
        byte[] excelBytes = createExcelWithEnglishMirrorHeader();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"类别\":\"categoryCode\",\"型号\":\"externalCode\",\"品名\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "TB", "茶几")));
        when(dictAliasService.resolveAliases(eq("category"), any())).thenReturn(Map.of());
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            batch.setBatchId("BATCH-TEST");
            return 1;
        });

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");

            ExcelAiMappingResponse response = excelAiImportService.previewMapping(file);

            assertNotNull(response);
            assertTrue(response.getHeaders().contains("类别"), "表头应含中文「类别」: " + response.getHeaders());
            assertTrue(response.getHeaders().stream().noneMatch(h -> h.contains("SORT")),
                "英文对照行不应拼入表头: " + response.getHeaders());
            assertEquals(2, response.getPreviewRows().size(), "英文行不应计入数据行");
            assertEquals("茶桌", response.getPreviewRows().get(0).get("类别"));
            // 价格列角色识别：销售价 → sales，出厂价 → factory
            assertEquals(2, response.getPriceColumns().size());
            assertEquals("none", response.getPriceColumns().get(0).getRole(), "销售价列跳过");
            assertEquals("factory", response.getPriceColumns().get(1).getRole(), "出厂价列角色应为 factory");
        }
    }

    @Test
    void previewMapping_shouldSkipCompanyTitleRowsBeforeHeader() throws IOException {
        // 曼柯式布局：行1-3 公司标题（低密度）、行4 单行表头、行5+ 数据。
        // 关键词密度扫描应跳过标题行定位真表头。
        byte[] excelBytes = createExcelWithCompanyTitleRows();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"含税价\":\"retailPrice\",\"功能配置\":\"description\",\"规格\":\"dimensions\"},\"categoryGuess\":\"OF\",\"notes\":\"ok\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            batch.setBatchId("BATCH-TEST");
            return 1;
        });

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");

            ExcelAiMappingResponse response = excelAiImportService.previewMapping(file);

            assertNotNull(response);
            assertTrue(response.getHeaders().contains("型号"), "真表头应被定位: " + response.getHeaders());
            assertEquals(1, response.getPreviewRows().size(), "标题行不应计入数据行");
            assertEquals("MK-8001", response.getPreviewRows().get(0).get("型号"));
            assertNull(response.getSuggestedMapping().get("含税价"));
            assertEquals("factory", response.getPriceColumns().getFirst().getRole());
            assertEquals("description", response.getSuggestedMapping().get("功能配置"));
        }
    }

    @Test
    void previewAndConfirm_shouldImportSelectedSheet() throws IOException {
        // 多 Sheet 端到端：preview(sheetIndex=1) 解析第二个工作表，confirm 按批次 sheet_index
        // 重建物理布局并提取该 sheet 的内嵌图片（key "1,row"）
        byte[] excelBytes = createExcelWithTwoSheets();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            savedBatch.setSheetIndex(batch.getSheetIndex());
            return 1;
        });

        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file, 1);
        }

        assertEquals(1, preview.getSheetIndex(), "响应应回显 sheetIndex");
        assertEquals(2, preview.getSheets().size(), "应枚举全部工作表");
        assertEquals("茶桌", preview.getSheets().get(0).getName());
        assertEquals("沙发", preview.getSheets().get(1).getName());
        assertEquals(Integer.valueOf(1), savedBatch.getSheetIndex(), "批次应记录 sheet_index");

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithTwoSheets()));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        // 数据来自 sheet 1（型号 S-001），不是 sheet 0 的 T-001。
        // §9 Phase 4：external_code 默认不再新写，sheet 归属改由行结果/图片计数口径验证
        // （下方 markSuccess 的 imageCount=1 即 sheet 1 内嵌图精确命中的证据）
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        assertNull(rspuCaptor.getValue().getExternalCode(), "Phase 4 起 external_code 不再新写");
        // sheet 1 的内嵌图片按 "1,物理行" key 精确命中
        verify(excelImportRowService).markSuccess(any(), any(), any(), any(), eq(1), any(), any());
    }

    @Test
    void confirmAndImport_shouldWriteDescriptionAndTaxIncludedFactoryPrice() throws IOException {
        // 功能配置原文写主档，含税价格写供应报价。
        byte[] excelBytes = createExcelWithDescriptionAndRetailPrice();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\",\"功能配置\":\"description\",\"含税价\":\"retailPrice\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            return 1;
        });

        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file);
        }

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithDescriptionAndRetailPrice()));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-1");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        assertEquals("接触面真皮，电动功能", rspuCaptor.getValue().getDescription(), "配置说明原文应写 description");
        assertNull(rspuCaptor.getValue().getRetailPrice());
        var quote = ArgumentCaptor.forClass(com.rsdp.dto.request.RskuCreateRequest.class);
        verify(rskuService).upsertRsku(quote.capture());
        assertEquals(new java.math.BigDecimal("1280"), quote.getValue().getFactoryPrice());
        assertEquals(Boolean.TRUE, quote.getValue().getTaxIncluded());
    }

    private byte[] createExcelWithEnglishMirrorHeader() {
        // 沃高式：行1标题、行2中文表头、行3英文对照副表头、行4-5数据
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var title = sheet.createRow(0);
            title.createCell(0).setCellValue("沃高茶家具报价单");
            var cnHeader = sheet.createRow(1);
            cnHeader.createCell(0).setCellValue("序号");
            cnHeader.createCell(1).setCellValue("图片");
            cnHeader.createCell(2).setCellValue("类别");
            cnHeader.createCell(3).setCellValue("型号");
            cnHeader.createCell(4).setCellValue("品名");
            cnHeader.createCell(5).setCellValue("销售价");
            cnHeader.createCell(6).setCellValue("出厂价");
            var enHeader = sheet.createRow(2);
            enHeader.createCell(0).setCellValue("SERIAL");
            enHeader.createCell(1).setCellValue("PICTURE");
            enHeader.createCell(2).setCellValue("SORT");
            enHeader.createCell(3).setCellValue("ITEM NO.");
            enHeader.createCell(4).setCellValue("DESCRIPTION");
            enHeader.createCell(5).setCellValue("SALES");
            enHeader.createCell(6).setCellValue("EXW");
            var data1 = sheet.createRow(3);
            data1.createCell(0).setCellValue("1");
            data1.createCell(2).setCellValue("茶桌");
            data1.createCell(3).setCellValue("WG-101");
            data1.createCell(4).setCellValue("禅意茶桌");
            data1.createCell(5).setCellValue("2999");
            data1.createCell(6).setCellValue("1999");
            var data2 = sheet.createRow(4);
            data2.createCell(0).setCellValue("2");
            data2.createCell(2).setCellValue("茶桌");
            data2.createCell(3).setCellValue("WG-102");
            data2.createCell(4).setCellValue("云石茶桌");
            data2.createCell(5).setCellValue("3999");
            data2.createCell(6).setCellValue("2599");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithCompanyTitleRows() {
        // 曼柯式：行1-3 公司标题、行4 单行表头、行5 数据
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            sheet.createRow(0).createCell(0).setCellValue("曼柯家具有限公司");
            sheet.createRow(1).createCell(0).setCellValue("地址：佛山市顺德区龙江镇");
            sheet.createRow(2).createCell(0).setCellValue("联系人：张三");
            var header = sheet.createRow(3);
            header.createCell(0).setCellValue("NO");
            header.createCell(1).setCellValue("图片");
            header.createCell(2).setCellValue("型号");
            header.createCell(3).setCellValue("含税价");
            header.createCell(4).setCellValue("功能配置");
            header.createCell(5).setCellValue("规格");
            var data = sheet.createRow(4);
            data.createCell(0).setCellValue("1");
            data.createCell(2).setCellValue("MK-8001");
            data.createCell(3).setCellValue("1280");
            data.createCell(4).setCellValue("电动伸展");
            data.createCell(5).setCellValue("850*900*1000");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithTwoSheets() {
        // sheet0「茶桌」无图；sheet1「沙发」图片列 + 行内嵌图（锚定物理行1 col0）
        byte[] pngBytes = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet0 = workbook.createSheet("茶桌");
            var header0 = sheet0.createRow(0);
            header0.createCell(0).setCellValue("型号");
            header0.createCell(1).setCellValue("名称");
            var data0 = sheet0.createRow(1);
            data0.createCell(0).setCellValue("T-001");
            data0.createCell(1).setCellValue("茶桌A");

            var sheet1 = workbook.createSheet("沙发");
            var header1 = sheet1.createRow(0);
            header1.createCell(0).setCellValue("产品图样 PICTURE");
            header1.createCell(1).setCellValue("型号");
            header1.createCell(2).setCellValue("名称");
            var data1 = sheet1.createRow(1);
            data1.createCell(1).setCellValue("S-001");
            data1.createCell(2).setCellValue("沙发A");
            var helper = workbook.getCreationHelper();
            var drawing = sheet1.createDrawingPatriarch();
            var anchor = helper.createClientAnchor();
            anchor.setRow1(1);
            anchor.setCol1(0);
            anchor.setRow2(2);
            anchor.setCol2(1);
            drawing.createPicture(anchor,
                workbook.addPicture(pngBytes, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG));
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
