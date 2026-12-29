package com.rsdp.service.entry;

import com.rsdp.service.factory.SupplierIdentityResolutionService;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiImportSubmitResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ExcelImportAttempt;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.RspuMaster;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.TransactionStatus;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

import javax.imageio.ImageIO;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.atLeastOnce;

/** 批次场景的共用存根、样本构造与同步执行入口。 */
@ExtendWith(MockitoExtension.class)
abstract class ExcelAiImportScenario extends ExcelImportFixture {

    @BeforeEach
    void setUp() {
        lenient().when(dictService.listByType("grade")).thenReturn(List.of(createDict("grade", "ST", "职员级")));
        lenient().when(excelImportRowService.initRow(anyString(), anyInt(), anyString(), anyMap(), any()))
            .thenAnswer(inv -> System.nanoTime());
        lenient().when(rspuCodeService.assignCode(anyString(), anyString(), anyString()))
            .thenReturn("FS-MC-001-M");
        lenient().when(factoryLeadTimeRuleService.calculateLeadTime(anyString(), any(), any(), anyString(), anyInt()))
            .thenReturn(null);
        // 3.4：行内别名解析改走批次预载内存快照（loadAliases），默认空快照；个别用例覆盖
        lenient().when(dictAliasService.loadAliases(org.mockito.ArgumentMatchers.<java.util.Collection<String>>any()))
            .thenReturn(java.util.Map.of());
        // 默认批次可抢占导入权（P1-6 并发防护）；个别测试可覆盖为 0 模拟冲突
        lenient().when(batchMapper.claimForImport(anyString())).thenReturn(1);
        // P0-B3：confirm 成功写 confirmed_revision 指针（CAS 成功；模拟写库回写，
        // executeImport 重选批次后 revalidate 可见 confirmed_revision）
        lenient().when(batchMapper.confirmRevision(anyString(), anyLong(), any())).thenAnswer(inv -> {
            ExcelImportBatch selected = batchMapper.selectById(inv.getArgument(0));
            if (selected != null) {
                selected.setConfirmedRevision(inv.getArgument(1));
                selected.setConfirmedBy(inv.getArgument(2));
            }
            return 1;
        });
        // previewMapping 的 saveBatch 使用编程式事务（P1-7），单测中事务管理器全部 mock
        lenient().when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        lenient().when(dataScopeHelper.canAccessFactory(anyString())).thenReturn(true);
        // 默认按平台员工（ALL）数据范围：现有用例维持全量更新共享字段的原行为；
        // 工厂身份用例覆盖为 FACTORY_LIST（阶段 1.3 归属收窄）
        lenient().when(dataScopeHelper.currentDataScope()).thenReturn(DataScope.ALL);
        // 阶段 1.3：新建 RSPU 行的变体创建改走 createVariantForEntry 录入旁路；
        // 委托到 createVariant 桩，既有用例的 thenReturn/thenAnswer 与 verify 计数语义保持不变
        lenient().when(rspuVariantService.createVariantForEntry(anyString(), any()))
            .thenAnswer(inv -> rspuVariantService.createVariant(inv.getArgument(0), inv.getArgument(1)));
        // 默认工厂编码存在；个别测试可覆盖为 null 模拟填错编码
        lenient().when(factoryMasterMapper.selectById(anyString()))
            .thenReturn(new com.rsdp.entity.FactoryMaster());
        // P0-B2：previewMapping 生成首版 immutable Snapshot（revision=1）；默认桩返回 revision=1 的 Header
        lenient().when(previewSnapshotService.createNextRevision(any())).thenAnswer(inv -> {
            com.rsdp.entity.ExcelImportPreviewRevision revision = new com.rsdp.entity.ExcelImportPreviewRevision();
            revision.setBatchId(((ExcelImportPreviewSnapshotService.CreateRevisionCommand) inv.getArgument(0)).getBatchId());
            revision.setPreviewRevision(1L);
            return revision;
        });
        // P0-F：Attempt 执行内核桩——confirm 创建 pending Attempt（携带物化 Policy 正文+Hash），
        // executeImport 校验/抢占/心跳/组执行全部放行（Attempt 语义由 ExcelImportAttemptServiceTest 覆盖）
        java.util.Map<String, ExcelImportAttempt> attempts = new HashMap<>();
        lenient().when(attemptService.createAttemptWithItems(anyString(), anyLong(), any(), any(), any(), any()))
            .thenAnswer(inv -> {
                com.rsdp.supplychain.policy.ImportPolicyMaterializer.MaterializedPolicy mp = inv.getArgument(2);
                ExcelImportAttempt attempt = new ExcelImportAttempt();
                attempt.setAttemptId("IATT-" + attempts.size());
                attempt.setBatchId(inv.getArgument(0));
                attempt.setPreviewRevision(inv.getArgument(1));
                attempt.setStatus(ExcelImportAttempt.STATUS_PENDING);
                attempt.setPolicyPayload(mp.policyPayload());
                attempt.setPolicyHash(mp.policyHash());
                attempt.setPolicyHashVersion(mp.policyHashVersion());
                attempt.setPolicySchemaVersion(com.rsdp.supplychain.policy.ImportPolicy.SCHEMA_VERSION);
                attempts.put(attempt.getAttemptId(), attempt);
                return attempt;
            });
        lenient().when(attemptService.getAttempt(anyString()))
            .thenAnswer(inv -> attempts.get(inv.getArgument(0)));
        lenient().when(attemptService.claimForExecution(anyString(), anyString()))
            .thenAnswer(inv -> {
                ExcelImportAttempt attempt = attempts.get(inv.getArgument(0));
                if (attempt == null) {
                    return java.util.Optional.empty();
                }
                attempt.setStatus(ExcelImportAttempt.STATUS_RUNNING);
                return java.util.Optional.of(attempt);
            });
        lenient().when(attemptService.heartbeat(anyString(), anyString())).thenReturn(true);
        lenient().when(attemptService.finalizeAttemptIfComplete(anyString(), anyString()))
            .thenAnswer(inv -> {
                com.rsdp.entity.ExcelImportAttempt attempt = attempts.get(inv.getArgument(0));
                if (attempt == null) {
                    return java.util.Optional.empty();
                }
                // 执行完成：聚合口径由 AttemptItem 终态汇总（测试桩以 {} 回退行循环本地计数）
                attempt.setStatus(com.rsdp.entity.ExcelImportAttempt.STATUS_DONE);
                attempt.setOutcome(com.rsdp.entity.ExcelImportAttempt.OUTCOME_SUCCESS);
                if (attempt.getResultSummary() == null) {
                    attempt.setResultSummary("{}");
                }
                return java.util.Optional.of(attempt);
            });
        lenient().when(attemptService.beginGroup(anyString(), anyString(), anyString())).thenReturn(true);
        lenient().when(attemptService.getItem(anyString(), anyString()))
            .thenAnswer(inv -> {
                com.rsdp.entity.ExcelImportAttemptItem item = new com.rsdp.entity.ExcelImportAttemptItem();
                item.setAttemptId(inv.getArgument(0));
                item.setGroupId(inv.getArgument(1));
                item.setStatus(com.rsdp.entity.ExcelImportAttemptItem.STATUS_RUNNING);
                item.setVariantSuccessCount(0);
                item.setVariantFailedCount(0);
                item.setQuoteSuccessCount(0);
                item.setQuoteFailedCount(0);
                item.setResultSummary("{}");
                return item;
            });
    }

    /**
     * §9 Phase 3 测试辅助：身份解析切换到 {@link SupplierIdentityResolutionService} 后，
     * 「按源商品编码命中既有 RSPU」的桩——同时覆盖批次预加载
     * （resolveBatch + selectBatchIds）与行内 miss 单查（resolve + selectById）两条通路。
     *
     * @param code     行内源商品编码（与 Excel 行编码一致）
     * @param existing 命中的既有 RSPU
     */
    void stubIdentityResolutionHit(String code, RspuMaster existing) {
        SupplierIdentityResolutionService.ResolvedIdentity identity =
            new SupplierIdentityResolutionService.ResolvedIdentity(existing.getRspuId(),
                SupplierIdentityResolutionService.ResolutionSource.LEGACY_EXTERNAL_CODE, null);
        lenient().when(supplierIdentityResolutionService.resolveBatch(any(), any(), anyCollection()))
            .thenReturn(Map.of(code, identity));
        lenient().when(rspuMapper.selectBatchIds(anyCollection())).thenReturn(List.of(existing));
        lenient().when(supplierIdentityResolutionService.resolve(any(), any(), eq(code)))
            .thenReturn(java.util.Optional.of(identity));
        lenient().when(rspuMapper.selectById(existing.getRspuId())).thenReturn(existing);
        lenient().when(rspuMapper.selectForUpdate(existing.getRspuId())).thenReturn(existing);
    }

    /**
     * 阶段 3.2 测试辅助：confirm 已异步化（confirmAndImport 只做校验/抢占/建任务/投递，
     * 立即返回受理状态，不触发行循环），本方法串联 confirmAndImport（受理）→ executeImport
     * （异步执行本体，含任务 input_data 序列化/还原链路），返回导入结果，保持既有用例断言语义不变。
     */
    ExcelAiImportResult confirmAndImport(ExcelAiMappingRequest request) {
        confirmFixturePriceRoles(request);
        ExcelAiImportSubmitResult submit = excelAiImportService.confirmAndImport(request);
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper, atLeastOnce()).insert(taskCaptor.capture());
        AsyncTask importTask = taskCaptor.getAllValues().stream()
            .filter(t -> submit.getTaskId().equals(t.getTaskId()))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("未找到批次导入任务: " + submit.getTaskId()));
        when(asyncTaskMapper.selectById(submit.getTaskId())).thenReturn(importTask);
        return excelAiImportService.executeImport(submit.getTaskId(), submit.getBatchId());
    }

    /** Fixtures for factory-quote flows model the operator's explicit choice for ambiguous price columns. */
    void confirmFixturePriceRoles(ExcelAiMappingRequest request) {
        if (request.getPriceColumnSelections() != null) return;
        ExcelImportBatch batch = batchMapper.selectById(request.getBatchId());
        if (batch == null || batch.getPriceColumns() == null) return;
        try {
            List<PriceColumnInfo> columns = objectMapper.readerForListOf(PriceColumnInfo.class).readValue(batch.getPriceColumns());
            if (columns.stream().noneMatch(column -> "review".equals(column.getRole()))) return;
            List<String> selected = request.getSelectedPriceColumns();
            request.setPriceColumnSelections(columns.stream().map(column -> {
                String role = selected != null && !selected.contains(column.getHeader()) ? "none"
                    : "sales".equals(column.getRole()) ? "sales" : "factory";
                return new com.rsdp.dto.request.PriceColumnSelection(column.getHeader(), role);
            }).toList());
        } catch (IOException e) {
            throw new IllegalStateException("Invalid test price columns", e);
        }
    }

    /**
     * 单行（品类/名称/场景）导入的预览准备：跑通 previewMapping 存批次，返回可直接
     * confirmAndImport 的请求。dict 与 insert 桩由各用例自行覆盖。
     */
    ExcelAiMappingRequest prepareSingleRowImportViaPreview() throws IOException {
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

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(Map.of(
            "品类", "categoryCode",
            "名称", "productName",
            "场景", "sceneTags"
        ));
        return request;
    }

    /**
     * 执行 previewMapping 并返回持久化的批次（品类测试公共前置）。
     */
    ExcelImportBatch prepareCategoryBatch(byte[] excelBytes, String aiMappingJson) throws IOException {
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString())).thenReturn(aiMappingJson);
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");

        ExcelImportBatch savedBatch = new ExcelImportBatch();
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            savedBatch.setBatchId(batch.getBatchId());
            savedBatch.setFileName(batch.getFileName());
            savedBatch.setStoragePath(batch.getStoragePath());
            savedBatch.setStatus(batch.getStatus());
            savedBatch.setPreviewRows(batch.getPreviewRows());
            savedBatch.setColumnMapping(batch.getColumnMapping());
            savedBatch.setPriceColumns(batch.getPriceColumns());
            savedBatch.setTotalRows(batch.getTotalRows());
            return 1;
        });

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            excelAiImportService.previewMapping(file);
        }
        return savedBatch;
    }

    byte[] createMinimalExcelBytes() {
        try (var out = new java.io.ByteArrayOutputStream()) {
            List<List<String>> data = List.of(
                List.of("品类", "名称", "风格"),
                List.of("FS", "休闲椅 A", "中古风")
            );
            com.alibaba.excel.EasyExcel.write(out).sheet("Sheet1").doWrite(data);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    byte[] createExcelWithSceneBytes() {
        try (var out = new java.io.ByteArrayOutputStream()) {
            List<List<String>> data = List.of(
                List.of("品类", "名称", "场景"),
                List.of("FS", "休闲椅 A", "客厅,太空舱")
            );
            com.alibaba.excel.EasyExcel.write(out).sheet("Sheet1").doWrite(data);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    byte[] createExcelWithCategoryAndNameOnly() {
        try (var out = new java.io.ByteArrayOutputStream()) {
            List<List<String>> data = List.of(
                List.of("品类", "名称"),
                List.of("FS", "休闲椅 A")
            );
            com.alibaba.excel.EasyExcel.write(out).sheet("Sheet1").doWrite(data);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    byte[] createExcelWithPriceParentSpan() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            // 第一行表头："价格（PRICE）"只写在首列
            var header1 = sheet.createRow(0);
            header1.createCell(0).setCellValue("型号");
            header1.createCell(1).setCellValue("名称");
            header1.createCell(2).setCellValue("价格（PRICE）");
            // 第二行表头：子表头
            var header2 = sheet.createRow(1);
            header2.createCell(2).setCellValue("A级布");
            header2.createCell(3).setCellValue("AA级布");
            // 数据行
            var data = sheet.createRow(2);
            data.createCell(0).setCellValue("ABC-001");
            data.createCell(1).setCellValue("休闲椅 A");
            data.createCell(2).setCellValue("1999");
            data.createCell(3).setCellValue("2399");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    byte[] createExcelWithMergedCellsAndRepeatedHeader() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            // 表头行 1 + 表头行 2（价格子表头）
            var header1 = sheet.createRow(0);
            header1.createCell(0).setCellValue("型号品名 ITEM NO/DESCRIPTION");
            header1.createCell(1).setCellValue("规格/模块");
            header1.createCell(2).setCellValue("价格（PRICE）");
            header1.createCell(4).setCellValue("交期");
            var header2 = sheet.createRow(1);
            header2.createCell(2).setCellValue("A级布");
            header2.createCell(3).setCellValue("AA级布");
            // 数据行 1：MJ-S96 模块A
            var data1 = sheet.createRow(2);
            data1.createCell(0).setCellValue("MJ-S96");
            data1.createCell(1).setCellValue("模块A");
            data1.createCell(2).setCellValue("8720");
            data1.createCell(3).setCellValue("9500");
            data1.createCell(4).setCellValue("30日");
            // 数据行 2：型号列为空（纵向合并单元格），AA级布价格为空
            var data2 = sheet.createRow(3);
            data2.createCell(1).setCellValue("模块B");
            data2.createCell(2).setCellValue("9780");
            data2.createCell(4).setCellValue("25日");
            // 重复表头行 1 + 2（品类区块分隔处重复出现的表头）
            var repeatHeader1 = sheet.createRow(4);
            repeatHeader1.createCell(0).setCellValue("型号品名 ITEM NO/DESCRIPTION");
            repeatHeader1.createCell(1).setCellValue("规格/模块");
            repeatHeader1.createCell(2).setCellValue("价格（PRICE）");
            var repeatHeader2 = sheet.createRow(5);
            repeatHeader2.createCell(2).setCellValue("A级布");
            repeatHeader2.createCell(3).setCellValue("AA级布");
            // 数据行 3：MJ-S97
            var data3 = sheet.createRow(6);
            data3.createCell(0).setCellValue("MJ-S97");
            data3.createCell(1).setCellValue("模块A");
            data3.createCell(2).setCellValue("5000");
            data3.createCell(3).setCellValue("5500");
            data3.createCell(4).setCellValue("30日");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    byte[] createPng(int rgb) {
        try (var out = new java.io.ByteArrayOutputStream()) {
            // 240×240：超过导入链路"升主图最小 200px"门槛，保证夹具图片具备主图资格
            var image = new BufferedImage(240, 240, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 240; y++) {
                for (int x = 0; x < 240; x++) {
                    image.setRGB(x, y, rgb);
                }
            }
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    byte[] createExcelWithModuleImagesAndLogo() {
        // PNG1：产品主图（行 1 图片列）；PNG2：模块图（行 2 图片列）；PNG3：logo（行 2 数据区域外）
        // 注意：col0 是无表头的空列，图片列在 col1——验证图片列索引用物理列而非 keySet 位置
        // （previewRows 经 jsonb 存储后键序乱序，位置推断会错位）
        byte[] pngPrimary = createPng(0xFF0000);
        byte[] pngDetail = createPng(0x00FF00);
        byte[] pngLogo = createPng(0x0000FF);
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(1).setCellValue("产品图样 PICTURE");
            header.createCell(2).setCellValue("型号品名");
            header.createCell(3).setCellValue("规格/模块");
            header.createCell(4).setCellValue("价格（PRICE）");
            var data1 = sheet.createRow(1);
            data1.createCell(2).setCellValue("MJ-S96");
            data1.createCell(3).setCellValue("模块A");
            data1.createCell(4).setCellValue("8720");
            // 行 2：型号列为空（纵向合并单元格）
            var data2 = sheet.createRow(2);
            data2.createCell(3).setCellValue("模块B");
            data2.createCell(4).setCellValue("9780");

            var helper = workbook.getCreationHelper();
            var drawing = sheet.createDrawingPatriarch();
            // PNG1 锚定：行 1 图片列（col1）
            var anchor1 = helper.createClientAnchor();
            anchor1.setRow1(1); anchor1.setCol1(1); anchor1.setRow2(2); anchor1.setCol2(2);
            drawing.createPicture(anchor1, workbook.addPicture(pngPrimary, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG));
            // PNG2 锚定：行 2 图片列（col1）
            var anchor2 = helper.createClientAnchor();
            anchor2.setRow1(2); anchor2.setCol1(1); anchor2.setRow2(3); anchor2.setCol2(2);
            drawing.createPicture(anchor2, workbook.addPicture(pngDetail, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG));
            // PNG3 锚定：行 2 数据区域外（col6，模拟 logo/二维码）
            var anchor3 = helper.createClientAnchor();
            anchor3.setRow1(2); anchor3.setCol1(6); anchor3.setRow2(3); anchor3.setCol2(7);
            drawing.createPicture(anchor3, workbook.addPicture(pngLogo, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG));
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    byte[] createExcelWithMultiPriceColumns() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            // 第一行表头
            var header1 = sheet.createRow(0);
            header1.createCell(0).setCellValue("型号品名 ITEM NO/DESCRIPTION");
            header1.createCell(1).setCellValue("产品尺寸(厘米) SIZE（CM）");
            header1.createCell(2).setCellValue("材质说明 SIZE");
            header1.createCell(3).setCellValue("价格（PRICE）");
            header1.createCell(4).setCellValue("价格（PRICE）");
            // 第二行表头（子表头）
            var header2 = sheet.createRow(1);
            header2.createCell(3).setCellValue("A级布");
            header2.createCell(4).setCellValue("AA级布");
            // 数据行
            var data = sheet.createRow(2);
            data.createCell(0).setCellValue("ABC-001 休闲椅A");
            data.createCell(1).setCellValue("800*900*1000mm");
            data.createCell(2).setCellValue("A级布/实木框架");
            data.createCell(3).setCellValue("1999");
            data.createCell(4).setCellValue("2399");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    byte[] createExcelWithSinglePriceColumnAndMaterial() {
        // 「实木座椅.xlsx」场景：单列「出厂价」（非「价格-A级布」父子表头）+ 行级材质列
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号品名");
            header.createCell(1).setCellValue("材质说明");
            header.createCell(2).setCellValue("出厂价");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("ABC-001 实木椅");
            data.createCell(1).setCellValue("实木");
            data.createCell(2).setCellValue("1999");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    byte[] createExcelWithVariantNameColumn() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号品名");
            header.createCell(1).setCellValue("规格/模块");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("MJ-S96 休闲椅A");
            data.createCell(1).setCellValue("模块A");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    byte[] createExcelWithCodeAndName() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("名称");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("ABC-001");
            data.createCell(1).setCellValue("休闲椅 A");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    CategoryDict createDict(String dictType, String dictCode, String dictName) {
        CategoryDict dict = new CategoryDict();
        dict.setDictType(dictType);
        dict.setDictCode(dictCode);
        dict.setDictName(dictName);
        return dict;
    }

    void stubCommonDicts() {
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
    }

    byte[] createExcelWithDescriptionAndRetailPrice() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("名称");
            header.createCell(2).setCellValue("功能配置");
            header.createCell(3).setCellValue("含税价");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("MK-8001");
            data.createCell(1).setCellValue("电动沙发");
            data.createCell(2).setCellValue("接触面真皮，电动功能");
            data.createCell(3).setCellValue("1280");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
