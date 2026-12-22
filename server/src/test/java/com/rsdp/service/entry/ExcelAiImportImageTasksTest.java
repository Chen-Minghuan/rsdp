package com.rsdp.service.entry;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.security.SecurityOperatorContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.atLeastOnce;

class ExcelAiImportImageTasksTest extends ExcelAiImportScenario {

    @Test
    void confirmAndImport_shouldPromoteOnlyFirstImageToPrimaryPerRow() throws IOException {
        // P2-13：一行图片列锚多张内嵌图时仅首个升主图，其余降详情图
        byte[] excelBytes = createExcelWithTwoImagesInImageColumn();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode\",\"价格\":\"__PRICE__:A级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithTwoImagesInImageColumn()));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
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
        // 同一行两张产品图合并为一批插入（insertBatch）
        ArgumentCaptor<List<com.rsdp.entity.ImageAssets>> imageCaptor = ArgumentCaptor.forClass(List.class);
        verify(imageAssetsMapper, times(1)).insertBatch(imageCaptor.capture());
        var savedImages = imageCaptor.getValue();
        long primaryCount = savedImages.stream().filter(img -> Boolean.TRUE.equals(img.getPrimary())).count();
        assertEquals(1, primaryCount, "同一 RSPU 只能有一条主图: " + savedImages);
        assertEquals("white_bg", savedImages.get(0).getImageType());
        assertEquals("detail", savedImages.get(1).getImageType());
    }

    @Test
    void confirmAndImport_shouldSkipDuplicateImageByContentHash() throws IOException {
        // 重复/更新导入时同 RSPU 已登记同内容图片（content_hash 命中）应跳过重复登记，不再产生图片副本
        byte[] pngBytes = createPng(0xFFAA00);
        byte[] excelBytes = createExcelWithEmbeddedImage(pngBytes);
        ExcelImportBatch savedBatch = prepareCategoryBatch(excelBytes,
            "{\"mapping\":{\"类别\":\"categoryCode\",\"型号\":\"externalCode,productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(excelBytes));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ImageAssets existing = new ImageAssets();
        existing.setImageId("IMG-OLD");
        existing.setContentHash(com.rsdp.util.ContentHashes.sha256Hex(pngBytes));
        existing.setPrimary(true);
        existing.setStoragePath("images/IMG-OLD.png");
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of(existing));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("类别", "categoryCode", "型号", "externalCode,productName"));
        request.setCategoryHint("FS");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        verify(imageAssetsMapper, never()).insert(any(ImageAssets.class));
    }

    @Test
    void confirmAndImport_shouldNotCreateSecondPrimaryWhenPrimaryExists() throws IOException {
        // 库中已有主图时，本轮新内容图片照常登记但不得再置主图（防多主图并存）
        byte[] pngBytes = createPng(0xFFAA00);
        byte[] excelBytes = createExcelWithEmbeddedImage(pngBytes);
        ExcelImportBatch savedBatch = prepareCategoryBatch(excelBytes,
            "{\"mapping\":{\"类别\":\"categoryCode\",\"型号\":\"externalCode,productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(excelBytes));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ImageAssets existing = new ImageAssets();
        existing.setImageId("IMG-OLD");
        existing.setContentHash("different-hash");
        existing.setPrimary(true);
        existing.setStoragePath("images/IMG-OLD.png");
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of(existing));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("类别", "categoryCode", "型号", "externalCode,productName"));
        request.setCategoryHint("FS");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<List<ImageAssets>> imageCaptor = ArgumentCaptor.forClass(List.class);
        verify(imageAssetsMapper, times(1)).insertBatch(imageCaptor.capture());
        org.junit.jupiter.api.Assertions.assertFalse(imageCaptor.getValue().get(0).getPrimary(),
            "库中已有主图时新登记图片不得再置主图");
    }

    @Test
    void confirmAndImport_updateModeWithoutNewImage_shouldNotCreateAiTask() throws IOException {
        // 0.2 修复：update 模式重导入，行图片被 content_hash 查重跳过（无新图入库）时，
        // 不得因复用库中已有主图而重复创建 AI 识别任务
        byte[] pngBytes = createPng(0xFFAA00);
        byte[] excelBytes = createExcelWithEmbeddedImage(pngBytes);
        ExcelImportBatch savedBatch = prepareCategoryBatch(excelBytes,
            "{\"mapping\":{\"类别\":\"categoryCode\",\"型号\":\"externalCode,productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(excelBytes));
        stubCommonDicts();
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        // 已有 RSPU（externalCode 与 Excel 行一致）+ 库中已登记同内容主图
        RspuMaster existing = new RspuMaster();
        existing.setRspuId("RSPU-EXIST");
        existing.setExternalCode("WG-TEST-001");
        stubIdentityResolutionHit(existing.getExternalCode(), existing);

        ImageAssets existingImage = new ImageAssets();
        existingImage.setImageId("IMG-OLD");
        existingImage.setRspuId("RSPU-EXIST");
        existingImage.setContentHash(com.rsdp.util.ContentHashes.sha256Hex(pngBytes));
        existingImage.setPrimary(true);
        existingImage.setStoragePath("images/IMG-OLD.png");
        when(imageAssetsMapper.selectList(any())).thenReturn(List.of(existingImage));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("类别", "categoryCode", "型号", "externalCode,productName"));
        request.setCategoryHint("FS");
        request.setUpdateIfExists(true);

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        assertEquals(List.of("RSPU-EXIST"), result.getRspuIds(), "应复用已有 RSPU");
        verify(imageAssetsMapper, never()).insertBatch(any());
        // 无新主图入库 → 不建 AI 识别任务
        verify(asyncTaskMapper, never()).insert(argThat((AsyncTask t) -> "product_entry".equals(t.getTaskType())));
        assertTrue(result.getTaskIds().isEmpty());
    }

    @Test
    void confirmAndImport_updateModeSameProductRows_shouldGroupAndCreateTaskOnce() throws IOException {
        // 0.2 修复：update 模式命中已有 RSPU 的行同样开启新产品组——
        // 同一产品的连续模块行正确归组，行 1 新登记主图建一次任务，行 2 同组不再建，
        // 且行 2 不再重复 updateExistingRspu
        byte[] excelBytes = createExcelWithModuleImagesAndLogo();
        ExcelImportBatch savedBatch = prepareCategoryBatch(excelBytes,
            "{\"mapping\":{\"型号品名\":\"externalCode\",\"规格/模块\":\"variantDisplayName\",\"价格\":\"__PRICE__:A级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithModuleImagesAndLogo()));
        stubCommonDicts();

        RspuMaster existing = new RspuMaster();
        existing.setRspuId("RSPU-EXIST");
        existing.setExternalCode("MJ-S96");
        stubIdentityResolutionHit(existing.getExternalCode(), existing);

        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(previewMappingForUpdate(savedBatch));
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setUpdateIfExists(true);

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(2, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        assertEquals(List.of("RSPU-EXIST", "RSPU-EXIST"), result.getRspuIds(), "两个模块行应复用同一已有 RSPU");
        verify(rspuMapper, never()).insert(any(RspuMaster.class));
        // 归组生效：行 2 与行 1 同产品（sameProduct），不再重复更新已有 RSPU
        verify(rspuMapper, times(1)).updateById(any(RspuMaster.class));
        // 行 1 新登记主图 → 建一次 AI 识别任务；行 2 同组且未产生新主图 → 不再建
        verify(asyncTaskMapper, times(1)).insert(argThat((AsyncTask t) -> "product_entry".equals(t.getTaskType())));
        assertEquals(1, result.getTaskIds().size());
    }

    @Test
    void confirmAndImport_shouldCreateRspuAsActiveWhenRowHasNoImage() throws IOException {
        // 阶段 2.1 卡点 2 修复：无图行不会产生 AI 识别任务，RSPU 落库即 active，
        // 不再永久卡在 processing（识别中）
        byte[] excelBytes = createExcelWithCategoryAndNameOnly();
        ExcelImportBatch savedBatch = prepareCategoryBatch(excelBytes,
            "{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(excelBytes));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("品类", "categoryCode", "名称", "productName"));
        request.setCategoryHint("FS");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper, times(1)).insert(rspuCaptor.capture());
        assertEquals("active", rspuCaptor.getValue().getStatus(), "无图行 RSPU 应落库即 active");
        // 无图行不建 AI 识别任务
        verify(asyncTaskMapper, never()).insert(argThat((AsyncTask t) -> "product_entry".equals(t.getTaskType())));
        assertTrue(result.getTaskIds().isEmpty());
    }

    @Test
    void confirmAndImport_shouldCreateRspuAsProcessingWhenRowHasImage() throws IOException {
        // 有图行保持 processing，等异步识别完成后翻转
        byte[] pngBytes = createPng(0xFFAA00);
        byte[] excelBytes = createExcelWithEmbeddedImage(pngBytes);
        ExcelImportBatch savedBatch = prepareCategoryBatch(excelBytes,
            "{\"mapping\":{\"类别\":\"categoryCode\",\"型号\":\"externalCode,productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");

        when(batchMapper.selectById(savedBatch.getBatchId())).thenReturn(savedBatch);
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(excelBytes));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-A");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(savedBatch.getBatchId());
        request.setMapping(Map.of("类别", "categoryCode", "型号", "externalCode,productName"));
        request.setCategoryHint("FS");

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper, times(1)).insert(rspuCaptor.capture());
        assertEquals("processing", rspuCaptor.getValue().getStatus(), "有图行 RSPU 应保持 processing 等识别翻转");
        // 有图行新登记主图 → 建一次 AI 识别任务
        verify(asyncTaskMapper, times(1)).insert(argThat((AsyncTask t) -> "product_entry".equals(t.getTaskType())));
        assertEquals(1, result.getTaskIds().size());

        // A11：AI 识别任务 input_data 的 originalFilename 存真实文件名（objectKey 已有独立字段）
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper, atLeastOnce()).insert(taskCaptor.capture());
        AsyncTask entryTask = taskCaptor.getAllValues().stream()
            .filter(t -> "product_entry".equals(t.getTaskType()))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("未找到 product_entry 任务"));
        assertTrue(entryTask.getInputData().contains("\"originalFilename\":\"test.xlsx\""),
            "originalFilename 应为真实文件名: " + entryTask.getInputData());
        assertTrue(entryTask.getInputData().contains("\"objectKey\":"),
            "objectKey 应保留独立字段: " + entryTask.getInputData());
    }

    private Map<String, String> previewMappingForUpdate(ExcelImportBatch savedBatch) {
        return Map.of("型号品名", "externalCode", "规格/模块", "variantDisplayName", "价格", "__PRICE__:A级布");
    }

    private byte[] createExcelWithEmbeddedImage(byte[] pngBytes) {
        // 图片列（col0）内嵌一张 PNG + 类别/型号两列
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("图片 PICTURE");
            header.createCell(1).setCellValue("类别");
            header.createCell(2).setCellValue("型号");
            var row1 = sheet.createRow(1);
            row1.createCell(1).setCellValue("FS");
            row1.createCell(2).setCellValue("WG-TEST-001");

            var helper = workbook.getCreationHelper();
            var drawing = sheet.createDrawingPatriarch();
            var anchor = helper.createClientAnchor();
            anchor.setRow1(1);
            anchor.setCol1(0);
            anchor.setRow2(2);
            anchor.setCol2(1);
            drawing.createPicture(anchor, workbook.addPicture(pngBytes, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG));

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithTwoImagesInImageColumn() {
        // 一行图片列（col1）锚两张内嵌图
        byte[] pngFirst = createPng(0xFFAA00);
        byte[] pngSecond = createPng(0x00AAFF);
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(1).setCellValue("产品图样 PICTURE");
            header.createCell(2).setCellValue("型号品名");
            header.createCell(3).setCellValue("价格（PRICE）");
            var data1 = sheet.createRow(1);
            data1.createCell(2).setCellValue("MJ-S96");
            data1.createCell(3).setCellValue("8720");

            var helper = workbook.getCreationHelper();
            var drawing = sheet.createDrawingPatriarch();
            int picIdx1 = workbook.addPicture(pngFirst, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG);
            int picIdx2 = workbook.addPicture(pngSecond, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG);
            var anchor1 = helper.createClientAnchor();
            anchor1.setRow1(1); anchor1.setCol1(1); anchor1.setRow2(2); anchor1.setCol2(2);
            drawing.createPicture(anchor1, picIdx1);
            var anchor2 = helper.createClientAnchor();
            anchor2.setRow1(1); anchor2.setCol1(1); anchor2.setRow2(2); anchor2.setCol2(2);
            drawing.createPicture(anchor2, picIdx2);
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
