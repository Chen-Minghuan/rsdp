package com.rsdp.service.entry;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuVariant;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.SecurityOperatorContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.TransactionStatus;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExcelAiImportVariantsTest extends ExcelAiImportScenario {

    @Test
    void confirmAndImport_shouldExpandMultiSizeTextIntoSizeVariants() throws IOException {
        byte[] excelBytes = createExcelWithMultiSizeAndPriceColumns();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"产品尺寸\":\"dimensions\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithMultiSizeAndPriceColumns()));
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

        when(rspuVariantService.createVariant(anyString(), any())).thenAnswer(inv -> {
            RspuVariantResponse response = new RspuVariantResponse();
            response.setVariantId("V-" + java.util.UUID.randomUUID());
            return response;
        });

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(preview.getPriceColumns().stream()
            .map(PriceColumnInfo::getHeader).toList());

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(1, result.getSuccessCount());

        // 2 个尺寸 × 2 个材质价格列 = 4 个变体 + 4 条 RSKU
        ArgumentCaptor<com.rsdp.dto.request.RspuVariantCreateRequest> variantCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RspuVariantCreateRequest.class);
        verify(rspuVariantService, times(4)).createVariant(anyString(), variantCaptor.capture());
        verify(rskuService, times(4)).upsertRsku(any());

        List<com.rsdp.dto.request.RspuVariantCreateRequest> requests = variantCaptor.getAllValues();
        // 每个尺寸×材质组合各出现一次，sizeText 正确、displayName 为"尺寸-材质"
        assertTrue(requests.stream().anyMatch(r -> "1.8m".equals(r.getSizeText())
            && "1.8m-A级布".equals(r.getDisplayName())));
        assertTrue(requests.stream().anyMatch(r -> "2.0m".equals(r.getSizeText())
            && "2.0m-AA级布".equals(r.getDisplayName())));
        // 行级行为不变：材质码未识别时降级为原文
        assertTrue(requests.stream().allMatch(r -> r.getMaterialText() != null));
    }

    @Test
    void confirmAndImport_shouldConsumeSingleSizeSpecIntoVariantDimensions() throws IOException {
        // 单规格尺寸文字（如 605*590*810）同样要被消费：变体携带 sizeText 与结构化 dimensions，
        // 不得走 null 路径丢弃尺寸（否则编码补发的变体尺寸回退无数据可用）
        byte[] excelBytes = createExcelWithSingleSizeAndPriceColumn();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"尺寸(W*D*H)\":\"dimensions\",\"出厂价\":\"__PRICE__:出厂价\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithSingleSizeAndPriceColumn()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "座椅")));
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
        when(rspuVariantService.createVariant(anyString(), any())).thenAnswer(inv -> {
            RspuVariantResponse response = new RspuVariantResponse();
            response.setVariantId("V-SINGLE");
            return response;
        });

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(List.of("出厂价"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(1, result.getSuccessCount());

        ArgumentCaptor<com.rsdp.dto.request.RspuVariantCreateRequest> variantCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RspuVariantCreateRequest.class);
        verify(rspuVariantService, times(1)).createVariant(anyString(), variantCaptor.capture());
        com.rsdp.dto.request.RspuVariantCreateRequest variantRequest = variantCaptor.getValue();
        assertEquals("605*590*810", variantRequest.getSizeText());
        assertNotNull(variantRequest.getDimensions(), "单规格尺寸应写入结构化 dimensions");
        assertTrue(variantRequest.getDimensions().contains("605")
            && variantRequest.getDimensions().contains("810"), variantRequest.getDimensions());
        // 价格词「出厂价」不是材质名：显示名不得带「-出厂价」
        assertEquals("605*590*810", variantRequest.getDisplayName());
        // 价格列材质名被价格词清洗置空
        assertTrue(preview.getPriceColumns().stream()
            .allMatch(p -> p.getMaterialName() == null), "价格词不应被当成材质名");
    }

    @Test
    void confirmAndImport_shouldFallbackToDefaultMaterialCodeWhenRowMaterialMissing() throws IOException {
        // 单列「出厂价」+ 数据无材质列：价格列材质名归一失败且行级材质为空时，
        // 应回退请求级默认材质码（对齐 defaultProductLevel 模式），RSKU 创建不再被材质码空卡住
        byte[] excelBytes = createExcelWithSingleSizeAndPriceColumn();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"尺寸(W*D*H)\":\"dimensions\",\"出厂价\":\"__PRICE__:出厂价\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithSingleSizeAndPriceColumn()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "座椅")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of(createDict("material", "WO", "实木")));
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        when(rspuMapper.insert(any(RspuMaster.class))).thenAnswer(inv -> {
            RspuMaster rspu = inv.getArgument(0);
            rspu.setRspuId("RSPU-TEST");
            return 1;
        });
        when(rspuVariantService.createVariant(anyString(), any())).thenAnswer(inv -> {
            RspuVariantResponse response = new RspuVariantResponse();
            response.setVariantId("V-SINGLE");
            return response;
        });

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setDefaultMaterialCode("实木");
        request.setSelectedPriceColumns(List.of("出厂价"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(1, result.getSuccessCount());

        assertTrue(result.getFailures().stream()
            .anyMatch(f -> f.isReviewOnly() && f.getReason().contains("已使用默认材质 WO")),
            "成功使用默认材质只提示复核，不应进入失败重试");
        // 默认材质名归一为 WO 并传到变体与 RSKU 创建请求
        ArgumentCaptor<com.rsdp.dto.request.RskuCreateRequest> rskuCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RskuCreateRequest.class);
        verify(rskuService, times(1)).upsertRsku(rskuCaptor.capture());
        assertEquals("WO", rskuCaptor.getValue().getMaterialCode());
    }

    @Test
    void confirmAndImport_shouldNotThrowNpeWhenPhysicalLayoutNullAndSkipRows() throws IOException {
        // 原始文件读取失败（physicalLayout=null）且用户勾了跳过行时，不得 NPE（降级无图导入）
        byte[] excelBytes = createExcelWithSingleSizeAndPriceColumn();
        ExcelImportBatch savedBatch = prepareCategoryBatch(excelBytes,
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"尺寸(W*D*H)\":\"dimensions\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString())).thenThrow(new IOException("存储读取失败"));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("型号品名", "externalCode,productName", "尺寸(W*D*H)", "dimensions"));
        request.setCategoryHint("FS");
        request.setSelectedPriceColumns(List.of());
        request.setSkipRows(java.util.List.of(999));

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
    }

    @Test
    void confirmAndImport_shouldReuseExistingVariantInNoPriceBranch() throws IOException {
        // 无价格列分支：同"码或原文"组合的已有变体直接复用，不撞唯一索引导致整行失败
        byte[] excelBytes = createExcelWithSingleSizeAndPriceColumn();
        ExcelImportBatch savedBatch = prepareCategoryBatch(excelBytes,
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"尺寸(W*D*H)\":\"dimensions\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(excelBytes));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);

        RspuVariant existingVariant = new RspuVariant();
        existingVariant.setVariantId("V-EXISTING");
        existingVariant.setSizeText("605*590*810");
        when(rspuVariantMapper.selectList(any())).thenReturn(List.of(existingVariant));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("型号品名", "externalCode,productName", "尺寸(W*D*H)", "dimensions"));
        request.setCategoryHint("FS");
        request.setSelectedPriceColumns(List.of()); // 不选任何价格列 → 走无价格列分支

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        verify(rspuVariantService, never()).createVariant(anyString(), any());
    }

    @Test
    void confirmAndImport_shouldRestoreDoneBatchResultWhenTaskCreationFails() throws IOException {
        // 3.2：done 批次重导，抢占成功但建异步任务失败 → 恢复历史结果（status/counts/failures/processedAt），
        // 不退化为 pending（导入主流程已移至 executeImport，confirm 侧失败点收敛为建任务/投递）
        byte[] excelBytes = createExcelWithSingleSizeAndPriceColumn();
        ExcelImportBatch savedBatch = prepareCategoryBatch(excelBytes,
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"尺寸(W*D*H)\":\"dimensions\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        java.time.LocalDateTime previousProcessedAt = java.time.LocalDateTime.of(2026, 8, 27, 10, 0);
        savedBatch.setStatus("done");
        savedBatch.setSuccessCount(80);
        savedBatch.setFailedCount(5);
        savedBatch.setFailures("[]");
        savedBatch.setProcessedAt(previousProcessedAt);

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        // 抢占后建异步任务抛异常（模拟 DB 故障）
        when(asyncTaskMapper.insert(any(AsyncTask.class))).thenThrow(new RuntimeException("DB 故障"));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("型号品名", "externalCode,productName", "尺寸(W*D*H)", "dimensions"));
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");

        assertThrows(RuntimeException.class, () -> excelAiImportService.confirmAndImport(request));

        verify(batchMapper).restoreBatchResult(savedBatch.getBatchId(), 80, 5, "[]", previousProcessedAt);
        verify(batchMapper, never()).resetToPending(anyString());
    }

    private byte[] createExcelWithSingleSizeAndPriceColumn() {
        // 「实木座椅.xlsx」场景：单列「出厂价」+ 单规格尺寸列「尺寸(W*D*H)」（605*590*810 坐高450）
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号品名");
            header.createCell(1).setCellValue("尺寸(W*D*H)");
            header.createCell(2).setCellValue("出厂价");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("WG-H24-31 京墨主椅");
            data.createCell(1).setCellValue("605*590*810\n坐高450");
            data.createCell(2).setCellValue("1180");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void confirmAndImport_shouldPreferVariantDisplayNameField() throws IOException {
        // P0-1：「规格/模块」列映射为 variantDisplayName 标准字段，不应被 productName 覆盖
        byte[] excelBytes = createExcelWithVariantNameColumn();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"规格/模块\":\"variantDisplayName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithVariantNameColumn()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());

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

        // 变体名应取「规格/模块」列（模块A），而不是 productName
        ArgumentCaptor<com.rsdp.dto.request.RspuVariantCreateRequest> variantCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RspuVariantCreateRequest.class);
        verify(rspuVariantService).createVariant(anyString(), variantCaptor.capture());
        assertEquals("模块A", variantCaptor.getValue().getDisplayName());

        // 复合「型号品名」仍应正确拆出型号。
        // §9 Phase 4：external_code 默认不再新写（断言 null）；本请求无 defaultFactoryCode，
        // 无工厂上下文 → 不建立 Supplier Ref（型号只作为行数据进入分组/变体流程）
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        assertNull(rspuCaptor.getValue().getExternalCode());
        verify(supplierProductRefService, never()).resolveOrCreate(any());
    }

    @Test
    void confirmAndImport_shouldReuseVariantForSameDimensions() throws IOException {
        // P1-1：归组模块行尺寸/颜色/材质组合相同（价格列材质未入字典 → 全 NULL），
        // 第二行应复用已有变体继续建 RSKU，而不是重复创建触发唯一索引冲突
        byte[] excelBytes = createExcelWithTwoModuleRows();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode\",\"规格/模块\":\"variantDisplayName\",\"价格\":\"__PRICE__:A级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithTwoModuleRows()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());

        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);

        // 模拟唯一约束语义：已创建的变体按请求持久化码/原文，可被"码或原文"判重命中
        List<RspuVariant> createdVariants = new ArrayList<>();
        when(rspuVariantService.createVariant(anyString(), any())).thenAnswer(inv -> {
            com.rsdp.dto.request.RspuVariantCreateRequest req = inv.getArgument(1);
            RspuVariant variant = new RspuVariant();
            variant.setVariantId("V-" + (createdVariants.size() + 1));
            variant.setSizeCode(req.getSizeCode());
            variant.setSizeText(req.getSizeText());
            variant.setColorCode(req.getColorCode());
            variant.setColorText(req.getColorText());
            variant.setMaterialCode(req.getMaterialCode());
            variant.setMaterialText(req.getMaterialText());
            createdVariants.add(variant);
            RspuVariantResponse resp = new RspuVariantResponse();
            resp.setVariantId(variant.getVariantId());
            return resp;
        });
        when(rspuVariantMapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(createdVariants));
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-1", "RSKU-2");

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(preview.getPriceColumns().stream()
            .map(PriceColumnInfo::getHeader).toList());

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(2, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        assertEquals(0, result.getFailedCount());

        // 两行只创建一个变体，两个 RSKU 都挂在该变体下
        verify(rspuVariantService, times(1)).createVariant(anyString(), any());
        ArgumentCaptor<com.rsdp.dto.request.RskuCreateRequest> rskuCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RskuCreateRequest.class);
        verify(rskuService, times(2)).upsertRsku(rskuCaptor.capture());
        assertEquals("V-1", rskuCaptor.getAllValues().get(0).getVariantId());
        assertEquals("V-1", rskuCaptor.getAllValues().get(1).getVariantId());
        verify(rspuMapper, times(1)).insert(any(RspuMaster.class));
    }

    @Test
    void confirmAndImport_shouldExposeRskuFailureAndBackfillRskuIds() throws IOException {
        // P1-2：RSKU 创建失败不再静默吞掉——记入批次失败明细；成功的 RSKU 回填进行级结果
        byte[] excelBytes = createExcelWithMultiPriceColumns();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"产品尺寸\":\"dimensions\",\"材质说明\":\"materialTags\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithMultiPriceColumns()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        // 材质入字典（A级布/AA级布可解析），避免产生"未识别"警告干扰失败明细计数断言
        when(dictService.listByType("material")).thenReturn(List.of(
            createDict("material", "FA", "A级布"), createDict("material", "FAA", "AA级布")));
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());

        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponseA = new RspuVariantResponse();
        variantResponseA.setVariantId("V-A");
        RspuVariantResponse variantResponseAA = new RspuVariantResponse();
        variantResponseAA.setVariantId("V-AA");
        when(rspuVariantService.createVariant(anyString(), any()))
            .thenReturn(variantResponseA, variantResponseAA);
        // 第一个价格列 RSKU 成功，第二个失败
        when(rskuService.upsertRsku(any()))
            .thenReturn("RSKU-1")
            .thenThrow(new BusinessException("工厂不存在: F001"));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(preview.getPriceColumns().stream()
            .map(PriceColumnInfo::getHeader).toList());

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "行本身仍成功: " + result.getFailures());
        assertEquals(0, result.getFailedCount(), "RSKU 部分失败不计入行失败数");
        assertEquals(1, result.getFailures().size(), "RSKU 失败必须暴露在失败明细中");
        assertTrue(result.getFailures().get(0).getReason().startsWith("工厂报价失败"),
            "失败原因: " + result.getFailures().get(0).getReason());

        // markSuccess 回填真实创建的 rskuIds（不再是空列表）
        verify(excelImportRowService).markSuccess(any(), any(), any(), eq(List.of("RSKU-1")), any(), any(), any());
    }

    private byte[] createExcelWithMultiSizeAndPriceColumns() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header1 = sheet.createRow(0);
            header1.createCell(0).setCellValue("型号品名 ITEM NO/DESCRIPTION");
            header1.createCell(1).setCellValue("产品尺寸(厘米) SIZE（CM）");
            header1.createCell(2).setCellValue("价格（PRICE）");
            header1.createCell(3).setCellValue("价格（PRICE）");
            var header2 = sheet.createRow(1);
            header2.createCell(2).setCellValue("A级布");
            header2.createCell(3).setCellValue("AA级布");
            var data = sheet.createRow(2);
            data.createCell(0).setCellValue("ABC-002 沙发B");
            // 尺寸文字明确写了两个规格 → 应展开为 2 个尺寸变体
            data.createCell(1).setCellValue("1.8m/2.0m");
            data.createCell(2).setCellValue("3999");
            data.createCell(3).setCellValue("4599");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithTwoModuleRows() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号品名");
            header.createCell(1).setCellValue("规格/模块");
            header.createCell(2).setCellValue("价格（PRICE）");
            var data1 = sheet.createRow(1);
            data1.createCell(0).setCellValue("MJ-S96");
            data1.createCell(1).setCellValue("模块A");
            data1.createCell(2).setCellValue("8720");
            // 行 2：型号列为空（纵向合并单元格语义，继承上一行型号）
            var data2 = sheet.createRow(2);
            data2.createCell(1).setCellValue("模块B");
            data2.createCell(2).setCellValue("9780");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @org.junit.jupiter.api.Test
    void resolveRskuProductLevel_shouldFallbackToFactoryPrimaryLevel() throws Exception {
        // 报价侧等级兜底（2026-11-05）：行内 → 请求默认 → 工厂主等级，全空才 null
        java.util.Map<String, java.util.List<CategoryDict>> dictCache = java.util.Map.of(
            "factory_level", java.util.List.of(createDict("factory_level", "S", "豪华"), createDict("factory_level", "A", "高端")));
        com.rsdp.entity.FactoryMaster factory = new com.rsdp.entity.FactoryMaster();
        factory.setFactoryCode("A034");
        factory.setFactoryLevel("A");
        when(factoryMasterMapper.selectById("A034")).thenReturn(factory);

        // 行内值优先
        com.rsdp.dto.excel.ProductImportRow row = new com.rsdp.dto.excel.ProductImportRow();
        row.setProductLevel("s");
        java.util.List<String> issues = new java.util.ArrayList<>();
        assertEquals("S", excelSupplyWriter.resolveRskuProductLevel(row, null, "A034", dictCache, issues));
        assertEquals(0, issues.size());

        // 行内/默认均空 → 工厂主等级兜底 + 行级提示
        row.setProductLevel(null);
        assertEquals("A", excelSupplyWriter.resolveRskuProductLevel(row, null, "A034", dictCache, issues));
        assertEquals(1, issues.size());
        assertTrue(issues.get(0).contains("工厂主等级"), issues.get(0));

        // 请求默认值优先于工厂主等级
        issues.clear();
        assertEquals("S", excelSupplyWriter.resolveRskuProductLevel(row, "S", "A034", dictCache, issues));
        assertEquals(0, issues.size());

        // 无工厂上下文 → null（不兜底）
        assertNull(excelSupplyWriter.resolveRskuProductLevel(row, null, null, dictCache, issues));
    }

    @Test
    void quotedSharedWidthsRequireSeparateRowsBeforeCreatingVariants() {
        assertThrows(BusinessException.class, () -> ExcelAiImportService.validateSizePricing(
            "包装尺寸：2100*900*800 / 产品尺寸：1600/2000*800*730", true));
        ExcelAiImportService.validateSizePricing("1600/2000*800*730 (2/3)", false);
        ExcelAiImportService.validateSizePricing("780*800*780/1800*800*780", true);
        assertThrows(BusinessException.class,
            () -> ExcelAiImportService.validateSizePricing("W1600/2000*800*730", true));
        assertThrows(BusinessException.class,
            () -> ExcelAiImportService.validateSizePricing("1600/2000*800*730 (2/3)", true));
        assertThrows(BusinessException.class,
            () -> ExcelAiImportService.validateSizePricing("870*810/750*810/420H", false));
    }
}
