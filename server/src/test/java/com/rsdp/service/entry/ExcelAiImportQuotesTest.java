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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExcelAiImportQuotesTest extends ExcelAiImportScenario {

    @Test
    void confirmAndImport_shouldRejectFactoryPriceColumnsWithoutDefaultFactoryCode() throws IOException {
        // 存在出厂价价格列但未填写默认工厂编码时，应前置校验失败并给出明确提示，
        // 避免「RSPU+变体建成、RSKU 却未创建」的空心成功。
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithMultiPriceColumns(),
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"产品尺寸\":\"dimensions\",\"材质说明\":\"materialTags\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of(
            "型号品名 ITEM NO/DESCRIPTION", "externalCode,productName",
            "产品尺寸(厘米) SIZE（CM）", "dimensions",
            "材质说明 SIZE", "materialTags"));
        request.setCategoryHint("FS");
        // 故意不设置 defaultFactoryCode

        confirmFixturePriceRoles(request);
        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("默认工厂编码"), "异常信息: " + e.getMessage());
    }

    @Test
    void confirmAndImport_shouldRejectUnknownDefaultFactoryCode() throws IOException {
        // 默认工厂编码填错（如 TESE/TEST 笔误）时，应在抢占前批次级拒绝并给出可读提示，
        // 避免行内映射创建逐行失败且真实原因被事务掩盖（Transaction is already completed）
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithMultiPriceColumns(),
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"产品尺寸\":\"dimensions\",\"材质说明\":\"materialTags\",\"价格-A级布\":\"__PRICE__:A级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(factoryMasterMapper.selectById("TESE")).thenReturn(null);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of(
            "型号品名 ITEM NO/DESCRIPTION", "externalCode,productName",
            "产品尺寸(厘米) SIZE（CM）", "dimensions",
            "材质说明 SIZE", "materialTags"));
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("TESE");

        confirmFixturePriceRoles(request);
        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("默认工厂编码不存在: TESE"), "异常信息: " + e.getMessage());
        // 前置校验失败不得抢占批次（批次保持原状态，历史结果不丢失）
        verify(batchMapper, never()).claimForImport(anyString());
    }

    @Test
    void confirmAndImport_shouldRecordMappingAndSelectedPriceColumnsInRow() throws IOException {
        // 行级记录应同时保存映射字段与选中的价格列，供结果页「查看行级明细」排查。
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithMultiPriceColumns(),
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"产品尺寸\":\"dimensions\",\"材质说明\":\"materialTags\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithMultiPriceColumns()));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponseA = new RspuVariantResponse();
        variantResponseA.setVariantId("V-A");
        RspuVariantResponse variantResponseAA = new RspuVariantResponse();
        variantResponseAA.setVariantId("V-AA");
        when(rspuVariantService.createVariant(anyString(), any()))
            .thenReturn(variantResponseA, variantResponseAA);
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-1", "RSKU-2");

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of(
            "型号品名 ITEM NO/DESCRIPTION", "externalCode,productName",
            "产品尺寸(厘米) SIZE（CM）", "dimensions",
            "材质说明 SIZE", "materialTags"));
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");

        confirmAndImport(request);

        ArgumentCaptor<Map<String, String>> mappedFieldsCaptor = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<List<String>> selectedPriceColumnsCaptor = ArgumentCaptor.forClass(List.class);
        verify(excelImportRowService).initRow(anyString(), anyInt(), eq("product"), anyMap(), any(),
            mappedFieldsCaptor.capture(), selectedPriceColumnsCaptor.capture());
        assertTrue(mappedFieldsCaptor.getValue().containsKey("externalCode"));
        assertTrue(mappedFieldsCaptor.getValue().containsKey("productName"));
        assertEquals(List.of("价格（PRICE）-A级布", "价格（PRICE）-AA级布"),
            selectedPriceColumnsCaptor.getValue());
    }

    @Test
    void confirmAndImport_shouldCreateNoRskuWhenPriceColumnsExplicitlyDeselected() throws IOException {
        // P2-10：显式空数组 → 只建 RSPU + 默认变体，不建 RSKU
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithMultiPriceColumns(),
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"产品尺寸\":\"dimensions\",\"材质说明\":\"materialTags\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        savedBatch.setPriceColumns(savedBatch.getPriceColumns().replace("\"review\"", "\"factory\""));

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithMultiPriceColumns()));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of(
            "型号品名 ITEM NO/DESCRIPTION", "externalCode,productName",
            "产品尺寸(厘米) SIZE（CM）", "dimensions",
            "材质说明 SIZE", "materialTags"));
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(List.of()); // 显式不选任何价格列

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        verify(rskuService, never()).upsertRsku(any());
        // 无价格列时只创建默认变体
        verify(rspuVariantService, times(1)).createVariant(anyString(), any());
    }

    @Test
    void confirmAndImport_shouldDefaultToAllPriceColumnsWhenSelectionAbsent() throws IOException {
        // P2-10：selectedPriceColumns 为 null（未提供）→ 默认全部价格列
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithMultiPriceColumns(),
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"产品尺寸\":\"dimensions\",\"材质说明\":\"materialTags\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        savedBatch.setPriceColumns(savedBatch.getPriceColumns().replace("\"review\"", "\"factory\""));

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithMultiPriceColumns()));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponseA = new RspuVariantResponse();
        variantResponseA.setVariantId("V-A");
        RspuVariantResponse variantResponseAA = new RspuVariantResponse();
        variantResponseAA.setVariantId("V-AA");
        when(rspuVariantService.createVariant(anyString(), any()))
            .thenReturn(variantResponseA, variantResponseAA);
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-1", "RSKU-2");

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of(
            "型号品名 ITEM NO/DESCRIPTION", "externalCode,productName",
            "产品尺寸(厘米) SIZE（CM）", "dimensions",
            "材质说明 SIZE", "materialTags"));
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        // 不设置 selectedPriceColumns（null = 未提供）

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        verify(rskuService, times(2)).upsertRsku(any());
    }

    @Test
    void confirmAndImport_shouldApplyDefaultProductLevelToRspuAndRskuRequest() throws IOException {
        // 请求级默认产品等级（对齐 defaultFactoryCode/defaultMoq）：行内无产品等级列时，
        // defaultProductLevel 经 factory_level 字典归一后落到 RSPU 与 RSKU 创建请求
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithMultiPriceColumns(),
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"产品尺寸\":\"dimensions\",\"材质说明\":\"materialTags\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithMultiPriceColumns()));
        stubCommonDicts();
        when(dictService.listByType("factory_level"))
            .thenReturn(List.of(createDict("factory_level", "A", "A级")));
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-1", "RSKU-2");

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of(
            "型号品名 ITEM NO/DESCRIPTION", "externalCode,productName",
            "产品尺寸(厘米) SIZE（CM）", "dimensions",
            "材质说明 SIZE", "materialTags"));
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        // 填字典名「A级」验证归一为字典码「A」
        request.setDefaultProductLevel("A级");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper, times(1)).insert(rspuCaptor.capture());
        assertEquals("A", rspuCaptor.getValue().getProductLevel(), "默认产品等级应归一后落 RSPU");

        ArgumentCaptor<com.rsdp.dto.request.RskuCreateRequest> rskuCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RskuCreateRequest.class);
        verify(rskuService, times(2)).upsertRsku(rskuCaptor.capture());
        for (com.rsdp.dto.request.RskuCreateRequest rskuRequest : rskuCaptor.getAllValues()) {
            assertEquals("A", rskuRequest.getProductLevel(), "默认产品等级应落到每个 RSKU 创建请求");
        }
    }

    @Test
    void confirmAndImport_shouldRecordRowIssueForInvalidDefaultProductLevel() throws IOException {
        // 非法默认产品等级：记行级 rowIssue（不阻断导入），本行产品等级留空
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithMultiPriceColumns(),
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"产品尺寸\":\"dimensions\",\"材质说明\":\"materialTags\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithMultiPriceColumns()));
        stubCommonDicts();
        when(dictService.listByType("factory_level"))
            .thenReturn(List.of(createDict("factory_level", "A", "A级")));
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-1");

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of(
            "型号品名 ITEM NO/DESCRIPTION", "externalCode,productName",
            "产品尺寸(厘米) SIZE（CM）", "dimensions",
            "材质说明 SIZE", "materialTags"));
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setDefaultProductLevel("不存在的等级");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "非法默认等级不应阻断导入: " + result.getFailures());
        assertTrue(result.getFailures().stream()
                .anyMatch(f -> f.getReason() != null && f.getReason().contains("默认产品等级未识别: 不存在的等级")),
            "应记行级问题: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper, times(1)).insert(rspuCaptor.capture());
        assertNull(rspuCaptor.getValue().getProductLevel(), "非法默认等级时本行产品等级留空");
    }

    @Test
    void confirmAndImport_shouldFallbackToRowMaterialWhenPriceColumnMaterialUnresolved() throws IOException {
        // 单列「出厂价」场景：价格列材质名「出厂价」归一失败时回退行级材质标签（实木→WO），
        // RSKU 正常创建；rowIssue 记录回退而非原文保留
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithSinglePriceColumnAndMaterial(),
            "{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"材质说明\":\"materialTags\",\"出厂价\":\"__PRICE__:出厂价\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithSinglePriceColumnAndMaterial()));
        stubCommonDicts();
        when(dictService.listByType("material"))
            .thenReturn(List.of(createDict("material", "WO", "实木")));
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-1");

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of(
            "型号品名", "externalCode,productName",
            "材质说明", "materialTags"));
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<com.rsdp.dto.request.RskuCreateRequest> rskuCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RskuCreateRequest.class);
        verify(rskuService, times(1)).upsertRsku(rskuCaptor.capture());
        assertEquals("WO", rskuCaptor.getValue().getMaterialCode(), "价格列材质未识别时应回退行级材质码");
        assertTrue(result.getFailures().stream()
                .anyMatch(f -> f.isReviewOnly() && f.getReason().contains("已回退行级材质 WO")),
            "应记录材质回退行级问题: " + result.getFailures());
    }

    @Test
    void confirmAndImport_shouldIgnoreLegacySalesColumnSelection() throws IOException {
        // 旧客户端仍可能发送 sales 角色，该价格列跳过。
        byte[] excelBytes = createExcelWithFactoryAndSalesPrice();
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

        assertEquals(2, preview.getPriceColumns().size(), "出厂价和待核对的价格都应识别为价格列");
        assertEquals(List.of("factory", "review"), preview.getPriceColumns().stream()
            .map(com.rsdp.dto.response.PriceColumnInfo::getRole).toList());

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithFactoryAndSalesPrice()));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-F");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-1");

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        BusinessException missingRole = assertThrows(BusinessException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(missingRole.getMessage().contains("确认价格列用途"));
        request.setPriceColumnSelections(List.of(
            new com.rsdp.dto.request.PriceColumnSelection("出厂价", "factory"),
            new com.rsdp.dto.request.PriceColumnSelection("价格", "sales")));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        // 只有 factory 列建变体 + RSKU
        verify(rspuVariantService, times(1)).createVariant(anyString(), any());
        ArgumentCaptor<com.rsdp.dto.request.RskuCreateRequest> rskuCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RskuCreateRequest.class);
        verify(rskuService, times(1)).upsertRsku(rskuCaptor.capture());
        assertEquals(new java.math.BigDecimal("1999"), rskuCaptor.getValue().getFactoryPrice());
        // 旧 sales 选择不写商品主档。
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        assertNull(rspuCaptor.getValue().getRetailPrice());
    }

    private byte[] createExcelWithFactoryAndSalesPrice() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("名称");
            header.createCell(2).setCellValue("出厂价");
            header.createCell(3).setCellValue("价格");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("ABC-001");
            data.createCell(1).setCellValue("休闲椅A");
            data.createCell(2).setCellValue("1999");
            data.createCell(3).setCellValue("2999");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
