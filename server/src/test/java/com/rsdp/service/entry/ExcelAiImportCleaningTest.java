package com.rsdp.service.entry;

import com.rsdp.service.factory.SupplierProductRefService;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.request.PreviewEdit;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.RspuMaster;
import com.rsdp.security.SecurityOperatorContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.TransactionStatus;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

class ExcelAiImportCleaningTest extends ExcelAiImportScenario {

    @Test
    void confirmAndImport_shouldNotSkipNormalRowWithNoteWordInDescription() throws IOException {
        // A13：正常行有型号/品名，仅描述列含启发式词「注意事项」，不应被备注行启发式误杀
        byte[] excelBytes = createExcelWithNoteWordInDescription();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\",\"描述\":\"description\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithNoteWordInDescription()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        when(rspuMapper.insert(any(RspuMaster.class))).thenAnswer(inv -> {
            RspuMaster rspu = inv.getArgument(0);
            rspu.setRspuId("RSPU-TEST");
            return 1;
        });
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-DEFAULT");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "有品名但描述含启发式词的正常行不得被误杀: " + result.getFailures());
        assertEquals(0, result.getFailedCount());
        verify(rspuMapper, times(1)).insert(any(RspuMaster.class));
    }

    private byte[] createExcelWithNoteWordInDescription() {
        try (var out = new java.io.ByteArrayOutputStream()) {
            List<List<String>> data = List.of(
                List.of("型号", "名称", "描述"),
                List.of("ABC-001", "休闲椅 A", "注意事项：轻拿轻放")
            );
            com.alibaba.excel.EasyExcel.write(out).sheet("Sheet1").doWrite(data);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void confirmAndImport_shouldSkipComboSummaryRow() throws IOException {
        // 工厂报价单常见组合套餐行：类别写「一桌三椅组合」，只有汇总价，无尺寸/材质/描述。
        // 此类行应被识别为汇总价行跳过，避免生成无细节的「假产品」。
        byte[] excelBytes = createExcelWithComboSummaryRow();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"类别\":\"categoryCode\",\"型号\":\"externalCode\",\"名称\":\"productName\",\"产品尺寸\":\"dimensions\",\"材质说明\":\"materialTags\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
        // 导入阶段会多次读取原始文件（提取图片 + 重建物理布局），每次需返回新流
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithComboSummaryRow()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        when(rspuMapper.insert(any(RspuMaster.class))).thenAnswer(inv -> {
            RspuMaster rspu = inv.getArgument(0);
            rspu.setRspuId("RSPU-TEST");
            return 1;
        });

        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-DEFAULT");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(2, result.getTotalRows(), "原始数据行应包含 1 行产品 + 1 行组合汇总");
        assertEquals(1, result.getSuccessCount(), "组合汇总行应被跳过");
        assertEquals(0, result.getFailedCount());

        // 只创建了 1 个产品（茶桌），组合汇总行未建 RSPU
        verify(rspuMapper, times(1)).insert(any(RspuMaster.class));
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        // §9 Phase 4：external_code 默认不再新写；供应商源编码经 resolveOrCreate
        // 写入 supplier_product_ref（含工厂上下文与批次 provenance）
        assertNull(rspuCaptor.getValue().getExternalCode());
        ArgumentCaptor<SupplierProductRefService.ResolveCommand> refCaptor =
            ArgumentCaptor.forClass(SupplierProductRefService.ResolveCommand.class);
        verify(supplierProductRefService).resolveOrCreate(refCaptor.capture());
        assertEquals("F001", refCaptor.getValue().getFactoryCode());
        assertEquals("WG-101", refCaptor.getValue().getSourceProductCode());
        assertEquals("excel-ai-import", refCaptor.getValue().getSourceSystem());
        assertEquals(preview.getBatchId(), refCaptor.getValue().getImportBatchId());
    }

    @Test
    void confirmAndImport_shouldPropagateDescriptionWithinMergedImageGroup() throws IOException {
        // 真实工厂报价单排版：一张组合图纵向覆盖 茶桌/主椅/方凳/汇总行 四行，
        // 「材质解析」写在主椅行，汇总行（一桌四椅）又带茶炉/赠品补充描述。
        // 期望：三个独立 RSPU 都拿到完整拼接描述；汇总行不建产品但描述不被丢弃。
        byte[] excelBytes = createExcelWithMergedImageAndSplitDescription();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"图片\":null,\"类别\":\"categoryCode\",\"型号\":\"externalCode\",\"尺寸\":\"dimensions\",\"材质解析\":\"description\",\"零售价\":\"retailPrice\"},\"categoryGuess\":\"DT\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithMergedImageAndSplitDescription()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "DT", "餐桌")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        List<RspuMaster> insertedRspus = new ArrayList<>();
        // Phase 4 起实体 external_code 默认不再写入，ID 桩改用序号（原以 externalCode 拼 ID）
        java.util.concurrent.atomic.AtomicInteger rspuSeq = new java.util.concurrent.atomic.AtomicInteger();
        when(rspuMapper.insert(any(RspuMaster.class))).thenAnswer(inv -> {
            RspuMaster rspu = inv.getArgument(0);
            rspu.setRspuId("RSPU-" + rspuSeq.incrementAndGet());
            insertedRspus.add(rspu);
            return 1;
        });

        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-DEFAULT");
        lenient().when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("DT");

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(4, result.getTotalRows(), "原始数据行应包含 3 行产品 + 1 行组合汇总");
        assertEquals(3, result.getSuccessCount(), "应创建 3 个独立 RSPU");
        assertEquals(0, result.getFailedCount());

        // 汇总行未建 RSPU
        verify(rspuMapper, times(3)).insert(any(RspuMaster.class));

        // 三个 RSPU 都包含完整描述（主椅行 + 汇总行拼接）
        String expectedPart1 = "面板：实木多层板贴烟熏色木皮+乌金石茶盘";
        String expectedPart2 = "茶炉：全自动隐藏式养生炉";
        assertEquals(3, insertedRspus.size());
        for (RspuMaster rspu : insertedRspus) {
            String description = rspu.getDescription();
            assertNotNull(description, "RSPU " + rspu.getRspuId() + " 应有描述");
            assertTrue(description.contains(expectedPart1),
                "RSPU " + rspu.getRspuId() + " 应包含主椅行描述");
            assertTrue(description.contains(expectedPart2),
                "RSPU " + rspu.getRspuId() + " 应包含汇总行补充描述");
        }
    }

    @Test
    void confirmAndImport_shouldInferPriceParentHeaderSpan() throws IOException {
        byte[] excelBytes = createExcelWithPriceParentSpan();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithPriceParentSpan()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        when(rspuMapper.insert(any(RspuMaster.class))).thenAnswer(inv -> {
            RspuMaster rspu = inv.getArgument(0);
            rspu.setRspuId("RSPU-TEST");
            return 1;
        });

        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any()))
            .thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(preview.getPriceColumns().stream()
            .map(PriceColumnInfo::getHeader).toList());

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(1, result.getTotalRows());
        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        // 两个价格列都应识别并创建变体
        verify(rspuVariantService, times(2)).createVariant(anyString(), any());
    }

    private byte[] createExcelWithTwoCategoryAndNameRows() {
        try (var out = new java.io.ByteArrayOutputStream()) {
            List<List<String>> data = List.of(
                List.of("品类", "名称"),
                List.of("FS", "产品 A"),
                List.of("FS", "产品 B")
            );
            com.alibaba.excel.EasyExcel.write(out).sheet("Sheet1").doWrite(data);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithMergedImageAndSplitDescription() {
        // 图片列（col0）合并覆盖 4 行；描述拆在主椅行（row2）与汇总行（row4）
        byte[] pngBytes = createPng(0xFFAA00);
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("图片 PICTURE");
            header.createCell(1).setCellValue("类别");
            header.createCell(2).setCellValue("型号");
            header.createCell(3).setCellValue("尺寸");
            header.createCell(4).setCellValue("材质解析");
            header.createCell(5).setCellValue("零售价");

            var row1 = sheet.createRow(1);
            row1.createCell(1).setCellValue("DT");
            row1.createCell(2).setCellValue("WG-26602");
            row1.createCell(3).setCellValue("2600*800*750");
            row1.createCell(5).setCellValue(5800);

            var row2 = sheet.createRow(2);
            row2.createCell(1).setCellValue("DT");
            row2.createCell(2).setCellValue("WG-26303");
            row2.createCell(3).setCellValue("660*650*830");
            row2.createCell(4).setCellValue("面板：实木多层板贴烟熏色木皮+乌金石茶盘\n右向柜子：实木多层板贴烟熏色木皮\n脚架：实木多层板贴烟熏色木皮");
            row2.createCell(5).setCellValue(730);

            var row3 = sheet.createRow(3);
            row3.createCell(1).setCellValue("DT");
            row3.createCell(2).setCellValue("WG-26305");
            row3.createCell(3).setCellValue("590*530*760");
            row3.createCell(5).setCellValue(556);

            var row4 = sheet.createRow(4);
            row4.createCell(1).setCellValue("一桌四椅");
            row4.createCell(4).setCellValue("茶炉：全自动隐藏式养生炉\n赠品：臻品高档茶具、茶渣桶等");
            row4.createCell(5).setCellValue(8198);

            // 合并图片列单元格（col0，行 1~4），模拟组合图覆盖全部成员行+汇总行
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(1, 4, 0, 0));

            var helper = workbook.getCreationHelper();
            var drawing = sheet.createDrawingPatriarch();
            var anchor = helper.createClientAnchor();
            anchor.setRow1(1);
            anchor.setCol1(0);
            anchor.setRow2(5);
            anchor.setCol2(1);
            drawing.createPicture(anchor, workbook.addPicture(pngBytes, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG));

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithComboSummaryRow() {
        // 行1：正常产品；行2：组合汇总价行（有组合名、无尺寸/材质）
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("类别");
            header.createCell(1).setCellValue("型号");
            header.createCell(2).setCellValue("名称");
            header.createCell(3).setCellValue("产品尺寸");
            header.createCell(4).setCellValue("材质说明");
            header.createCell(5).setCellValue("价格");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("FS");
            data.createCell(1).setCellValue("WG-101");
            data.createCell(2).setCellValue("禅意茶桌");
            data.createCell(3).setCellValue("1200*600*750");
            data.createCell(4).setCellValue("实木");
            data.createCell(5).setCellValue("1999");
            var combo = sheet.createRow(2);
            combo.createCell(0).setCellValue("一桌三椅组合");
            combo.createCell(1).setCellValue("WG-SET-001");
            combo.createCell(2).setCellValue("组合套餐");
            combo.createCell(5).setCellValue("5999");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @org.junit.jupiter.api.Test
    void forwardFillKeyColumns_shouldAlsoFillCategoryCode() throws Exception {
        // A9：下填拆分为结构性字段（整列）+ 自由文本字段（合并单元格范围内）；
        // physicalLayout 传 null 时自由文本列不下填，结构性字段行为不变

        java.util.Map<String, String> mapping = java.util.Map.of(
            "型号", "externalCode", "类别", "categoryCode");
        java.util.List<java.util.Map<String, String>> rows = new java.util.ArrayList<>();
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "A001", "类别", "茶桌")));
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "", "类别", "")));

        ExcelRowCleaning.forwardFillKeyColumns(rows, mapping, null);

        // 合并单元格语义的后续空行应继承上一行的型号与品类
        assertEquals("A001", rows.get(1).get("型号"));
        assertEquals("茶桌", rows.get(1).get("类别"));
    }

    @Test
    void forwardFillKeyColumns_shouldNotFillDownDescriptionWithoutMergedRange() throws Exception {
        // A9：description/materialTags 自由文本列无合并单元格信息（physicalLayout=null）时不下填，
        // 避免整列无差别下填把上一产品的描述污染到无关行

        java.util.Map<String, String> mapping = java.util.Map.of(
            "型号", "externalCode", "描述", "description", "材质", "materialTags");
        java.util.List<java.util.Map<String, String>> rows = new java.util.ArrayList<>();
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "A001", "描述", "真皮沙发", "材质", "牛皮")));
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "", "描述", "", "材质", "")));

        ExcelRowCleaning.forwardFillKeyColumns(rows, mapping, null);

        // 结构性字段（型号）仍整列下填；自由文本字段（描述/材质）不下填
        assertEquals("A001", rows.get(1).get("型号"));
        assertEquals("", rows.get(1).get("描述"), "无合并单元格信息时描述不得下填");
        assertEquals("", rows.get(1).get("材质"), "无合并单元格信息时材质标签不得下填");
    }

    @Test
    void entryMerges_shouldShareNameMaterialAndSwatchAcrossSparsePhysicalRows() {
        var merged = List.of(new ExcelPhysicalLayout.RowRange(38, 49));
        var layout = new ExcelPhysicalLayout.PhysicalLayout(
            List.of(38, 41, 44, 47, 50), Set.of(), 0, 4, List.of(), "木制产品",
            List.of("产品编号", "产品名称", "材质", "色板", "木制面"),
            Map.of("产品名称", merged, "材质", merged, "色板", merged), List.of());
        var mapping = Map.of("产品编号", "externalCode", "产品名称", "productName", "材质", "materialTags");
        List<Map<String, String>> rows = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            rows.add(new HashMap<>(Map.of("__rowIndex__", String.valueOf(39 + 3 * i), "__entrySection__", "0",
                "产品编号", "B40010" + (i + 1), "木制面", String.valueOf(5850 + 450 * i))));
        }
        rows.getFirst().putAll(Map.of("产品名称", "书桌", "材质", "红橡木+实木多层板+白绳", "色板", "CL08"));
        rows.add(new HashMap<>(Map.of("__rowIndex__", "51", "__entrySection__", "0", "产品编号", "B5301")));

        ExcelRowCleaning.forwardFillKeyColumns(rows, mapping, layout);

        for (int i = 1; i < 4; i++) {
            var row = rows.get(i);
            assertEquals("书桌", ExcelRowFields.resolveRowProductName(row, mapping));
            assertEquals("红橡木+实木多层板+白绳", row.get("材质"));
            assertEquals("CL08", row.get("色板"));
            assertEquals(Map.of("产品名称", "39", "材质", "39", "色板", "39"), EntryAttributes.inherited(row));
            assertEquals("B40010" + (i + 1), ExcelRowFields.resolveRowGroupingCode(row, mapping));
            assertEquals(String.valueOf(5850 + 450 * i), row.get("木制面"));
        }
        assertNull(rows.getLast().get("产品名称"));
        assertNull(rows.getLast().get("材质"));
        assertNull(rows.getLast().get("色板"));
        assertNull(rows.getLast().get("__mergedProductGroup__"));
    }

    @Test
    void entryMerges_shouldStopAtSectionChangesAndRepeatedHeaders() {
        var layout = new ExcelPhysicalLayout.PhysicalLayout(
            List.of(1, 3, 5), Set.of(), 0, 1, List.of(), "木制产品", List.of("型号", "品名"),
            Map.of("品名", List.of(new ExcelPhysicalLayout.RowRange(1, 5))), List.of());
        for (boolean repeated : List.of(false, true)) {
            var first = new HashMap<>(Map.of("__entrySection__", "0", "__rowIndex__", "2", "品名", "书桌"));
            var boundary = new HashMap<>(Map.of("__entrySection__", repeated ? "0" : "1", "__rowIndex__", "4"));
            if (repeated) boundary.putAll(Map.of("型号", "型号", "品名", "品名"));
            var last = new HashMap<>(Map.of("__entrySection__", repeated ? "0" : "1", "__rowIndex__", "6"));

            ExcelRowCleaning.forwardFillKeyColumns(List.of(first, boundary, last), Map.of("品名", "productName"), layout);

            assertNotNull(first.get("__mergedProductGroup__"));
            assertNull(boundary.get("__mergedProductGroup__"));
            assertNull(last.get("__mergedProductGroup__"));
            assertNull(last.get("品名"));
        }
    }

    @Test
    void entryMerges_shouldKeepExistingValuesAndNeverCopyPricesOrFormulas() {
        var merged = List.of(new ExcelPhysicalLayout.RowRange(59, 60));
        var headers = List.of("色卡编号", "色板编号", "色号", "颜色", "台面", "配置", "色板单价", "交期");
        Map<String, List<ExcelPhysicalLayout.RowRange>> ranges = new HashMap<>();
        headers.forEach(header -> ranges.put(header, merged));
        var layout = new ExcelPhysicalLayout.PhysicalLayout(
            List.of(59, 60), Set.of(), 0, 7, List.of(), "木制产品", headers, ranges, List.of());
        var first = new HashMap<>(Map.of("__entrySection__", "0", "__rowIndex__", "60",
            "色卡编号", "CL08+CL09", "色板编号", "CL08", "色号", "CL09", "颜色", "深色",
            "台面", "¥ 4,350", "配置", "3900", "色板单价", "300", "交期", "七天"));
        first.put("__formula__交期", "D60");
        var next = new HashMap<>(Map.of("__entrySection__", "0", "__rowIndex__", "61", "颜色", "浅色"));

        ExcelRowCleaning.forwardFillKeyColumns(List.of(first, next), Map.of("配置", "__PRICE__:factoryPrice"), layout);

        assertEquals("CL08+CL09", next.get("色卡编号"));
        assertEquals("CL08", next.get("色板编号"));
        assertEquals("CL09", next.get("色号"));
        assertEquals("浅色", next.get("颜色"));
        assertNull(next.get("台面"));
        assertNull(next.get("配置"));
        assertNull(next.get("色板单价"));
        assertNull(next.get("交期"));
        assertEquals(Map.of("色卡编号", "60", "色板编号", "60", "色号", "60"), EntryAttributes.inherited(next));
    }

    @Test
    void forwardFillKeyColumns_shouldFillDownDescriptionWithinMergedRange() throws Exception {
        // A9：description 列存在纵向合并单元格时，仅在合并范围内下填，范围外的行不受影响
        var mergedRange = new ExcelPhysicalLayout.RowRange(1, 2);
        var layout = new ExcelPhysicalLayout.PhysicalLayout(
            java.util.List.of(1, 2, 3), java.util.Set.of(), 0, 2,
            java.util.List.of(), "Sheet1", java.util.List.of("型号", "描述"),
            java.util.Map.of("描述", java.util.List.of(mergedRange)), java.util.List.of());


        java.util.Map<String, String> mapping = java.util.Map.of("型号", "externalCode", "描述", "description");
        java.util.List<java.util.Map<String, String>> rows = new java.util.ArrayList<>();
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "A001", "描述", "真皮沙发")));
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "", "描述", "")));
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "B002", "描述", "")));

        ExcelRowCleaning.forwardFillKeyColumns(rows, mapping, layout);

        assertEquals("真皮沙发", rows.get(1).get("描述"), "合并范围内的空白行应继承合并值");
        assertEquals("", rows.get(2).get("描述"), "合并范围外的行不得被污染");
    }

    @Test
    void confirmAndImport_shouldApplyPreviewEdits() throws IOException {
        // 用户在数据清洗页修改单元格后，导入时应以编辑值为准
        byte[] excelBytes = createExcelWithCategoryAndNameOnly();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCategoryAndNameOnly()));
        stubCommonDicts();

        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        PreviewEdit edit = new PreviewEdit();
        edit.setRowIndex(2);
        edit.setHeader("名称");
        edit.setValue("编辑后的名称");
        request.setPreviewEdits(List.of(edit));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        assertEquals("编辑后的名称", rspuCaptor.getValue().getProductName(), "previewEdit 应覆盖原始名称");
    }

    @Test
    void confirmAndImport_shouldSkipRowsMarkedByUser() throws IOException {
        // 用户在数据清洗页标记某行跳过，导入时应忽略该行
        byte[] excelBytes = createExcelWithTwoCategoryAndNameRows();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithTwoCategoryAndNameRows()));
        stubCommonDicts();

        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        // 跳过第二个数据行（物理行号 3，1-based）
        request.setSkipRows(List.of(3));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getTotalRows(), "过滤后应只剩 1 行");
        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        // 验证只创建了 1 个 RSPU
        verify(rspuMapper, times(1)).insert(any(RspuMaster.class));
    }

    @Test
    void oldTemplatePreservesDescriptionButNeverUsesPackagingAsFallback() {
        var mapping = Map.of("品类", "categoryCode", "包装尺寸", "description,dimensions",
            "产品尺寸图", "dimensions", "尺寸", "dimensions");
        for (String size : List.of("", "560*590*820")) {
            com.rsdp.dto.excel.ProductImportRow row = excelRowFields.buildProductImportRow(Map.of("品类", "OF", "包装尺寸", "650*340*660MM", "产品尺寸图", "=DISPIMG(ID,1)", "尺寸", size),
                mapping, null, null, null, Map.of(), null);
            assertEquals("650*340*660MM", row.getDescription());
            assertEquals(size.isEmpty() ? null : size, row.getDimensionsText());
            if (size.isEmpty()) assertNull(row.getKeySpecs());
        }
    }
}
