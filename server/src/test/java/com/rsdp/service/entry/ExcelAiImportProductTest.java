package com.rsdp.service.entry;

import com.rsdp.service.dictionary.DictResolverService;
import com.rsdp.service.dictionary.KnowledgeProductTypeService;
import com.rsdp.service.dictionary.SixDimSelectionService;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.security.SecurityOperatorContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.TransactionStatus;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExcelAiImportProductTest extends ExcelAiImportScenario {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"PD,A,双片折屏,C,无连接单片", "DK,C,无明显侧件,D,板式落地侧板"})
    void reviewKeepsImportedTagsAndReportsTheConflictOnThatRow(
            String category, String dim, String first, String otherDim, String second) throws Exception {
        var service = new SixDimSelectionService(new DictResolverService(dictService, objectMapper), null, objectMapper);
        var validation = new ExcelRowValidation(service, objectMapper);
        var product = new com.rsdp.entity.RspuMaster();
        product.setCategoryCode(category);
        var tags = Map.of(dim, first, otherDim, second);
        for (var term : tags.entrySet()) {
            String type = "six_dim_" + term.getKey();
            var item = createDict(type, category + "-" + term.getValue(), term.getValue());
            item.setParentCode(category);
            when(dictService.listByType(type)).thenReturn(List.of(item));
        }
        var row = new com.rsdp.dto.excel.ProductImportRow();
        row.setSixDimTags(objectMapper.writeValueAsString(tags));
        validation.applyImportedSixDim(product, row, false);
        org.assertj.core.api.Assertions.assertThat(product.getSixDimTags()).contains(category + "-" + first, category + "-" + second);
        org.assertj.core.api.Assertions.assertThat(row.getSixDimWarning()).contains(first, second);
        var note = new com.rsdp.dto.response.ExcelAiImportFailure(2, row.getSixDimWarning(), true);
        var saved = objectMapper.writeValueAsString(note);
        org.assertj.core.api.Assertions.assertThat(objectMapper.readValue(saved, note.getClass()).isReviewOnly()).isTrue();
        var failure = new com.rsdp.dto.response.ExcelAiImportFailure(3, "失败");
        org.assertj.core.api.Assertions.assertThat(objectMapper.writeValueAsString(failure)).doesNotContain("reviewOnly");
    }

    @Test
    void importPreservesCorrectedAndExplicitlyClearedAxes() {
        var service = new SixDimSelectionService(new DictResolverService(dictService, objectMapper), null, objectMapper);
        var product = new RspuMaster();
        product.setCategoryCode("FS");
        product.setSixDimTags("{\"C\":[\"FS-无扶手\"]}");
        product.setManualOverrideFields("""
            {"/sixDimTags/C":{"active":true},"/sixDimTags/D":{"active":true}}
            """);
        var item = createDict("six_dim_A", "FS-一字型", "一字型");
        item.setParentCode("FS");
        when(dictService.listByType("six_dim_A")).thenReturn(List.of(item));
        var raw = """
            {"A":"一字型","C":"扶手","D":"木脚"}
            """;
        var tags = new ExcelRowValidation(service, objectMapper).normalizeImportedSixDim(product,raw,false);
        assertEquals(Map.of("A",List.of("FS-一字型"),"C",List.of("FS-无扶手")),com.rsdp.util.SixDimTags.read(tags));
    }

    @Test
    void excelTagsUseTheSameTypeScopeAndConflictRules() {
        var types = org.mockito.Mockito.mock(KnowledgeProductTypeService.class);
        var selection = new SixDimSelectionService(new DictResolverService(dictService, objectMapper), types, objectMapper);
        var validation = new ExcelRowValidation(selection, objectMapper);
        var product = new com.rsdp.entity.RspuMaster();
        product.setCategoryCode("OF");
        product.setProductTypeCode("MEETING_CHAIR");
        when(types.listProfiles("OF","MEETING_CHAIR")).thenReturn(List.of(
            new KnowledgeProductTypeService.TypeProfile("one","会议椅",
                "{\"C\":{\"optionCodes\":[\"OF-固定扶手\",\"OF-无扶手\"]}}","")));
        when(dictService.listByType("six_dim_C")).thenReturn(List.of("固定扶手","无扶手","侧柜").stream().map(name -> {
            var item = new com.rsdp.entity.CategoryDict();
            item.setParentCode("OF");
            item.setDictName(name);
            item.setDictCode("OF-" + name);
            return item;
        }).toList());
        java.util.function.Function<String,String> parse = json -> validation.normalizeImportedSixDim(product, json, false);
        org.assertj.core.api.Assertions.assertThat(parse.apply("{\"C\":\"固定扶手\"}")).isEqualTo("{\"C\":[\"OF-固定扶手\"]}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> parse.apply("{\"C\":\"侧柜\"}")).hasMessageContaining("适用词表");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> parse.apply("{\"C\":[\"无扶手\",\"固定扶手\"]}"))
            .hasMessageContaining("不能同时选择");
    }

    @Test
    void confirmAndImport_shouldCreateRspuForEachRow() throws IOException {
        byte[] excelBytes = createMinimalExcelBytes();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats.officedocument.spreadsheetml.sheet", excelBytes);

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
            return 1;
        });

        ExcelAiMappingResponse preview;
        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            preview = excelAiImportService.previewMapping(file);
        }

        when(batchMapper.selectById(preview.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createMinimalExcelBytes()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of(createDict("style", "MC", "中古风")));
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
        variantResponse.setVariantId("RSPU-TEST-V001");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(Map.of(
            "品类", "categoryCode",
            "名称", "productName",
            "风格", "positioningLabel"
        ));

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(1, result.getTotalRows());
        if (!result.getFailures().isEmpty()) {
            System.out.println("导入失败明细: " + result.getFailures());
        }
        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        assertEquals(1, result.getRspuIds().size());
        assertTrue(result.getRspuIds().get(0).startsWith("RSPU-"));

        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper, times(1)).insert(rspuCaptor.capture());
        RspuMaster created = rspuCaptor.getValue();
        assertEquals("FS", created.getCategoryCode());
        assertEquals("MC", created.getPositioningLabel());
    }

    @Test
    void confirmAndImport_unresolvedSceneTag_shouldSkipInsertCollectAndReportIssue() throws IOException {
        // 2.7：场景标签「客厅」按字典名归一为 LIVING 写入；「太空舱」未命中 scene 字典——
        // 不插 rspu_scene（防复合 FK 违例行回滚）+ 采集 dict_unresolved + 行级提示，行建档成功
        byte[] excelBytes = createExcelWithSceneBytes();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\",\"场景\":\"sceneTags\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithSceneBytes()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of(createDict("style", "MC", "中古风")));
        when(dictService.listByType("scene")).thenReturn(List.of(createDict("scene", "LIVING", "客厅")));
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());

        when(rspuMapper.insert(any(RspuMaster.class))).thenAnswer(inv -> {
            RspuMaster rspu = inv.getArgument(0);
            rspu.setRspuId("RSPU-TEST");
            return 1;
        });
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("RSPU-TEST-V001");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(Map.of(
            "品类", "categoryCode",
            "名称", "productName",
            "场景", "sceneTags"
        ));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        // 只插归一命中的 LIVING；未命中的「太空舱」不插 rspu_scene（4.3 批②：经 helper 落库）
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RspuScene>> sceneCaptor = ArgumentCaptor.forClass(List.class);
        verify(associationHelper).replaceScenes(anyString(), sceneCaptor.capture(), any(), anyBoolean());
        assertEquals("LIVING", sceneCaptor.getValue().get(0).getSceneCode());
        // 采集待治理 + 行级提示（行内问题进批次失败明细但不计 failedCount）
        verify(dictUnresolvedService).record(eq("scene"), eq("太空舱"), isNull(), any());
        assertEquals(1, result.getFailures().size());
        assertTrue(result.getFailures().get(0).getReason().contains("场景标签未识别"));
        assertTrue(result.getFailures().get(0).getReason().contains("太空舱"));
    }

    @Test
    void confirmAndImport_foreignKeyViolation_shouldReportReferenceCheckMessage() throws IOException {
        // 2.7 兜底防线：行事务内残留的外键违例报「数据引用校验失败」并附约束名，不再误报重复导入
        ExcelAiMappingRequest request = prepareSingleRowImportViaPreview();

        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of(createDict("style", "MC", "中古风")));
        when(dictService.listByType("scene")).thenReturn(List.of(createDict("scene", "LIVING", "客厅")));
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        doAnswer(inv -> {
            throw new DataIntegrityViolationException(
                "insert or update on table \"rspu_scene\" violates foreign key constraint \"rspu_scene_dict_fk\"");
        }).when(rspuMapper).insert(any(RspuMaster.class));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(0, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertTrue(result.getFailures().get(0).getReason().contains("数据引用校验失败"));
        assertTrue(result.getFailures().get(0).getReason().contains("rspu_scene_dict_fk"));
        assertFalse(result.getFailures().get(0).getReason().contains("重复导入"));
    }

    @Test
    void confirmAndImport_uniqueViolation_shouldKeepDuplicateImportMessage() throws IOException {
        // 2.7：唯一冲突仍按「重复导入」口径报错（文案细分后不回退）
        ExcelAiMappingRequest request = prepareSingleRowImportViaPreview();

        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of(createDict("style", "MC", "中古风")));
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        doAnswer(inv -> {
            throw new DataIntegrityViolationException(
                "duplicate key value violates unique constraint \"rspu_master_external_code_key\"");
        }).when(rspuMapper).insert(any(RspuMaster.class));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(0, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertTrue(result.getFailures().get(0).getReason().contains("重复导入"));
    }

    @Test
    void confirmAndImport_shouldSaveMultipleStylesWithFirstAsPrimary() throws IOException {
        // 风格列多值（「中古风/奶油风」）：首值为主风格写 positioning_label + is_primary=true，
        // 其余为辅风格写 rspu_style(is_primary=false)
        byte[] excelBytes = createExcelWithMultiStyle();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\",\"风格\":\"positioningLabel\",\"价格\":\"__PRICE__:A级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithMultiStyle()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of(
            createDict("style", "MC", "中古风"),
            createDict("style", "CR", "奶油风")));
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
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(preview.getPriceColumns().stream()
            .map(PriceColumnInfo::getHeader).toList());

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());

        // 主风格写入 positioning_label
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(rspuCaptor.capture());
        assertEquals("MC", rspuCaptor.getValue().getPositioningLabel(), "主字段应存第一个风格");

        // rspu_style 两条：MC 主、CR 辅（4.3 批②：经 helper 落库）
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<com.rsdp.entity.RspuStyle>> styleCaptor = ArgumentCaptor.forClass(List.class);
        verify(associationHelper).replaceStyles(anyString(), styleCaptor.capture(), any(), anyBoolean());
        var styles = styleCaptor.getValue();
        assertEquals("MC", styles.get(0).getStyleCode());
        assertEquals(Boolean.TRUE, styles.get(0).getIsPrimary(), "第一个风格应为主风格");
        assertEquals("CR", styles.get(1).getStyleCode());
        assertEquals(Boolean.FALSE, styles.get(1).getIsPrimary(), "后续风格应为辅风格");
    }

    private byte[] createExcelWithMultiStyle() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("名称");
            header.createCell(2).setCellValue("风格");
            header.createCell(3).setCellValue("价格（PRICE）");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("ABC-001");
            data.createCell(1).setCellValue("休闲椅 A");
            data.createCell(2).setCellValue("中古风/奶油风");
            data.createCell(3).setCellValue("1999");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void officePositioningAcceptsGradeNamesAndCodesOnlyForOfficeFurniture() {
        var row = new com.rsdp.dto.excel.ProductImportRow();
        var dicts = Map.of("style", List.of(createDict("style", "MC", "中古风")),
            "grade", List.of(createDict("grade", "ST", "职员级")));
        row.setCategoryCode("OF");
        assertEquals("ST", ExcelAiImportService.matchPositioning(row, "职员级", dicts));
        assertEquals("ST", ExcelAiImportService.matchPositioning(row, "st", dicts));
        assertEquals("MC", ExcelAiImportService.matchPositioning(row, "中古风", dicts));
        row.setCategoryCode("FS");
        assertNull(ExcelAiImportService.matchPositioning(row, "ST", dicts));
    }

    @org.junit.jupiter.api.Test
    void normalizeRowStylesWithFallback_shouldDegradeUnresolvedStyles() throws Exception {
        // 风格容错（2026-11-04）：未识别风格词降级待识别，不再整行失败
        java.util.Map<String, java.util.List<com.rsdp.entity.CategoryDict>> dictCache = java.util.Map.of(
            "style", java.util.List.of(createDict("style", "MC", "中古风")));
        java.util.List<String> issues = new java.util.ArrayList<>();

        // 全部未识别：置空（createRspu 兜底待识别）
        com.rsdp.dto.excel.ProductImportRow all = new com.rsdp.dto.excel.ProductImportRow();
        all.setPositioningLabel("轻奢");
        ExcelRowValidation.normalizeRowStylesWithFallback(all, dictCache, issues);
        assertNull(all.getPositioningLabel());
        assertEquals(1, issues.size());

        // 部分可识别：保留可识别值，剔除未识别值并记问题
        issues.clear();
        com.rsdp.dto.excel.ProductImportRow partial = new com.rsdp.dto.excel.ProductImportRow();
        partial.setPositioningLabel("中古风,轻奢");
        ExcelRowValidation.normalizeRowStylesWithFallback(partial, dictCache, issues);
        assertEquals("中古风", partial.getPositioningLabel());
        assertEquals(1, issues.size());

        // 全部可识别：原样不动、无问题
        issues.clear();
        com.rsdp.dto.excel.ProductImportRow ok = new com.rsdp.dto.excel.ProductImportRow();
        ok.setPositioningLabel("中古风");
        ExcelRowValidation.normalizeRowStylesWithFallback(ok, dictCache, issues);
        assertEquals("中古风", ok.getPositioningLabel());
        assertEquals(0, issues.size());
    }
}
