package com.rsdp.service.entry;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.RspuMaster;
import com.rsdp.security.SecurityOperatorContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.HashMap;
import java.util.Map;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

class ExcelAiImportCategoriesTest extends ExcelAiImportScenario {

    @Test
    void confirmAndImport_shouldResolveChineseCategoryViaDictName() throws IOException {
        // 品类中文名归一：字典中文名精确匹配（茶桌/沙发等中文品名 → 字典码）
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithCategoryValues("沙发"),
            "{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCategoryValues("沙发")));
        stubCategoryDicts();
        when(dictResolverService.resolveCodeByName("category", "沙发")).thenReturn("FS");
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("品类", "categoryCode", "名称", "productName"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        assertEquals("FS", rspuCaptor.getValue().getCategoryCode(), "中文品名「沙发」应归一为字典码 FS");
    }

    @Test
    void confirmAndImport_shouldResolveChineseCategoryViaAlias() throws IOException {
        // 品类中文名归一：字典名不中的方言（茶桌）走别名库
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithCategoryValues("茶桌"),
            "{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCategoryValues("茶桌")));
        stubCategoryDicts();
        // 3.4：行内别名解析走批次预载内存快照（loadAliases 一次预载，行内不再 resolveAlias 单查）
        when(dictAliasService.loadAliases(org.mockito.ArgumentMatchers.<java.util.Collection<String>>any()))
            .thenReturn(java.util.Map.of("category", java.util.Map.of("茶桌", "TB")));
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("品类", "categoryCode", "名称", "productName"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        assertEquals("TB", rspuCaptor.getValue().getCategoryCode(), "方言「茶桌」应经别名库归一为 TB");
        // 行内不再逐值单查别名库（预载内存命中）
        verify(dictAliasService, never()).resolveAlias(anyString(), anyString());
    }

    @Test
    void confirmAndImport_shouldPreloadAliasesAndLeadTimeRulesOncePerBatch() throws IOException {
        // 3.4 批次级预载治理：别名/交期规则各一把查询进内存，行级 tracking 每行仅一次 stage 落库
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithCategoryValues("FS"),
            "{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCategoryValues("FS")));
        stubCategoryDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("品类", "categoryCode", "名称", "productName"));
        request.setDefaultFactoryCode("F001");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        // 别名：批次预载一次，行内不再逐值单查
        verify(dictAliasService, times(1))
            .loadAliases(org.mockito.ArgumentMatchers.<java.util.Collection<String>>any());
        verify(dictAliasService, never()).resolveAlias(anyString(), anyString());
        // 交期规则：按批次工厂预载一次，行内不再逐行查库（5 参实时计算入口不再被导入链路调用）
        verify(factoryLeadTimeRuleService, times(1)).listActiveRules("F001");
        verify(factoryLeadTimeRuleService, never())
            .calculateLeadTime(anyString(), any(), any(), anyString(), anyInt());
        // 行级 tracking：每行仅首个 stage（build_product_row）落库一次，中间态不再逐步写
        verify(excelImportRowService, times(1)).updateStage(any(), eq("build_product_row"));
        verify(excelImportRowService, times(1)).updateStage(any(), anyString());
        // 价格投影：批次级延迟重算作用域开启一次（行内 RSKU upsert 不再逐次重算）
        verify(rspuPriceSummaryService, times(1)).openDeferralScope();
    }

    @Test
    void confirmAndImport_shouldPreferUserCategoryMappingAndLearnAlias() throws IOException {
        // 用户确认映射优先级最高（高于字典名/别名），导入后写回别名库自学习
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithCategoryValues("茶桌"),
            "{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCategoryValues("茶桌")));
        stubCategoryDicts();
        // 字典名层会解析出 FS，但用户确认映射指定 TB，应优先采用 TB（本桩故意不命中：验证短路）
        lenient().when(dictResolverService.resolveCodeByName("category", "茶桌")).thenReturn("FS");
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("品类", "categoryCode", "名称", "productName"));
        request.setCategoryMapping(Map.of("茶桌", "TB"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        assertEquals("TB", rspuCaptor.getValue().getCategoryCode(), "用户确认映射应优先于字典名解析");
        verify(dictResolverService, never()).resolveCodeByName(anyString(), anyString());
        // 用户确认的映射写回别名库自学习
        verify(dictAliasService).saveAlias(eq("category"), eq("茶桌"), eq("TB"), any());
        // P3-7：别名自学习写回 dict_alias 有批次级汇总审计（一条，detail 含码值映射）
        ArgumentCaptor<Object> auditDetailCaptor = ArgumentCaptor.forClass(Object.class);
        verify(auditLogService).logCreate(eq("dict_alias"), eq("category"), auditDetailCaptor.capture(), any());
        @SuppressWarnings("unchecked")
        Map<String, Object> auditDetail = (Map<String, Object>) auditDetailCaptor.getValue();
        assertEquals(1, auditDetail.get("learnedCount"));
        assertEquals(Map.of("茶桌", "TB"), auditDetail.get("mappings"));
    }

    @Test
    void confirmAndImport_shouldKeepRawCategoryWhenUnresolvable() throws IOException {
        // 无法解析的品类词：保留原值，validateRow 报「品类码不存在」（行为兼容）
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithCategoryValues("未知品类"),
            "{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCategoryValues("未知品类")));
        stubCategoryDicts();

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("品类", "categoryCode", "名称", "productName"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(0, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertTrue(result.getFailures().get(0).getReason().contains("品类码不存在"),
            "失败原因: " + result.getFailures().get(0).getReason());
        verify(rspuMapper, never()).insert(any(RspuMaster.class));
    }

    @Test
    void previewMapping_shouldSuggestCategoryMappingsViaDictAliasAndAi() throws IOException {
        // 预览品类映射建议：字典名命中 dict、别名库命中 alias、未解析词 AI 归一
        byte[] excelBytes = createExcelWithCategoryValues("沙发", "方凳", "茶桌");
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}")
            .thenReturn("[{\"rawValue\":\"茶桌\",\"dictCode\":\"TB\"}]");
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            batch.setBatchId("BATCH-TEST");
            return 1;
        });
        when(dictService.listByType("category")).thenReturn(List.of(
            createDict("category", "SF", "沙发"),
            createDict("category", "TB", "茶几"),
            createDict("category", "FC", "柜类")));
        when(dictAliasService.resolveAliases(eq("category"), any())).thenReturn(Map.of("方凳", "FC"));

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");

            ExcelAiMappingResponse response = excelAiImportService.previewMapping(file);

            assertNotNull(response);
            assertEquals(3, response.getCategoryMappings().size());
            Map<String, com.rsdp.dto.response.CategoryMappingItem> byRaw = new java.util.HashMap<>();
            for (com.rsdp.dto.response.CategoryMappingItem item : response.getCategoryMappings()) {
                byRaw.put(item.getRawValue(), item);
            }
            assertEquals("SF", byRaw.get("沙发").getSuggestedCode());
            assertEquals("dict", byRaw.get("沙发").getSource());
            assertEquals("FC", byRaw.get("方凳").getSuggestedCode());
            assertEquals("alias", byRaw.get("方凳").getSource());
            assertEquals("TB", byRaw.get("茶桌").getSuggestedCode());
            assertEquals("ai", byRaw.get("茶桌").getSource());
        }

        verify(visionService, times(2)).chatText(anyString(), anyString());
    }

    @Test
    void previewMapping_shouldDegradeCategorySuggestionWhenAiFails() throws IOException {
        // AI 品类归一调用失败：未解析词降级为 none，不阻断预览
        byte[] excelBytes = createExcelWithCategoryValues("茶桌");
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}")
            .thenThrow(new RuntimeException("AI down"));
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            batch.setBatchId("BATCH-TEST");
            return 1;
        });
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "TB", "茶几")));

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");

            ExcelAiMappingResponse response = excelAiImportService.previewMapping(file);

            assertNotNull(response);
            assertEquals("BATCH-TEST", response.getBatchId());
            assertEquals(1, response.getCategoryMappings().size());
            assertEquals("茶桌", response.getCategoryMappings().get(0).getRawValue());
            assertNull(response.getCategoryMappings().get(0).getSuggestedCode());
            assertEquals("none", response.getCategoryMappings().get(0).getSource());
        }
    }

    private void stubCategoryDicts() {
        when(dictService.listByType("category")).thenReturn(List.of(
            createDict("category", "FS", "沙发"),
            createDict("category", "TB", "茶几")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
    }

    private byte[] createExcelWithCategoryValues(String... categoryValues) {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("品类");
            header.createCell(1).setCellValue("名称");
            for (int i = 0; i < categoryValues.length; i++) {
                var row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(categoryValues[i]);
                row.createCell(1).setCellValue("产品" + (i + 1));
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void confirmAndImport_shouldNotLearnInvalidCategoryAlias() throws IOException {
        // P2-6：写回别名库前校验目标码是合法 category 字典码，非法值跳过不写
        ExcelImportBatch savedBatch = prepareCategoryBatch(createExcelWithCategoryValues("茶桌"),
            "{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCategoryValues("茶桌")));
        stubCategoryDicts();
        // 行级品类解析走字典名命中（与类别名学习校验相互独立）
        when(dictResolverService.resolveCodeByName("category", "茶桌")).thenReturn("TB");
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("品类", "categoryCode", "名称", "productName"));
        // 非法字典码 XX + 合法字典码 FS（合法条目仍应写回）
        request.setCategoryMapping(Map.of("茶桌", "XX", "方凳", "FS"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        verify(dictAliasService, never()).saveAlias(eq("category"), eq("茶桌"), eq("XX"), any());
        verify(dictAliasService, times(1)).saveAlias(eq("category"), eq("方凳"), eq("FS"), any());
    }

    @Test
    void confirmAndImport_shouldResolveCategoryFromSheetName() throws IOException {
        // 无品类列的多 Sheet 文件：sheet 名「沙发」经字典中文名归一为品类码 FS
        byte[] excelBytes = createExcelOnNamedSheet("沙发");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelOnNamedSheet("沙发")));
        stubCommonDicts();
        when(dictResolverService.resolveCodeByName("category", "沙发")).thenReturn("FS");
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        // 故意不给 categoryHint：品类应完全由 sheet 名归一

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        assertEquals("FS", rspuCaptor.getValue().getCategoryCode(), "sheet 名「沙发」应归一为品类码 FS");
    }

    private byte[] createExcelOnNamedSheet(String sheetName) {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet(sheetName);
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("名称");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("ABC-001");
            data.createCell(1).setCellValue("休闲椅A");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
