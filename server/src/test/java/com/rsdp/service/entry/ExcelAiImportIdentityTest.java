package com.rsdp.service.entry;

import com.rsdp.service.factory.SupplierProductRefService;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.RspuMaster;
import com.rsdp.security.SecurityOperatorContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.atLeastOnce;

class ExcelAiImportIdentityTest extends ExcelAiImportScenario {

    @Test
    void confirmAndImport_shouldSkipWhenExternalCodeExistsAndUpdateDisabled() throws IOException {
        // P1-3：updateIfExists=false（默认）且 externalCode 已存在时，该行标记 skipped
        byte[] excelBytes = createExcelWithCodeAndName();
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

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCodeAndName()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());

        RspuMaster existing = new RspuMaster();
        existing.setRspuId("RSPU-EXIST");
        existing.setExternalCode("ABC-001");
        stubIdentityResolutionHit(existing.getExternalCode(), existing);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setUpdateIfExists(false);

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(0, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        assertEquals(1, result.getSkippedCount(), "已存在且未开启更新的行应计入跳过");
        verify(rspuMapper, never()).insert(any(RspuMaster.class));
        verify(rspuMapper, never()).updateById(any(RspuMaster.class));
        verify(excelImportRowService).markSkipped(any(), org.mockito.ArgumentMatchers.contains("已存在"));
    }

    @Test
    void confirmAndImport_shouldReuseAndUpdateWhenUpdateIfExists() throws IOException {
        // P1-3：updateIfExists=true 且 externalCode 已存在时，复用已有 RSPU 并更新字段，继续建变体/RSKU
        byte[] excelBytes = createExcelWithCodeAndName();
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

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCodeAndName()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());

        RspuMaster existing = new RspuMaster();
        existing.setRspuId("RSPU-EXIST");
        existing.setExternalCode("ABC-001");
        stubIdentityResolutionHit(existing.getExternalCode(), existing);
        // 预加载以后人工已更正 C 维、清空 D 维。更新品名不能把旧快照写回。
        existing.setSixDimTags("""
            {"C":["FS-扶手"],"D":["FS-实木腿"]}
            """);
        RspuMaster current = new RspuMaster();
        current.setRspuId(existing.getRspuId());
        String tags = "{\"C\":[\"FS-无扶手\"]}";
        String marks = """
            {"/sixDimTags/C":{"active":true},"/sixDimTags/D":{"active":true}}
            """;
        current.setSixDimTags(tags);
        current.setManualOverrideFields(marks);
        when(rspuMapper.selectForUpdate(existing.getRspuId())).thenReturn(current);

        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-EXIST");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setUpdateIfExists(true);

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        assertEquals(List.of("RSPU-EXIST"), result.getRspuIds(), "应复用已有 RSPU");
        verify(rspuMapper, never()).insert(any(RspuMaster.class));
        verify(rspuMapper).updateById(argThat((RspuMaster saved) ->
            tags.equals(saved.getSixDimTags()) && marks.equals(saved.getManualOverrideFields())));
        verify(auditLogService, times(1)).logUpdate(eq("rspu_master"), eq("RSPU-EXIST"), any(), any(), any());
        verify(rspuVariantService, times(1)).createVariant(eq("RSPU-EXIST"), any());
        // 无图行不建 AI 识别任务
        verify(asyncTaskMapper, never()).insert(argThat((AsyncTask t) -> "product_entry".equals(t.getTaskType())));
    }

    @Test
    void confirmAndImport_shouldPassFactoryContextToIdentityResolution() throws IOException {
        // §9 Phase 3：身份解析统一经 SupplierIdentityResolutionService，
        // 工厂上下文取请求级 defaultFactoryCode（无则 null，解析入口自行禁止裸 fallback）
        byte[] excelBytes = createExcelWithCodeAndName();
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

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCodeAndName()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());

        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-NEW");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        // 批次预加载以 defaultFactoryCode 作为身份解析工厂上下文
        ArgumentCaptor<String> factoryCaptor = ArgumentCaptor.forClass(String.class);
        verify(supplierIdentityResolutionService, atLeastOnce())
            .resolveBatch(factoryCaptor.capture(), isNull(), anyCollection());
        assertEquals("F001", factoryCaptor.getValue());
    }

    @Test
    void confirmAndImport_sourceCodeReused_shouldFailRowWithoutAutoRebind() throws IOException {
        // §9 Phase 4 / §6.2：同键已绑其他 RSPU（SourceCodeReusedException）时按现有行级失败
        // 语义落失败明细并整行回滚，绝不自动改绑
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
        lenient().when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        // 同码已绑其他 RSPU：resolveOrCreate 抛 SOURCE_CODE_REUSED（§6.2）
        com.rsdp.entity.SupplierProductRef existingRef = new com.rsdp.entity.SupplierProductRef();
        existingRef.setFactoryCode("F001");
        existingRef.setSourceProductCode("MK-8001");
        existingRef.setRspuId("RSPU-OTHER");
        when(supplierProductRefService.resolveOrCreate(any()))
            .thenThrow(new com.rsdp.exception.SourceCodeReusedException(existingRef, "RSPU-NEW"));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setSelectedPriceColumns(List.of());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(0, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertTrue(result.getFailures().get(0).getReason().contains("SOURCE_CODE_REUSED"),
            "失败明细应携带 SOURCE_CODE_REUSED 语义: " + result.getFailures());
        verify(excelImportRowService).markFailed(any(), eq("validate_or_create"),
            org.mockito.ArgumentMatchers.contains("SOURCE_CODE_REUSED"));
        // 行事务回滚：不产生部分落库
        verify(transactionManager, atLeastOnce()).rollback(any());
    }

    @Test
    void confirmAndImport_refHit_shouldRefreshProvenanceOnExistingRspu() throws IOException {
        // §9 Phase 4：重导入命中既有 RSPU（身份解析命中）时，resolveOrCreate 以既有
        // rspuId 复用 Supplier Ref 并刷新 provenance（source_system / import batch）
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

        RspuMaster existing = new RspuMaster();
        existing.setRspuId("RSPU-EXIST");
        existing.setExternalCode("MK-8001");
        existing.setCategoryCode("FS");
        stubIdentityResolutionHit(existing.getExternalCode(), existing);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-EXIST");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setSelectedPriceColumns(List.of());
        request.setCategoryHint("FS");
        request.setUpdateIfExists(true);
        request.setDefaultFactoryCode("F001");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        verify(rspuMapper, never()).insert(any(RspuMaster.class));
        ArgumentCaptor<SupplierProductRefService.ResolveCommand> refCaptor =
            ArgumentCaptor.forClass(SupplierProductRefService.ResolveCommand.class);
        verify(supplierProductRefService).resolveOrCreate(refCaptor.capture());
        assertEquals("RSPU-EXIST", refCaptor.getValue().getRspuId(), "复用既有 RSPU 的 ref 刷新");
        assertEquals("F001", refCaptor.getValue().getFactoryCode());
        assertEquals("MK-8001", refCaptor.getValue().getSourceProductCode());
        assertEquals("excel-ai-import", refCaptor.getValue().getSourceSystem());
        assertEquals(preview.getBatchId(), refCaptor.getValue().getImportBatchId());
    }

    @Test
    void confirmAndImport_shouldBackfillDescriptionAndRetailPriceOnlyWhenBlank() throws IOException {
        // 更新模式：description/retailPrice 只补空缺，不覆盖人工已填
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

        RspuMaster existing = new RspuMaster();
        existing.setRspuId("RSPU-EXIST");
        existing.setExternalCode("MK-8001");
        existing.setDescription("人工已填描述");
        stubIdentityResolutionHit(existing.getExternalCode(), existing);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-EXIST");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setSelectedPriceColumns(List.of());
        request.setCategoryHint("FS");
        request.setUpdateIfExists(true);

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).updateById(rspuCaptor.capture());
        assertEquals("人工已填描述", rspuCaptor.getValue().getDescription(), "人工已填 description 不应被覆盖");
        assertNull(rspuCaptor.getValue().getRetailPrice());
    }
}
