package com.rsdp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.request.PreviewEdit;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiImportSubmitResult;
import com.rsdp.dto.response.ExcelAiImportStatusResponse;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.ExcelAiPreviewDataResponse;
import com.rsdp.dto.response.PreviewDataRow;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.dto.response.UnmappedColumnInfo;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ExcelImportAttempt;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportRow;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.entity.RspuVariant;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ForbiddenException;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuSceneMapper;
import com.rsdp.mapper.RspuStyleMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.mapper.VariantCodeMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScope;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.storage.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;

/**
 * Excel AI 辅助导入服务测试。
 */
@ExtendWith(MockitoExtension.class)
class ExcelAiImportServiceTest {

    @Mock
    private com.rsdp.service.RspuAssociationHelper associationHelper;

    @InjectMocks
    private ExcelAiImportService excelAiImportService;

    @Mock
    private ExcelImportBatchMapper batchMapper;
    @Mock
    private com.rsdp.mapper.ExcelImportMappingTemplateMapper mappingTemplateMapper;
    @Mock
    private VisionService visionService;
    @Mock
    private RspuMapper rspuMapper;
    @Mock
    private RspuStyleMapper rspuStyleMapper;
    @Mock
    private RspuSceneMapper rspuSceneMapper;
    @Mock
    private RspuVariantMapper rspuVariantMapper;
    @Mock
    private RspuVariantService rspuVariantService;
    @Mock
    private RskuService rskuService;
    @Mock
    private ImageAssetsMapper imageAssetsMapper;
    @Mock
    private AsyncTaskMapper asyncTaskMapper;
    @Mock
    private AsyncTaskProcessor asyncTaskProcessor;
    @Mock
    private StorageService storageService;
    @Mock
    private DictService dictService;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private VariantCodeMapper variantCodeMapper;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private RspuFactoryMappingService rspuFactoryMappingService;
    @Mock
    private FactoryLeadTimeRuleService factoryLeadTimeRuleService;
    @Mock
    private ExcelImportRowService excelImportRowService;
    @Mock
    private DictResolverService dictResolverService;
    @Mock
    private DictAliasService dictAliasService;
    @Mock
    private DictUnresolvedService dictUnresolvedService;
    @Mock
    private RspuPriceSummaryService rspuPriceSummaryService;
    @Mock
    private RspuCodeService rspuCodeService;
    @Mock
    private DataScopeHelper dataScopeHelper;
    @Mock
    private com.rsdp.mapper.FactoryMasterMapper factoryMasterMapper;
    @Mock
    private com.rsdp.mapper.SysUserMapper sysUserMapper;
    @Mock
    private UserRoleService userRoleService;
    @Mock
    private PermissionService permissionService;
    @Mock
    private com.rsdp.security.datascope.DataScopeContext dataScopeContext;
    @Mock
    private SupplierIdentityResolutionService supplierIdentityResolutionService;
    @Mock
    private SupplierProductRefService supplierProductRefService;
    @Mock
    private ExcelImportPreviewSnapshotService previewSnapshotService;
    @Mock
    private ExcelImportAttemptService attemptService;
    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"PD,A,双片折屏,C,无连接单片", "DK,C,无明显侧件,D,板式落地侧板"})
    void reviewKeepsImportedTagsAndReportsTheConflictOnThatRow(
            String category, String dim, String first, String otherDim, String second) throws Exception {
        var service = new SixDimSelectionService(new DictResolverService(dictService, objectMapper), null, objectMapper);
        org.springframework.test.util.ReflectionTestUtils.setField(excelAiImportService,"sixDimSelectionService",service);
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
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(excelAiImportService, "applyImportedSixDim",
            product, row, false);
        org.assertj.core.api.Assertions.assertThat(product.getSixDimTags()).contains(category + "-" + first, category + "-" + second);
        org.assertj.core.api.Assertions.assertThat(row.getSixDimWarning()).contains(first, second);
        var note = new com.rsdp.dto.response.ExcelAiImportFailure(2, row.getSixDimWarning(), true);
        var saved = objectMapper.writeValueAsString(note);
        org.assertj.core.api.Assertions.assertThat(objectMapper.readValue(saved, note.getClass()).isReviewOnly()).isTrue();
        var failure = new com.rsdp.dto.response.ExcelAiImportFailure(3, "失败");
        org.assertj.core.api.Assertions.assertThat(objectMapper.writeValueAsString(failure)).doesNotContain("reviewOnly");
    }

    @Test
    void excelTagsUseTheSameTypeScopeAndConflictRules() {
        var types = org.mockito.Mockito.mock(KnowledgeProductTypeService.class);
        var selection = new SixDimSelectionService(new DictResolverService(dictService, objectMapper), types, objectMapper);
        org.springframework.test.util.ReflectionTestUtils.setField(excelAiImportService,"sixDimSelectionService",selection);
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
        java.util.function.Function<String,String> parse = json -> org.springframework.test.util.ReflectionTestUtils.invokeMethod(
            excelAiImportService, "normalizeImportedSixDim", product, json, false);
        org.assertj.core.api.Assertions.assertThat(parse.apply("{\"C\":\"固定扶手\"}")).isEqualTo("{\"C\":[\"OF-固定扶手\"]}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> parse.apply("{\"C\":\"侧柜\"}")).hasMessageContaining("适用词表");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> parse.apply("{\"C\":[\"无扶手\",\"固定扶手\"]}"))
            .hasMessageContaining("不能同时选择");
    }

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
    private void stubIdentityResolutionHit(String code, RspuMaster existing) {
        SupplierIdentityResolutionService.ResolvedIdentity identity =
            new SupplierIdentityResolutionService.ResolvedIdentity(existing.getRspuId(),
                SupplierIdentityResolutionService.ResolutionSource.LEGACY_EXTERNAL_CODE, null);
        lenient().when(supplierIdentityResolutionService.resolveBatch(any(), any(), anyCollection()))
            .thenReturn(Map.of(code, identity));
        lenient().when(rspuMapper.selectBatchIds(anyCollection())).thenReturn(List.of(existing));
        lenient().when(supplierIdentityResolutionService.resolve(any(), any(), eq(code)))
            .thenReturn(java.util.Optional.of(identity));
        lenient().when(rspuMapper.selectById(existing.getRspuId())).thenReturn(existing);
    }

    /**
     * 阶段 3.2 测试辅助：confirm 已异步化（confirmAndImport 只做校验/抢占/建任务/投递，
     * 立即返回受理状态，不触发行循环），本方法串联 confirmAndImport（受理）→ executeImport
     * （异步执行本体，含任务 input_data 序列化/还原链路），返回导入结果，保持既有用例断言语义不变。
     */
    private ExcelAiImportResult confirmAndImport(ExcelAiMappingRequest request) {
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
    private void confirmFixturePriceRoles(ExcelAiMappingRequest request) {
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

    @Test
    void previewMapping_shouldCallAiAndSaveBatch() throws IOException {
        byte[] excelBytes = createMinimalExcelBytes();
        java.util.List<java.util.Map<Integer, String>> rawRows = readExcelRaw(excelBytes);
        org.junit.jupiter.api.Assertions.assertEquals(2, rawRows.size(), "测试 Excel 应包含表头和 1 行数据");

        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");
        // 品类值「FS」本身就是字典码：本地解析命中，不再触发第二次 AI 品类归一调用
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            batch.setBatchId("BATCH-TEST");
            return 1;
        });

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");

            ExcelAiMappingResponse response = excelAiImportService.previewMapping(file);

            assertNotNull(response);
            assertEquals("BATCH-TEST", response.getBatchId());
            assertEquals("categoryCode", response.getSuggestedMapping().get("品类"));
            assertEquals("productName", response.getSuggestedMapping().get("名称"));
            assertEquals(1, response.getPreviewRows().size());
        }

        verify(visionService, times(1)).chatText(anyString(), anyString());
        verify(batchMapper, times(1)).insert(any(ExcelImportBatch.class));
        // P1-7：previewMapping 不再持有方法级事务，批次写入使用编程式事务
        verify(transactionManager, times(1)).getTransaction(any());
        verify(transactionManager, times(1)).commit(any());
    }

    @Test
    void previewMapping_templateHit_shouldSkipAiAndUseTemplateMapping() throws IOException {
        // V26 标准模板直导：表头指纹命中已保存模板 → 不调 AI，映射/响应标记来自模板
        byte[] excelBytes = createMinimalExcelBytes();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        com.rsdp.entity.ExcelImportMappingTemplate template = new com.rsdp.entity.ExcelImportMappingTemplate();
        template.setTemplateId("TPL-1");
        template.setTemplateName("标准报价模板");
        template.setColumnMapping("{\"品类\":\"categoryCode\",\"名称\":\"productName\"}");
        when(mappingTemplateMapper.selectOne(any())).thenReturn(template);
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/BATCH-TEST.xlsx");
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            batch.setBatchId("BATCH-TEST");
            return 1;
        });

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");

            ExcelAiMappingResponse response = excelAiImportService.previewMapping(file);

            assertEquals(Boolean.TRUE, response.getTemplateHit());
            assertEquals("标准报价模板", response.getTemplateName());
            assertEquals("categoryCode", response.getSuggestedMapping().get("品类"));
            assertEquals("productName", response.getSuggestedMapping().get("名称"));
        }

        // 命中模板：AI 识别一次都不调用
        verify(visionService, never()).chatText(anyString(), anyString());
        // 批次仍正常落库（携带表头指纹供确认时保存模板用）
        ArgumentCaptor<ExcelImportBatch> batchCaptor = ArgumentCaptor.forClass(ExcelImportBatch.class);
        verify(batchMapper).insert(batchCaptor.capture());
        assertNotNull(batchCaptor.getValue().getHeaderSignature(), "批次应记录表头指纹");
    }

    @Test
    void confirmAndImport_saveAsTemplate_shouldUpsertMappingTemplate() {
        // V26：确认导入勾选「保存为模板」→ 按批次表头指纹新增映射模板（映射 + 价格列角色）
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        batch.setPreviewRows("[]");
        batch.setPriceColumns("[]");
        batch.setHeaderSignature("sig-1");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));
        request.setSaveAsTemplate(true);
        request.setTemplateName("标准报价模板");

        excelAiImportService.confirmAndImport(request);

        ArgumentCaptor<com.rsdp.entity.ExcelImportMappingTemplate> captor =
            ArgumentCaptor.forClass(com.rsdp.entity.ExcelImportMappingTemplate.class);
        verify(mappingTemplateMapper).insert(captor.capture());
        assertEquals("标准报价模板", captor.getValue().getTemplateName());
        assertEquals("sig-1", captor.getValue().getHeaderSignature());
        assertTrue(captor.getValue().getColumnMapping().contains("productName"));
        // 导入受理流程不受影响
        verify(asyncTaskProcessor).processExcelImport(anyString(), eq("BATCH-X"));
    }

    @Test
    void confirmAndImport_saveAsTemplateWithoutName_shouldReject() {
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        batch.setPreviewRows("[]");
        batch.setPriceColumns("[]");
        batch.setHeaderSignature("sig-1");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));
        request.setSaveAsTemplate(true);

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("模板名称"), "异常信息: " + e.getMessage());
        verify(mappingTemplateMapper, never())
            .insert(any(com.rsdp.entity.ExcelImportMappingTemplate.class));
    }

    @Test
    void previewMapping_shouldNameOriginalFileObjectKeyWithBatchId() throws IOException {
        // A10：新批次原始文件对象键与批次主键一致（excel-imports/{batchId}.xlsx），
        // 不再出现 EXCEL- 对象键 / BATCH- 主键不一致
        byte[] excelBytes = createMinimalExcelBytes();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"品类\":\"categoryCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        ExcelImportBatch savedBatch = new ExcelImportBatch();
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenAnswer(inv -> {
            ExcelImportBatch batch = inv.getArgument(0);
            savedBatch.setBatchId(batch.getBatchId());
            savedBatch.setStoragePath(batch.getStoragePath());
            return 1;
        });

        try (var ignored = mockStatic(SecurityOperatorContext.class)) {
            when(SecurityOperatorContext.currentUserId()).thenReturn("user-1");
            excelAiImportService.previewMapping(file);
        }

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(storageService).store(any(), keyCaptor.capture(), anyLong(), anyString());
        String objectKey = keyCaptor.getValue();
        assertTrue(savedBatch.getBatchId().startsWith("BATCH-"), "批次主键应为 BATCH- 前缀: " + savedBatch.getBatchId());
        assertEquals("excel-imports/" + savedBatch.getBatchId() + ".xlsx", objectKey,
            "原始文件对象键应以批次主键命名");
        assertEquals(objectKey, savedBatch.getStoragePath(), "storage_path 应记录实际对象键");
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

    /**
     * 单行（品类/名称/场景）导入的预览准备：跑通 previewMapping 存批次，返回可直接
     * confirmAndImport 的请求。dict 与 insert 桩由各用例自行覆盖。
     */
    private ExcelAiMappingRequest prepareSingleRowImportViaPreview() throws IOException {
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

    @Test
    void previewMapping_shouldHandleEmptyHeaderCell() throws IOException {
        byte[] excelBytes = createExcelWithEmptyHeader();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            assertEquals("BATCH-TEST", response.getBatchId());
            assertEquals(1, response.getPreviewRows().size());
            assertTrue(response.getPreviewRows().get(0).containsKey("名称"));
        }

        verify(batchMapper, times(1)).insert(any(ExcelImportBatch.class));
    }

    @Test
    void previewMapping_shouldRecognizeMultiPriceColumns() throws IOException {
        byte[] excelBytes = createExcelWithMultiPriceColumns();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"产品尺寸\":\"dimensions\",\"材质说明\":\"materialTags\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            assertEquals(2, response.getPriceColumns().size());
            assertEquals("A级布", response.getPriceColumns().get(0).getMaterialName());
            assertEquals("AA级布", response.getPriceColumns().get(1).getMaterialName());
            assertEquals("价格（PRICE）-A级布", response.getPriceColumns().get(0).getHeader());
        }

        verify(batchMapper, times(1)).insert(any(ExcelImportBatch.class));
    }

    @Test
    void confirmAndImport_shouldCreateVariantsAndRskusForPriceColumns() throws IOException {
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

        RspuVariantResponse variantResponseA = new RspuVariantResponse();
        variantResponseA.setVariantId("V-A");
        RspuVariantResponse variantResponseAA = new RspuVariantResponse();
        variantResponseAA.setVariantId("V-AA");
        when(rspuVariantService.createVariant(anyString(), any()))
            .thenReturn(variantResponseA, variantResponseAA);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setDefaultShippingFrom("广东佛山");
        request.setDefaultMoq(10);
        request.setSelectedPriceColumns(preview.getPriceColumns().stream()
            .map(PriceColumnInfo::getHeader).toList());

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(1, result.getTotalRows());
        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());

        verify(rspuVariantService, times(2)).createVariant(anyString(), any());
        verify(rskuService, times(2)).upsertRsku(any());
    }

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
    void previewMapping_shouldFilterImageColumnMapping() throws IOException {
        byte[] excelBytes = createExcelWithImageColumn();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        // AI 误把内嵌图片列映射为主图 URL
        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"产品图样\":\"primaryImageUrl\",\"型号\":\"externalCode\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            assertEquals("externalCode", response.getSuggestedMapping().get("型号"));
            assertEquals("productName", response.getSuggestedMapping().get("名称"));
            assertTrue(!response.getSuggestedMapping().containsKey("产品图样")
                    || response.getSuggestedMapping().get("产品图样") == null,
                "内嵌图片列不应被映射为 URL 字段");
        }
    }

    @Test
    void previewMapping_shouldReturnUnmappedColumns() throws IOException {
        byte[] excelBytes = createExcelWithUnmappedColumns();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        // AI 只映射了型号品名和尺寸，工厂自定义列（面料支数/汇率/柜型）应进入未映射清单
        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"尺寸\":\"dimensions\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            List<String> unmappedHeaders = response.getUnmappedColumns().stream()
                .map(UnmappedColumnInfo::getHeader).toList();
            assertTrue(unmappedHeaders.contains("内部批号"), "未映射列应包含内部批号: " + unmappedHeaders);
            assertTrue(unmappedHeaders.contains("汇率"), "未映射列应包含汇率: " + unmappedHeaders);
            assertTrue(unmappedHeaders.contains("柜型"), "未映射列应包含柜型: " + unmappedHeaders);
            assertTrue(response.getUnmappedColumns().stream()
                    .anyMatch(c -> "内部批号".equals(c.getHeader())
                        && c.getSampleValues().contains("BATCH-2026-001")),
                "未映射列应附带非空样例值");
        }
    }

    @Test
    void previewMapping_shouldReturnEmptyUnmappedColumnsWhenAllMapped() throws IOException {
        byte[] excelBytes = createExcelWithVariantNameColumn();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"规格/模块\":\"variantDisplayName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            assertTrue(response.getUnmappedColumns().isEmpty(), "全部列已映射时不应存在未映射列");
        }
    }

    @Test
    void confirmAndImport_shouldSkipNoteRow() throws IOException {
        byte[] excelBytes = createExcelWithNoteRow();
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithNoteRow()));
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

        assertNotNull(result);
        assertEquals(2, result.getTotalRows(), "原始数据行应包含 1 行数据 + 1 行说明");
        assertEquals(1, result.getSuccessCount(), "说明行应被跳过");
        assertEquals(0, result.getFailedCount());
    }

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

    @Test
    void confirmAndImport_shouldAttachEmbeddedImageByPhysicalRow() throws IOException {
        // 双行表头场景：数据从物理行 2 开始，图片锚在物理行 2。
        // 旧的「rowIndex - 1」换算会查物理行 1（表头行）导致图片丢失；重建物理行号后应精确命中。
        byte[] excelBytes = createExcelWithImageOnDataRow();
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
        // 导入时会读取两次原始文件（提取图片 + 重建行号），每次需返回新流
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithImageOnDataRow()));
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
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(preview.getPriceColumns().stream()
            .map(PriceColumnInfo::getHeader).toList());

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        // 图片应通过物理行号精确关联到数据行：imageCount == 1
        verify(excelImportRowService).markSuccess(any(), any(), any(), any(), eq(1), any(), any());

        // P0-2：tasks 提供 taskId ↔ rspuId 成对关联，不与 rspuIds 平行数组错位
        assertEquals(1, result.getTasks().size());
        assertEquals(result.getRspuIds().get(0), result.getTasks().get(0).getRspuId());
        assertNotNull(result.getTasks().get(0).getTaskId());
        assertEquals(result.getTaskIds().get(0), result.getTasks().get(0).getTaskId());
    }

    @Test
    void confirmAndImport_shouldPreferRowLeadTimeDays() throws IOException {
        // 数据行带「交期」列（值 30天）：RSKU 交期应取行级值，不再调用工厂规则动态计算
        byte[] excelBytes = createExcelWithLeadTimeColumn();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\",\"交期\":\"leadTimeDays\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithLeadTimeColumn()));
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
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setDefaultLeadTimeDays(15);
        request.setSelectedPriceColumns(preview.getPriceColumns().stream()
            .map(PriceColumnInfo::getHeader).toList());

        ExcelAiImportResult result = confirmAndImport(request);

        assertNotNull(result);
        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());

        ArgumentCaptor<com.rsdp.dto.request.RskuCreateRequest> rskuCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RskuCreateRequest.class);
        verify(rskuService, times(2)).upsertRsku(rskuCaptor.capture());
        for (com.rsdp.dto.request.RskuCreateRequest rsku : rskuCaptor.getAllValues()) {
            assertEquals(30, rsku.getLeadTimeDays(), "RSKU 交期应取 Excel 行级值");
        }
        verify(factoryLeadTimeRuleService, never()).calculateLeadTime(anyString(), any(), any(), anyString(), anyInt());
    }

    @Test
    void confirmAndImport_shouldHandleMergedCellsRepeatedHeadersAndNullPrices() throws IOException {
        // 综合真实场景：
        // - 数据行 2 的型号列为空（纵向合并单元格），应继承上一行型号
        // - 中间混有重复双行表头，应跳过不建产品
        // - 数据行 2 的 AA级布价格为空（key 存在 value 为 null），不应 NPE
        byte[] excelBytes = createExcelWithMergedCellsAndRepeatedHeader();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode\",\"规格/模块\":\"variantDisplayName\",\"交期\":\"leadTimeDays\",\"价格-A级布\":\"__PRICE__:A级布\",\"价格-AA级布\":\"__PRICE__:AA级布\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithMergedCellsAndRepeatedHeader()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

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

        // 3 个数据行全部成功（含 null 价格行），2 行重复表头被跳过
        assertEquals(3, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        assertEquals(0, result.getFailedCount());
        verify(excelImportRowService, times(2)).markSkipped(any(), anyString());

        // 产品归组：行 2 型号继承行 1（合并单元格填充），同型号归入同一 RSPU，
        // 只新建 2 个产品（MJ-S96、MJ-S97），模块行不再成为独立产品。
        // §9 Phase 4：external_code 默认不再新写（断言 null），产品编码改经
        // supplier_product_ref 身份写入断言（见下方 resolveOrCreate 捕获）
        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper, times(2)).insert(rspuCaptor.capture());
        assertNull(rspuCaptor.getAllValues().get(0).getExternalCode());
        assertNull(rspuCaptor.getAllValues().get(1).getExternalCode());
        // 两个产品编码分别建立 Supplier Ref（模块行与首行同码复用，不重复建）
        ArgumentCaptor<SupplierProductRefService.ResolveCommand> refCaptor =
            ArgumentCaptor.forClass(SupplierProductRefService.ResolveCommand.class);
        verify(supplierProductRefService, times(3)).resolveOrCreate(refCaptor.capture());
        assertEquals(List.of("MJ-S96", "MJ-S96", "MJ-S97"),
            refCaptor.getAllValues().stream()
                .map(SupplierProductRefService.ResolveCommand::getSourceProductCode).toList());
        assertEquals("F001", refCaptor.getValue().getFactoryCode());
        assertEquals("excel-ai-import", refCaptor.getValue().getSourceSystem());
        assertEquals(preview.getBatchId(), refCaptor.getValue().getImportBatchId());

        // 变体按「行 × 价格列」去重创建：行1（A级布/AA级布 2 个）+ 行3（2 个）= 4 个；
        // 行2 与行1 同属 MJ-S96 且 A级布属性组合相同，复用行1 已建变体（与真实库中
        // selectList 查回前序行已提交变体的语义一致，缓存替代了逐次 re-select）
        verify(rspuVariantService, times(4)).createVariant(anyString(), any());

        // RSKU：行1（2 个价格）+ 行2（1 个价格，AA级布为空跳过）+ 行3（2 个价格）= 5 个
        verify(rskuService, times(5)).upsertRsku(any());
    }

    @Test
    void confirmAndImport_shouldShareGroupPrimaryImageAndFilterNonImageColumns() throws IOException {
        // 图片语义：同产品模块行共享组主图，模块行的图降级为详情图；
        // 非图片列的内嵌图（logo/二维码）不识别为产品图
        byte[] excelBytes = createExcelWithModuleImagesAndLogo();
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithModuleImagesAndLogo()));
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
            rspu.setRspuId("RSPU-GROUP");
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

        assertEquals(2, result.getSuccessCount(), "导入失败明细: " + result.getFailures());

        // 归组：两个模块行只创建一个 RSPU
        verify(rspuMapper, times(1)).insert(any(RspuMaster.class));

        // 图片：共 2 张入库（PNG1 主图 + PNG2 详情图），col5 的 logo 被过滤
        // （图片登记为批量插入 insertBatch，逐行各一批）
        ArgumentCaptor<List<com.rsdp.entity.ImageAssets>> imageCaptor = ArgumentCaptor.forClass(List.class);
        verify(imageAssetsMapper, times(2)).insertBatch(imageCaptor.capture());
        var savedImages = imageCaptor.getAllValues().stream().flatMap(List::stream).toList();
        assertTrue(savedImages.get(0).getPrimary(), "行 1 图片应成为组主图");
        assertEquals("white_bg", savedImages.get(0).getImageType());
        assertEquals(Boolean.FALSE, savedImages.get(1).getPrimary(), "行 2 模块图应降级为详情图，不覆盖组主图");
        assertEquals("detail", savedImages.get(1).getImageType());
        assertEquals(savedImages.get(0).getRspuId(), savedImages.get(1).getRspuId(), "模块图应挂在同一 RSPU 下");
        assertNull(savedImages.get(0).getVariantId(), "产品图样列的图归属 RSPU 产品级");
        assertNull(savedImages.get(1).getVariantId(), "产品图样列的图归属 RSPU 产品级");

        // 组内 AI 识别任务只建一次（基于组主图）
        verify(asyncTaskMapper, times(1)).insert(argThat((AsyncTask t) -> "product_entry".equals(t.getTaskType())));
    }

    @Test
    void confirmAndImport_shouldNotPromoteModuleExampleImageToPrimary() throws IOException {
        // 表格有图片列，但产品行的图只锚在「规格/模块」列（模块样式示例图）：
        // 示例图只能作为详情图，不得升为主图，也不应触发 AI 识别任务
        byte[] excelBytes = createExcelWithModuleOnlyImage();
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithModuleOnlyImage()));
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

        // 示例图入库但必须是详情图，不能升为主图（图片登记为批量插入 insertBatch）
        ArgumentCaptor<List<com.rsdp.entity.ImageAssets>> imageCaptor = ArgumentCaptor.forClass(List.class);
        verify(imageAssetsMapper, times(1)).insertBatch(imageCaptor.capture());
        com.rsdp.entity.ImageAssets savedImage = imageCaptor.getValue().get(0);
        assertEquals(Boolean.FALSE, savedImage.getPrimary(), "模块示例图不得升为主图");
        assertEquals("detail", savedImage.getImageType());
        assertEquals("V-A", savedImage.getVariantId(), "模块示例图应挂到本行变体");

        // 无主图 → 不建 AI 识别任务
        verify(asyncTaskMapper, never()).insert(argThat((AsyncTask t) -> "product_entry".equals(t.getTaskType())));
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

    /**
     * 执行 previewMapping 并返回持久化的批次（品类测试公共前置）。
     */
    private ExcelImportBatch prepareCategoryBatch(byte[] excelBytes, String aiMappingJson) throws IOException {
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

    @Test
    void getStatus_shouldReturnBatchStatus() {
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-TEST");
        batch.setFileName("test.xlsx");
        batch.setStatus("done");
        batch.setTotalRows(10);
        batch.setSuccessCount(9);
        batch.setFailedCount(1);
        batch.setFailures("[]");

        when(batchMapper.selectById("BATCH-TEST")).thenReturn(batch);

        ExcelAiImportStatusResponse response = excelAiImportService.getStatus("BATCH-TEST");

        assertEquals("BATCH-TEST", response.getBatchId());
        assertEquals(10, response.getTotalRows());
        assertEquals(9, response.getSuccessCount());
        assertEquals(1, response.getFailedCount());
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
        verify(rspuMapper, times(1)).updateById(any(RspuMaster.class));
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
    void confirmAndImport_factoryIdentityShouldUseEntryBypassForNewRspu() throws IOException {
        // 阶段 1.3-B：工厂身份（FACTORY_LIST）新建 RSPU 行——变体走 createVariantForEntry、
        // 工厂映射走 saveMappingForEntry（跳过对"刚创建尚无本厂 RSKU"必然误伤的 assertCanAccessRspu），
        // RSKU 正常 upsert
        byte[] excelBytes = createExcelWithSinglePriceColumnAndMaterial();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"材质说明\":\"materialTags\",\"出厂价\":\"__PRICE__:出厂价\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithSinglePriceColumnAndMaterial()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "座椅")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of(createDict("material", "WO", "实木")));
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        // 新建 RSPU 行不经过 currentDataScope 归属分流，无需覆盖默认 ALL 桩

        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        // createVariantForEntry 经 setUp 委托到 createVariant 桩返回变体
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-NEW");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-1");

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(List.of("出厂价"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        // rspuId 由 IdGenerator 在 insert 前生成，捕获实际值用于交叉断言
        ArgumentCaptor<String> rspuIdCaptor = ArgumentCaptor.forClass(String.class);
        verify(rspuVariantService, times(1)).createVariantForEntry(rspuIdCaptor.capture(), any());
        String generatedRspuId = rspuIdCaptor.getValue();
        assertTrue(generatedRspuId.startsWith("RSPU-"), "应为生成的 RSPU ID: " + generatedRspuId);
        ArgumentCaptor<com.rsdp.dto.request.RspuFactoryMappingRequest> mappingCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RspuFactoryMappingRequest.class);
        verify(rspuFactoryMappingService, times(1)).saveMappingForEntry(mappingCaptor.capture());
        assertEquals(generatedRspuId, mappingCaptor.getValue().getRspuId());
        assertEquals("F001", mappingCaptor.getValue().getFactoryCode());
        verify(rspuFactoryMappingService, never()).saveMapping(any());
        verify(rskuService, times(1)).upsertRsku(any());
    }

    @Test
    void confirmAndImport_factoryIdentityShouldSkipSharedUpdateForOtherFactoryRspu() throws IOException {
        // 阶段 1.3-C：工厂身份 updateIfExists 命中他厂 RSPU——共享字段不更新、记 rowIssue，
        // 但本厂 RSKU 仍正常 upsert（复用已有变体）
        byte[] excelBytes = createExcelWithSinglePriceColumnAndMaterial();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号品名\":\"externalCode,productName\",\"材质说明\":\"materialTags\",\"出厂价\":\"__PRICE__:出厂价\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithSinglePriceColumnAndMaterial()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "座椅")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of(createDict("material", "WO", "实木")));
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        when(dataScopeHelper.currentDataScope()).thenReturn(DataScope.FACTORY_LIST);
        // 他厂产品：本厂无 RSKU 报价记录，不可维护共享信息
        when(dataScopeHelper.canAccessRspu("RSPU-OTHER")).thenReturn(false);

        RspuMaster existing = new RspuMaster();
        existing.setRspuId("RSPU-OTHER");
        existing.setExternalCode("ABC-001");
        existing.setProductName("平台维护名称");
        existing.setCategoryCode("SF");
        stubIdentityResolutionHit(existing.getExternalCode(), existing);

        // 已有变体（材质 WO、无尺寸/颜色），本行价格列回退行级材质 WO 后命中复用
        RspuVariant existingVariant = new RspuVariant();
        existingVariant.setVariantId("V-OTHER");
        existingVariant.setRspuId("RSPU-OTHER");
        existingVariant.setMaterialCode("WO");
        when(rspuVariantMapper.selectList(any())).thenReturn(List.of(existingVariant));
        when(rskuService.upsertRsku(any())).thenReturn("RSKU-OWN");

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setUpdateIfExists(true);
        request.setDefaultFactoryCode("F001");
        request.setSelectedPriceColumns(List.of("出厂价"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        assertEquals(List.of("RSPU-OTHER"), result.getRspuIds(), "应复用已有 RSPU");
        // 共享字段不更新：rspu_master 不写、风格/场景关联不动
        verify(rspuMapper, never()).updateById(any(RspuMaster.class));
        verify(rspuMapper, never()).insert(any(RspuMaster.class));
        verify(rspuStyleMapper, never()).insert(any(RspuStyle.class));
        // 行内记 issue，用户可见
        assertTrue(result.getFailures().stream()
                        .anyMatch(f -> f.getReason() != null && f.getReason().contains("非本厂已报价产品")),
            "应记录非本厂已报价产品的行内提示，实际: " + result.getFailures());
        // 本厂 RSKU 仍 upsert（复用已有变体，不新建变体）
        verify(rspuVariantService, never()).createVariant(anyString(), any());
        verify(rspuVariantService, never()).createVariantForEntry(anyString(), any());
        ArgumentCaptor<com.rsdp.dto.request.RskuCreateRequest> rskuCaptor =
            ArgumentCaptor.forClass(com.rsdp.dto.request.RskuCreateRequest.class);
        verify(rskuService, times(1)).upsertRsku(rskuCaptor.capture());
        assertEquals("RSPU-OTHER", rskuCaptor.getValue().getRspuId());
        assertEquals("F001", rskuCaptor.getValue().getFactoryCode());
    }

    @Test
    void confirmAndImport_factoryIdentityShouldFillOnlyGapsForOwnCoManagedRspu() throws IOException {
        // 阶段 1.3-C：工厂身份命中本厂已报价的共管 RSPU——仅补空缺：已有品名/分类不覆盖，
        // 为空的风格字段补齐；风格/场景关联表（先删后插的覆盖语义）不动
        byte[] excelBytes = createExcelWithCodeNameAndStyle();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\",\"风格\":\"positioningLabel\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCodeNameAndStyle()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "座椅")));
        when(dictService.listByType("style")).thenReturn(List.of(createDict("style", "MC", "中古风")));
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
        when(dataScopeHelper.currentDataScope()).thenReturn(DataScope.FACTORY_LIST);
        // 本厂已报价的共管产品
        when(dataScopeHelper.canAccessRspu("RSPU-CO")).thenReturn(true);

        RspuMaster existing = new RspuMaster();
        existing.setRspuId("RSPU-CO");
        existing.setExternalCode("ABC-001");
        existing.setProductName("原有名称");
        existing.setCategoryCode("SF");
        stubIdentityResolutionHit(existing.getExternalCode(), existing);

        RspuVariant existingVariant = new RspuVariant();
        existingVariant.setVariantId("V-1");
        existingVariant.setRspuId("RSPU-CO");
        when(rspuVariantMapper.selectList(any())).thenReturn(List.of(existingVariant));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setUpdateIfExists(true);

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> captor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper, times(1)).updateById(captor.capture());
        RspuMaster updated = captor.getValue();
        assertEquals("原有名称", updated.getProductName(), "已有品名不应被覆盖");
        assertEquals("SF", updated.getCategoryCode(), "categoryCode 不允许非平台身份修改");
        assertEquals("MC", updated.getPositioningLabel(), "空缺的风格字段应补齐");
        // 风格/场景关联表不动（覆盖语义会清空平台/他厂维护的共享标签）
        verify(rspuStyleMapper, never()).insert(any(RspuStyle.class));
        verify(rspuSceneMapper, never()).insert(any(RspuScene.class));
    }

    @Test
    void confirmAndImport_platformIdentityShouldOverwriteSharedFieldsAsBefore() throws IOException {
        // 阶段 1.3-C：平台员工（ALL）行为不变——命中已有 RSPU 全量覆盖共享字段，
        // 不经过 canAccessRspu 归属校验；唯一例外是品类字段：§21.1 跨品类保护后不更新
        byte[] excelBytes = createExcelWithCodeNameAndStyle();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"型号\":\"externalCode\",\"名称\":\"productName\",\"风格\":\"positioningLabel\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCodeNameAndStyle()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "座椅")));
        when(dictService.listByType("style")).thenReturn(List.of(createDict("style", "MC", "中古风")));
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());

        RspuMaster existing = new RspuMaster();
        existing.setRspuId("RSPU-EXIST");
        existing.setExternalCode("ABC-001");
        existing.setProductName("原有名称");
        existing.setCategoryCode("SF");
        stubIdentityResolutionHit(existing.getExternalCode(), existing);

        RspuVariant existingVariant = new RspuVariant();
        existingVariant.setVariantId("V-1");
        existingVariant.setRspuId("RSPU-EXIST");
        when(rspuVariantMapper.selectList(any())).thenReturn(List.of(existingVariant));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId(preview.getBatchId());
        request.setMapping(preview.getSuggestedMapping());
        request.setCategoryHint("FS");
        request.setUpdateIfExists(true);

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        ArgumentCaptor<RspuMaster> captor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper, times(1)).updateById(captor.capture());
        RspuMaster updated = captor.getValue();
        assertEquals("休闲椅 A", updated.getProductName(), "平台身份应全量覆盖品名");
        // §21.1 跨品类保护：更新模式命中已有 RSPU 时品类不再被导入覆盖，保留原品类并记行级提示
        assertEquals("SF", updated.getCategoryCode(), "跨品类保护：已有品类应保留原值（§21.1）");
        assertTrue(result.getFailures().stream().anyMatch(f -> f.getReason() != null
                && f.getReason().contains("已保留原品类")),
            "品类不一致应记录行级提示: " + result.getFailures());
        assertEquals("MC", updated.getPositioningLabel());
        // 平台身份不经归属校验，且风格关联表照常重建（4.3 批②：经 helper 落库）
        verify(dataScopeHelper, never()).canAccessRspu(anyString());
        verify(associationHelper, times(1)).replaceStyles(anyString(), anyList(), any(), anyBoolean());
    }

    @Test
    void confirmAndImport_shouldRejectWhenBatchClaimFails() {
        // P1-6：原子抢占失败（并发导入或已完成）→ 业务异常，不进入行处理
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("importing");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);
        when(batchMapper.claimForImport("BATCH-X")).thenReturn(0);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("正在导入中"), "异常信息: " + e.getMessage());
        verify(excelImportRowService, never()).initRow(anyString(), anyInt(), anyString(), anyMap(), any());
    }

    @Test
    void previewMappingUsesModelNameAndGradeFromSourceColumns() throws IOException {
        byte[] bytes;
        try (var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             var out = new java.io.ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("皮椅");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("系列名");
            header.createCell(1).setCellValue("产品型号");
            header.createCell(2).setCellValue("产品定位");
            var first = sheet.createRow(1);
            first.createCell(0).setCellValue("雅序");
            first.createCell(1).setCellValue("YH-1");
            first.createCell(2).setCellValue("C");
            var second = sheet.createRow(2);
            second.createCell(0).setCellValue("雅哲");
            second.createCell(1).setCellValue("YH-2");
            second.createCell(2).setCellValue("B");
            workbook.write(out);
            bytes = out.toByteArray();
        }
        var file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);
        when(visionService.chatText(anyString(), anyString())).thenReturn("""
            {"mapping":{"系列名":"categoryCode","产品型号":"externalCode","产品定位":"positioningLabel"},"categoryGuess":"FS"}
            """);
        when(storageService.store(any(), anyString(), anyLong(), anyString())).thenReturn("excel-imports/test.xlsx");
        when(batchMapper.insert(any(ExcelImportBatch.class))).thenReturn(1);

        ExcelAiMappingResponse result = excelAiImportService.previewMapping(file);

        assertEquals("externalCode,productName", result.getSuggestedMapping().get("产品型号"));
        assertNull(result.getSuggestedMapping().get("系列名"));
        assertEquals("productLevel", result.getSuggestedMapping().get("产品定位"));
    }

    @Test
    void previewMapping_shouldFilterImageUrlMappingForImageKeywordHeaders() throws IOException {
        // P1-8：「产品图片」这类图片关键字表头同样识别为内嵌图片列，过滤掉 AI 误映射的 URL 字段
        byte[] excelBytes = createExcelWithImageKeywordHeader();
        MockMultipartFile file = new MockMultipartFile("test.xlsx", "test.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(visionService.chatText(anyString(), anyString()))
            .thenReturn("{\"mapping\":{\"产品图片\":\"primaryImageUrl\",\"名称\":\"productName\"},\"categoryGuess\":\"FS\",\"notes\":\"ok\"}");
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
            assertEquals("productName", response.getSuggestedMapping().get("名称"));
            assertTrue(!response.getSuggestedMapping().containsKey("产品图片")
                    || response.getSuggestedMapping().get("产品图片") == null,
                "「产品图片」列不应被映射为 URL 字段");
        }
    }

    @Test
    void confirmAndImport_shouldSkipNonWebImageFormat() throws IOException {
        // P1-9 + P2-12c：EMF/WMF/TIFF 等非 web 图片格式在提取阶段即被跳过（不耗配额、不入库），
        // 服务层跳过逻辑作为双保险保留但正常路径不再触发
        byte[] excelBytes = createExcelWithEmfImage();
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
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithEmfImage()));
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());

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
        // 提取器已提前跳过 EMF：行内不再出现「不支持的图片格式」，批次级也无图片提取失败
        assertTrue(result.getFailures().stream()
                .noneMatch(f -> f.getReason() != null && f.getReason().contains("不支持的图片格式")),
            "EMF 应在提取阶段被过滤: " + result.getFailures());
        assertTrue(result.getFailures().stream()
                .noneMatch(f -> f.getReason() != null && f.getReason().contains("图片提取失败")),
            "不应出现批次级图片提取失败: " + result.getFailures());
        verify(imageAssetsMapper, never()).insert(any(com.rsdp.entity.ImageAssets.class));
    }

    @Test
    void getAccessibleBatch_shouldEnforceOwnership() {
        // P1-12：批次归属校验——本人或平台 ADMIN 放行，其他用户 ForbiddenException
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("B1");
        batch.setCreatedBy("user-1");
        when(batchMapper.selectById("B1")).thenReturn(batch);

        try (var mocked = mockStatic(SecurityOperatorContext.class)) {
            mocked.when(SecurityOperatorContext::isCurrentUserAdmin).thenReturn(false);
            mocked.when(SecurityOperatorContext::currentUserId).thenReturn("user-2");
            assertThrows(ForbiddenException.class, () -> excelAiImportService.getAccessibleBatch("B1"));

            mocked.when(SecurityOperatorContext::currentUserId).thenReturn("user-1");
            assertSame(batch, excelAiImportService.getAccessibleBatch("B1"));

            mocked.when(SecurityOperatorContext::isCurrentUserAdmin).thenReturn(true);
            mocked.when(SecurityOperatorContext::currentUserId).thenReturn("user-2");
            assertSame(batch, excelAiImportService.getAccessibleBatch("B1"));
        }

        assertThrows(BusinessException.class, () -> excelAiImportService.getAccessibleBatch("B-MISSING"));
    }

    private byte[] createMinimalExcelBytes() {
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

    private byte[] createExcelWithSceneBytes() {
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

    private byte[] createExcelWithCategoryAndNameOnly() {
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

    private byte[] createExcelWithEmptyHeader() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setBlank();
            header.createCell(1).setCellValue("名称");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("FS");
            data.createCell(1).setCellValue("休闲椅 A");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithImageColumn() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("产品图样\nPICTURE");
            header.createCell(1).setCellValue("型号");
            header.createCell(2).setCellValue("名称");
            var data = sheet.createRow(1);
            data.createCell(1).setCellValue("ABC-001");
            data.createCell(2).setCellValue("休闲椅 A");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithNoteRow() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("名称");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("ABC-001");
            data.createCell(1).setCellValue("休闲椅 A");
            var note = sheet.createRow(2);
            note.createCell(0).setCellValue("产品下单说明：\n1.非标油漆颜色+改订费用百分之10");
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

    private byte[] createExcelWithPriceParentSpan() {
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

    private byte[] createExcelWithLeadTimeColumn() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header1 = sheet.createRow(0);
            header1.createCell(0).setCellValue("型号");
            header1.createCell(1).setCellValue("名称");
            header1.createCell(2).setCellValue("价格（PRICE）");
            header1.createCell(4).setCellValue("交期");
            var header2 = sheet.createRow(1);
            header2.createCell(2).setCellValue("A级布");
            header2.createCell(3).setCellValue("AA级布");
            var data = sheet.createRow(2);
            data.createCell(0).setCellValue("ABC-001");
            data.createCell(1).setCellValue("休闲椅 A");
            data.createCell(2).setCellValue("1999");
            data.createCell(3).setCellValue("2399");
            data.createCell(4).setCellValue("30天");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithMergedCellsAndRepeatedHeader() {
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

    private byte[] createExcelWithImageOnDataRow() {
        // 1x1 透明 PNG
        byte[] pngBytes = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");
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
            var data = sheet.createRow(2);
            data.createCell(0).setCellValue("ABC-001");
            data.createCell(1).setCellValue("休闲椅 A");
            data.createCell(2).setCellValue("1999");
            data.createCell(3).setCellValue("2399");
            // 浮动图片锚定在数据行（物理行 2）
            int picIdx = workbook.addPicture(pngBytes, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG);
            var helper = workbook.getCreationHelper();
            var drawing = sheet.createDrawingPatriarch();
            var anchor = helper.createClientAnchor();
            anchor.setRow1(2);
            anchor.setCol1(0);
            anchor.setRow2(3);
            anchor.setCol2(1);
            drawing.createPicture(anchor, picIdx);
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createPng(int rgb) {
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

    private byte[] createExcelWithModuleImagesAndLogo() {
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

    private byte[] createExcelWithModuleOnlyImage() {
        // 有图片列表头（col1），但唯一一张图锚在「规格/模块」列（col3）——模块样式示例图
        byte[] pngBytes = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");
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

            var helper = workbook.getCreationHelper();
            var drawing = sheet.createDrawingPatriarch();
            // 图锚定：行 1 规格/模块列（col3），图片列（col1）无图
            var anchor = helper.createClientAnchor();
            anchor.setRow1(1); anchor.setCol1(3); anchor.setRow2(2); anchor.setCol2(4);
            drawing.createPicture(anchor, workbook.addPicture(pngBytes, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_PNG));
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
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

    private byte[] createExcelWithMultiPriceColumns() {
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

    private byte[] createExcelWithSinglePriceColumnAndMaterial() {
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

    private byte[] createExcelWithVariantNameColumn() {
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

    private byte[] createExcelWithUnmappedColumns() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号品名");
            header.createCell(1).setCellValue("尺寸");
            header.createCell(2).setCellValue("内部批号");
            header.createCell(3).setCellValue("汇率");
            header.createCell(4).setCellValue("柜型");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("ABC-001 休闲椅A");
            data.createCell(1).setCellValue("800*900*1000mm");
            data.createCell(2).setCellValue("BATCH-2026-001");
            data.createCell(3).setCellValue("7.2");
            data.createCell(4).setCellValue("20GP");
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

    private byte[] createExcelWithCodeAndName() {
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

    private byte[] createExcelWithCodeNameAndStyle() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("名称");
            header.createCell(2).setCellValue("风格");
            var data = sheet.createRow(1);
            data.createCell(0).setCellValue("ABC-001");
            data.createCell(1).setCellValue("休闲椅 A");
            data.createCell(2).setCellValue("中古风");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithImageKeywordHeader() {
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("产品图片");
            header.createCell(1).setCellValue("名称");
            var data = sheet.createRow(1);
            data.createCell(1).setCellValue("休闲椅 A");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private byte[] createExcelWithEmfImage() {
        // 伪造 EMF 内容（POI 不校验图片字节内容），锚定在图片列数据行
        byte[] emfBytes = new byte[]{0x01, 0x00, 0x00, 0x00, 0x58, 0x02, 0x00, 0x00, 0x01, 0x02, 0x03, 0x04};
        try (var out = new java.io.ByteArrayOutputStream();
             org.apache.poi.xssf.usermodel.XSSFWorkbook workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("产品图样 PICTURE");
            header.createCell(1).setCellValue("型号品名");
            header.createCell(2).setCellValue("规格/模块");
            header.createCell(3).setCellValue("价格（PRICE）");
            var data = sheet.createRow(1);
            data.createCell(1).setCellValue("MJ-S96");
            data.createCell(2).setCellValue("模块A");
            data.createCell(3).setCellValue("8720");

            var helper = workbook.getCreationHelper();
            var drawing = sheet.createDrawingPatriarch();
            var anchor = helper.createClientAnchor();
            anchor.setRow1(1);
            anchor.setCol1(0);
            anchor.setRow2(2);
            anchor.setCol2(1);
            drawing.createPicture(anchor,
                workbook.addPicture(emfBytes, org.apache.poi.ss.usermodel.Workbook.PICTURE_TYPE_EMF));
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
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

    private java.util.List<java.util.Map<Integer, String>> readExcelRaw(byte[] bytes) {
        java.util.List<java.util.Map<Integer, String>> rows = new java.util.ArrayList<>();
        try (java.io.InputStream stream = new java.io.ByteArrayInputStream(bytes)) {
            com.alibaba.excel.EasyExcel.read(stream, new com.alibaba.excel.read.listener.ReadListener<java.util.Map<Integer, String>>() {
                @Override
                public void invoke(java.util.Map<Integer, String> row, com.alibaba.excel.context.AnalysisContext context) {
                    rows.add(row);
                }

                @Override
                public void doAfterAllAnalysed(com.alibaba.excel.context.AnalysisContext context) {
                }
            }).sheet().headRowNumber(0).doRead();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return rows;
    }

    private CategoryDict createDict(String dictType, String dictCode, String dictName) {
        CategoryDict dict = new CategoryDict();
        dict.setDictType(dictType);
        dict.setDictCode(dictCode);
        dict.setDictName(dictName);
        return dict;
    }

    @org.junit.jupiter.api.Test
    void parsePrice_shouldHandleMultiLineCells() throws Exception {
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod("parsePrice", String.class);
        m.setAccessible(true);

        // 多行单元格「价格\n备注」取首行数字
        assertEquals(new java.math.BigDecimal("4700"), m.invoke(excelAiImportService, "4700\n特惠价"));
        assertEquals(new java.math.BigDecimal("3000"), m.invoke(excelAiImportService, "3000\n元/平方"));
        assertEquals(new java.math.BigDecimal("8000"), m.invoke(excelAiImportService, "8000\n左+右"));
        // 常规格式兼容
        assertEquals(new java.math.BigDecimal("3000"), m.invoke(excelAiImportService, "¥3,000"));
        assertEquals(new java.math.BigDecimal("2450.5"), m.invoke(excelAiImportService, "2450.5"));
        // 首行无数字（纯备注）返回 null
        assertNull(m.invoke(excelAiImportService, "元/平方"));
        assertNull(m.invoke(excelAiImportService, "特惠价"));
    }

    @org.junit.jupiter.api.Test
    void fuzzyMatchStandardField_shouldMapPriceHeadersToPriceColumnNotReferencePriceBand() throws Exception {
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod("fuzzyMatchStandardField", String.class);
        m.setAccessible(true);

        // 价格类表头走价格列通道，不再误映射为参考价格带
        assertEquals("__PRICE__:出厂价", m.invoke(excelAiImportService, "出厂价"));
        assertEquals("__PRICE__:销售价", m.invoke(excelAiImportService, "销售价"));
        assertEquals("__PRICE__:价格", m.invoke(excelAiImportService, "价格"));
        // 价格带类表头仍映射参考价格带
        assertEquals("referencePriceBand", m.invoke(excelAiImportService, "价格带"));
    }

    @org.junit.jupiter.api.Test
    void isEmbeddedImageHeader_shouldCoverStandardTemplateImageColumns() throws Exception {
        // 标准模板图片列「主图URL/详情图URLs」必须被识别为图片列（图片列主图候选判定、
        // 清洗页商品卡片取图都依赖它；此前缺失导致锚定图片全部非候选、预览全量"无图"）
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod("isEmbeddedImageHeader", String.class);
        m.setAccessible(true);

        assertEquals(Boolean.TRUE, m.invoke(excelAiImportService, "主图URL"));
        assertEquals(Boolean.TRUE, m.invoke(excelAiImportService, "详情图URLs"));
        assertEquals(Boolean.TRUE, m.invoke(excelAiImportService, "产品图样"));
        assertEquals(Boolean.FALSE, m.invoke(excelAiImportService, "型号"));
    }

    @org.junit.jupiter.api.Test
    void postProcessMapping_shouldKeepUrlMappingForHybridImageColumns() throws Exception {
        // 混合图片列「主图URL」：URL 字段映射必须保留（内嵌提取与 URL 下载并行）；
        // 纯内嵌图片列「产品图样」的误映射仍被丢弃（既有行为不变）
        Class<?> processedClass = Class.forName("com.rsdp.service.ExcelAiImportService$ProcessedMapping");
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod(
            "postProcessMapping", java.util.Map.class, java.util.Map.class, java.util.Map.class);
        m.setAccessible(true);

        java.util.Map<String, String> aiMapping = new java.util.HashMap<>(java.util.Map.of(
            "主图URL", "primaryImageUrl",
            "产品图样", "primaryImageUrl",
            "型号", "externalCode"));
        java.util.Map<Integer, String> cleanHeaders = java.util.Map.of(
            0, "型号", 1, "主图URL", 2, "产品图样");
        java.util.Map<Integer, String> mergedHeaders = cleanHeaders;

        Object result = m.invoke(excelAiImportService, aiMapping, cleanHeaders, mergedHeaders);
        java.lang.reflect.Method mappingAccessor = processedClass.getDeclaredMethod("mapping");
        mappingAccessor.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.Map<String, String> mapping = (java.util.Map<String, String>) mappingAccessor.invoke(result);

        assertEquals("primaryImageUrl", mapping.get("主图URL"), "混合图片列应保留 URL 映射");
        assertNull(mapping.get("产品图样"), "纯内嵌图片列的误映射仍应丢弃");
        assertEquals("externalCode", mapping.get("型号"));
    }

    @org.junit.jupiter.api.Test
    void resolveRskuProductLevel_shouldFallbackToFactoryPrimaryLevel() throws Exception {
        // 报价侧等级兜底（2026-11-05）：行内 → 请求默认 → 工厂主等级，全空才 null
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod(
            "resolveRskuProductLevel", com.rsdp.dto.excel.ProductImportRow.class, String.class,
            String.class, java.util.Map.class, java.util.List.class);
        m.setAccessible(true);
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
        assertEquals("S", m.invoke(excelAiImportService, row, null, "A034", dictCache, issues));
        assertEquals(0, issues.size());

        // 行内/默认均空 → 工厂主等级兜底 + 行级提示
        row.setProductLevel(null);
        assertEquals("A", m.invoke(excelAiImportService, row, null, "A034", dictCache, issues));
        assertEquals(1, issues.size());
        assertTrue(issues.get(0).contains("工厂主等级"), issues.get(0));

        // 请求默认值优先于工厂主等级
        issues.clear();
        assertEquals("S", m.invoke(excelAiImportService, row, "S", "A034", dictCache, issues));
        assertEquals(0, issues.size());

        // 无工厂上下文 → null（不兜底）
        assertNull(m.invoke(excelAiImportService, row, null, null, dictCache, issues));
    }

    @org.junit.jupiter.api.Test
    void applyAttemptOutcomeToResult_shouldKeepRowIssuesAndMergeItemFailures() throws Exception {
        // 空心成功修复（2026-11-05）：行级问题（报价失败等 rowIssues）不再被 Attempt 聚合丢弃；
        // AttemptItem 行级失败按 行号+原因 去重并入，失败计数不被问题明细撑大
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod(
            "applyAttemptOutcomeToResult", ExcelImportAttempt.class, com.rsdp.dto.response.ExcelAiImportResult.class);
        m.setAccessible(true);

        com.rsdp.dto.response.ExcelAiImportResult result = new com.rsdp.dto.response.ExcelAiImportResult();
        result.setSuccessCount(100);
        result.setFailedCount(2);
        result.setFailures(new java.util.ArrayList<>(java.util.List.of(
            new com.rsdp.dto.response.ExcelAiImportFailure(0, "图片提取失败：部分图片未提取"),
            new com.rsdp.dto.response.ExcelAiImportFailure(5, "产品等级未提供，报价按工厂主等级 A 兜底"))));
        ExcelImportAttempt attempt = new ExcelImportAttempt();
        attempt.setAttemptId("ATT-1");
        attempt.setResultSummary("{\"rowsSucceeded\":100,\"rowsFailed\":2,\"rowsSkipped\":0}");
        when(attemptService.aggregateItemFailures("ATT-1")).thenReturn(java.util.List.of(
            new com.rsdp.dto.response.ExcelAiImportFailure(5, "产品等级未提供，报价按工厂主等级 A 兜底"),
            new com.rsdp.dto.response.ExcelAiImportFailure(7, "校验失败: 品类码不存在")));

        m.invoke(excelAiImportService, attempt, result);

        assertEquals(2, result.getFailedCount(), "失败计数维持 Attempt 权威口径");
        assertEquals(3, result.getFailures().size(), "批次级问题+行级问题+去重后的行级失败");
        assertTrue(result.getFailures().stream().anyMatch(f -> f.getReason().contains("工厂主等级")),
            "行级报价问题必须保留在失败明细里");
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
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod(
            "normalizeRowStylesWithFallback", com.rsdp.dto.excel.ProductImportRow.class, java.util.Map.class, java.util.List.class);
        m.setAccessible(true);
        java.util.Map<String, java.util.List<com.rsdp.entity.CategoryDict>> dictCache = java.util.Map.of(
            "style", java.util.List.of(createDict("style", "MC", "中古风")));
        java.util.List<String> issues = new java.util.ArrayList<>();

        // 全部未识别：置空（createRspu 兜底待识别）
        com.rsdp.dto.excel.ProductImportRow all = new com.rsdp.dto.excel.ProductImportRow();
        all.setPositioningLabel("轻奢");
        m.invoke(excelAiImportService, all, dictCache, issues);
        assertNull(all.getPositioningLabel());
        assertEquals(1, issues.size());

        // 部分可识别：保留可识别值，剔除未识别值并记问题
        issues.clear();
        com.rsdp.dto.excel.ProductImportRow partial = new com.rsdp.dto.excel.ProductImportRow();
        partial.setPositioningLabel("中古风,轻奢");
        m.invoke(excelAiImportService, partial, dictCache, issues);
        assertEquals("中古风", partial.getPositioningLabel());
        assertEquals(1, issues.size());

        // 全部可识别：原样不动、无问题
        issues.clear();
        com.rsdp.dto.excel.ProductImportRow ok = new com.rsdp.dto.excel.ProductImportRow();
        ok.setPositioningLabel("中古风");
        m.invoke(excelAiImportService, ok, dictCache, issues);
        assertEquals("中古风", ok.getPositioningLabel());
        assertEquals(0, issues.size());
    }

    @org.junit.jupiter.api.Test
    void fuzzyMatchStandardField_shouldMapImageUrlHeadersToImageUrlFields() throws Exception {
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod("fuzzyMatchStandardField", String.class);
        m.setAccessible(true);

        // 含「图」+「url/链接」特征：单元格是链接文字，映射图片 URL 字段（修复"主图URL被丢弃"误伤）
        assertEquals("primaryImageUrl", m.invoke(excelAiImportService, "主图URL"));
        assertEquals("primaryImageUrl", m.invoke(excelAiImportService, "图片链接"));
        assertEquals("detailImageUrls", m.invoke(excelAiImportService, "详情图URLs"));
        // 表头清洗剥离英文后缀后的形态（clean("主图URL")→"主图"）同样命中：
        // 混合列由 postProcessMapping 的 URL 承载豁免保留映射，纯内嵌列仍被丢弃
        assertEquals("primaryImageUrl", m.invoke(excelAiImportService, "主图"));
        assertEquals("detailImageUrls", m.invoke(excelAiImportService, "详情图"));
        assertEquals("detailImageUrls", m.invoke(excelAiImportService, "附图"));
        // 纯图片列（内嵌图片）仍不映射，走内嵌提取
        assertNull(m.invoke(excelAiImportService, "产品图样"));
        assertNull(m.invoke(excelAiImportService, "PICTURE"));
    }

    @org.junit.jupiter.api.Test
    void forwardFillKeyColumns_shouldAlsoFillCategoryCode() throws Exception {
        // A9：下填拆分为结构性字段（整列）+ 自由文本字段（合并单元格范围内）；
        // physicalLayout 传 null 时自由文本列不下填，结构性字段行为不变
        Class<?> layoutClass = Class.forName("com.rsdp.service.ExcelAiImportService$PhysicalLayout");
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod(
            "forwardFillKeyColumns", java.util.List.class, java.util.Map.class, layoutClass);
        m.setAccessible(true);

        java.util.Map<String, String> mapping = java.util.Map.of(
            "型号", "externalCode", "类别", "categoryCode");
        java.util.List<java.util.Map<String, String>> rows = new java.util.ArrayList<>();
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "A001", "类别", "茶桌")));
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "", "类别", "")));

        m.invoke(excelAiImportService, rows, mapping, null);

        // 合并单元格语义的后续空行应继承上一行的型号与品类
        assertEquals("A001", rows.get(1).get("型号"));
        assertEquals("茶桌", rows.get(1).get("类别"));
    }

    @Test
    void forwardFillKeyColumns_shouldNotFillDownDescriptionWithoutMergedRange() throws Exception {
        // A9：description/materialTags 自由文本列无合并单元格信息（physicalLayout=null）时不下填，
        // 避免整列无差别下填把上一产品的描述污染到无关行
        Class<?> layoutClass = Class.forName("com.rsdp.service.ExcelAiImportService$PhysicalLayout");
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod(
            "forwardFillKeyColumns", java.util.List.class, java.util.Map.class, layoutClass);
        m.setAccessible(true);

        java.util.Map<String, String> mapping = java.util.Map.of(
            "型号", "externalCode", "描述", "description", "材质", "materialTags");
        java.util.List<java.util.Map<String, String>> rows = new java.util.ArrayList<>();
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "A001", "描述", "真皮沙发", "材质", "牛皮")));
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "", "描述", "", "材质", "")));

        m.invoke(excelAiImportService, rows, mapping, null);

        // 结构性字段（型号）仍整列下填；自由文本字段（描述/材质）不下填
        assertEquals("A001", rows.get(1).get("型号"));
        assertEquals("", rows.get(1).get("描述"), "无合并单元格信息时描述不得下填");
        assertEquals("", rows.get(1).get("材质"), "无合并单元格信息时材质标签不得下填");
    }

    @Test
    void forwardFillKeyColumns_shouldFillDownDescriptionWithinMergedRange() throws Exception {
        // A9：description 列存在纵向合并单元格时，仅在合并范围内下填，范围外的行不受影响
        Class<?> layoutClass = Class.forName("com.rsdp.service.ExcelAiImportService$PhysicalLayout");
        Class<?> rowRangeClass = Class.forName("com.rsdp.service.ExcelAiImportService$RowRange");

        java.lang.reflect.Constructor<?> rangeCtor = rowRangeClass.getDeclaredConstructor(int.class, int.class);
        rangeCtor.setAccessible(true);
        // 合并范围覆盖物理行 1~2（两条数据行），不含物理行 3
        Object mergedRange = rangeCtor.newInstance(1, 2);

        java.lang.reflect.Constructor<?> layoutCtor = layoutClass.getDeclaredConstructor(
            java.util.List.class, java.util.Set.class, int.class, int.class,
            java.util.List.class, String.class, java.util.List.class, java.util.Map.class);
        layoutCtor.setAccessible(true);
        Object layout = layoutCtor.newInstance(
            java.util.List.of(1, 2, 3), java.util.Set.of(), 0, 2,
            java.util.List.of(), "Sheet1", java.util.List.of("型号", "描述"),
            java.util.Map.of("描述", java.util.List.of(mergedRange)));

        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod(
            "forwardFillKeyColumns", java.util.List.class, java.util.Map.class, layoutClass);
        m.setAccessible(true);

        java.util.Map<String, String> mapping = java.util.Map.of("型号", "externalCode", "描述", "description");
        java.util.List<java.util.Map<String, String>> rows = new java.util.ArrayList<>();
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "A001", "描述", "真皮沙发")));
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "", "描述", "")));
        rows.add(new java.util.HashMap<>(java.util.Map.of("型号", "B002", "描述", "")));

        m.invoke(excelAiImportService, rows, mapping, layout);

        assertEquals("真皮沙发", rows.get(1).get("描述"), "合并范围内的空白行应继承合并值");
        assertEquals("", rows.get(2).get("描述"), "合并范围外的行不得被污染");
    }

    @Test
    void confirmAndImport_shouldNotClaimBatchWhenMappingEmpty() {
        // P1-1：映射为空属于可在抢占前完成的前置校验，不应把批次推进 importing
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of());

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("字段映射不能为空"), "异常信息: " + e.getMessage());
        verify(batchMapper, never()).claimForImport(anyString());
        verify(batchMapper, never()).resetToPending(anyString());
    }

    @Test
    void confirmAndImport_shouldResetBatchToPendingWhenTaskCreationFails() {
        // P1-1 + 3.2：抢占成功后建异步任务异常 → 批次复位 pending，用户可重试
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);
        when(asyncTaskMapper.insert(any(AsyncTask.class))).thenThrow(new RuntimeException("DB 故障"));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));

        RuntimeException e = assertThrows(RuntimeException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("DB 故障"), "异常信息: " + e.getMessage());
        verify(batchMapper, times(1)).resetToPending("BATCH-X");
    }

    @Test
    void confirmAndImport_shouldNotMaskOriginalErrorWhenResetFails() {
        // P1-1：复位本身失败时只记日志，不掩盖原始异常
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);
        when(asyncTaskMapper.insert(any(AsyncTask.class))).thenThrow(new RuntimeException("DB 故障"));
        when(batchMapper.resetToPending("BATCH-X")).thenThrow(new RuntimeException("db down"));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));

        RuntimeException e = assertThrows(RuntimeException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("DB 故障"), "异常信息: " + e.getMessage());
    }

    @Test
    void confirmAndImport_shouldReturnImmediatelyAndDispatchAsyncTask() {
        // 3.2：confirm 立即返回受理状态（batchId/taskId/importing），建 excel_import 任务并投递，
        // 不触发行循环（previewRows 为坏 JSON，若同步执行会立即失败）
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        batch.setPreviewRows("not-a-json");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));

        ExcelAiImportSubmitResult submit = excelAiImportService.confirmAndImport(request);

        assertEquals("BATCH-X", submit.getBatchId());
        assertNotNull(submit.getTaskId());
        assertEquals("importing", submit.getStatus());
        // 建任务：task_type=excel_import，input_data 携带 batchId 与确认后的请求
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper).insert(taskCaptor.capture());
        assertEquals("excel_import", taskCaptor.getValue().getTaskType());
        assertEquals("pending", taskCaptor.getValue().getStatus());
        assertTrue(taskCaptor.getValue().getInputData().contains("BATCH-X"), "inputData: "
            + taskCaptor.getValue().getInputData());
        assertTrue(taskCaptor.getValue().getInputData().contains("\"request\""), "inputData: "
            + taskCaptor.getValue().getInputData());
        // 无活动事务时直接投递
        verify(asyncTaskProcessor).processExcelImport(submit.getTaskId(), "BATCH-X");
        // 未触发行循环/数据预处理
        verify(rspuMapper, never()).insert(any(RspuMaster.class));
    }

    @Test
    void confirmAndImport_shouldRestoreBatchWhenDispatchRejected() {
        // 3.2：投递被线程池拒绝（AbortPolicy）→ 任务置 failed + 批次复位 pending + 抛业务异常
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("pending");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);
        doThrow(new org.springframework.core.task.TaskRejectedException("pool full", null))
            .when(asyncTaskProcessor).processExcelImport(anyString(), eq("BATCH-X"));

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.confirmAndImport(request));
        assertTrue(e.getMessage().contains("投递被拒绝"), "异常信息: " + e.getMessage());
        verify(batchMapper, times(1)).resetToPending("BATCH-X");
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper).updateById(taskCaptor.capture());
        assertEquals("failed", taskCaptor.getValue().getStatus());
    }

    @Test
    void executeImport_shouldMarkBatchFailedOnFatalError() throws Exception {
        // 3.2：异步执行致命失败（对齐 processDocumentImport 终态口径）→ 批次 failed +
        // 失败原因写入批次失败明细；异常继续抛出由 AsyncTaskProcessor 对齐任务状态
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("importing");
        batch.setPreviewRows("not-a-json");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-X");
        request.setMapping(Map.of("名称", "productName"));
        AsyncTask task = new AsyncTask();
        task.setTaskId("TASK-X");
        task.setTaskType("excel_import");
        task.setInputData(objectMapper.writeValueAsString(Map.of("batchId", "BATCH-X", "request", request)));
        when(asyncTaskMapper.selectById("TASK-X")).thenReturn(task);

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.executeImport("TASK-X", "BATCH-X"));
        assertTrue(e.getMessage().contains("读取批次原始数据失败"), "异常信息: " + e.getMessage());

        ArgumentCaptor<ExcelImportBatch> batchCaptor = ArgumentCaptor.forClass(ExcelImportBatch.class);
        verify(batchMapper).updateById(batchCaptor.capture());
        assertEquals("failed", batchCaptor.getValue().getStatus());
        assertTrue(batchCaptor.getValue().getFailures().contains("读取批次原始数据失败"),
            "failures: " + batchCaptor.getValue().getFailures());
    }

    @Test
    void executeImport_shouldRejectWhenTaskInputMissing() {
        // 3.2：任务不存在或无 input_data → 业务异常（由处理器落任务 failed）
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-X");
        batch.setStatus("importing");
        when(batchMapper.selectById("BATCH-X")).thenReturn(batch);

        BusinessException e = assertThrows(BusinessException.class,
            () -> excelAiImportService.executeImport("TASK-MISSING", "BATCH-X"));
        assertTrue(e.getMessage().contains("导入任务不存在"), "异常信息: " + e.getMessage());
    }

    @Test
    void executeImport_shouldRefreshBatchHeartbeatDuringRowLoop() throws IOException {
        // 3.2：行循环逐行刷新批次 updated_at 心跳，防止长导入被 reapStaleImporting 误收割
        ExcelAiMappingRequest request = prepareSingleRowImportViaPreview();
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenAnswer(inv -> {
            RspuMaster rspu = inv.getArgument(0);
            rspu.setRspuId("RSPU-TEST");
            return 1;
        });
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("RSPU-TEST-V001");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        verify(batchMapper, atLeastOnce()).touchImporting(request.getBatchId());
    }

    @org.junit.jupiter.api.Test
    void fuzzyMatchStandardField_shouldPreferNarrowCodeAndVariantMatches() throws Exception {
        // P1-3：码类窄匹配优先于颜色/尺寸宽匹配；「规格/模块」优先映射 variantDisplayName
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod("fuzzyMatchStandardField", String.class);
        m.setAccessible(true);

        assertEquals("sizeCode", m.invoke(excelAiImportService, "尺寸码"));
        assertEquals("sizeCode", m.invoke(excelAiImportService, "SIZE CODE"));
        assertEquals("colorCode", m.invoke(excelAiImportService, "颜色码"));
        assertEquals("colorCode", m.invoke(excelAiImportService, "COLOR CODE"));
        assertEquals("variantDisplayName", m.invoke(excelAiImportService, "规格/模块"));
        // 「规格」单独出现仍映射 dimensions（既有行为不变）
        assertEquals("dimensions", m.invoke(excelAiImportService, "规格"));
        assertEquals("dimensions", m.invoke(excelAiImportService, "产品尺寸"));
        assertEquals("colorPrimaryName", m.invoke(excelAiImportService, "颜色"));
    }

    @Test
    void confirmAndImport_shouldInitRowWithPhysicalRowNumber() throws IOException {
        // P2-4：行级记录 excel_row_number 使用物理行号，与失败明细口径一致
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
        // 双行表头场景数据行物理行号为 2（0-based），initRow 应收到展示口径 3
        verify(excelImportRowService).initRow(anyString(), eq(3), eq("product"), anyMap(), any(), anyMap(), any());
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
    void getAccessibleBatch_shouldRestrictLegacyBatchToAdmin() {
        // P2-7：createdBy 为 null 的历史批次仅 ADMIN 可访问
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("B-LEGACY");
        batch.setCreatedBy(null);
        when(batchMapper.selectById("B-LEGACY")).thenReturn(batch);

        try (var mocked = mockStatic(SecurityOperatorContext.class)) {
            mocked.when(SecurityOperatorContext::isCurrentUserAdmin).thenReturn(false);
            mocked.when(SecurityOperatorContext::currentUserId).thenReturn("user-1");
            assertThrows(ForbiddenException.class, () -> excelAiImportService.getAccessibleBatch("B-LEGACY"));

            mocked.when(SecurityOperatorContext::isCurrentUserAdmin).thenReturn(true);
            assertSame(batch, excelAiImportService.getAccessibleBatch("B-LEGACY"));
        }
    }

    @org.junit.jupiter.api.Test
    void downloadImage_shouldPreflightContentLengthAndLimitRead() throws Exception {
        // P2-8：Content-Length 超限直接拒绝（不读取正文）；正常小图可下载
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod(
            "downloadImage", String.class, boolean.class);
        m.setAccessible(true);

        byte[] smallPng = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");
        com.sun.net.httpserver.HttpServer server =
            com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(0), 0);
        server.createContext("/big", exchange -> {
            // 声明 25MB Content-Length 但不发送正文：预检应直接拒绝，不读取
            exchange.sendResponseHeaders(200, 25L * 1024 * 1024);
            exchange.close();
        });
        server.createContext("/small", exchange -> {
            exchange.sendResponseHeaders(200, smallPng.length);
            exchange.getResponseBody().write(smallPng);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            assertNull(m.invoke(excelAiImportService, "http://localhost:" + port + "/big", true),
                "Content-Length 超限应直接拒绝");
            assertNotNull(m.invoke(excelAiImportService, "http://localhost:" + port + "/small", true),
                "正常小图应可下载");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void confirmAndImport_shouldNotReportImageExtractionFailureForCsv() throws IOException {
        // P2-9：CSV 批次无内嵌图片概念，不应出现虚假的「图片提取失败」批次级失败明细
        byte[] csvBytes = "品类,名称\nFS,休闲椅A\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-CSV");
        batch.setFileName("test.csv");
        batch.setStoragePath("excel-imports/BATCH-CSV.csv");
        batch.setStatus("pending");
        batch.setPreviewRows("[{\"品类\":\"FS\",\"名称\":\"休闲椅A\"}]");
        batch.setPriceColumns("[]");
        when(batchMapper.selectById("BATCH-CSV")).thenReturn(batch);
        when(storageService.get(anyString())).thenAnswer(inv -> new ByteArrayInputStream(csvBytes));
        stubCommonDicts();

        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-CSV");
        request.setMapping(Map.of("品类", "categoryCode", "名称", "productName"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        assertTrue(result.getFailures().stream()
                .noneMatch(f -> f.getReason() != null && f.getReason().contains("图片提取失败")),
            "CSV 批次不应出现图片提取失败: " + result.getFailures());
    }

    @org.junit.jupiter.api.Test
    void filterSelectedPriceColumns_shouldDistinguishNullAndEmptySelection() throws Exception {
        // P2-10：null（未提供）→ 默认全部；显式空数组 [] → 不选任何价格列
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod(
            "filterSelectedPriceColumns", java.util.List.class, java.util.List.class);
        m.setAccessible(true);

        PriceColumnInfo p1 = new PriceColumnInfo();
        p1.setHeader("价格-A级布");
        PriceColumnInfo p2 = new PriceColumnInfo();
        p2.setHeader("价格-AA级布");
        List<PriceColumnInfo> all = List.of(p1, p2);

        assertEquals(all, m.invoke(excelAiImportService, all, null), "null 应兜底全选");
        assertEquals(List.of(), m.invoke(excelAiImportService, all, List.of()), "显式空数组应返回空");
        assertEquals(List.of(p1), m.invoke(excelAiImportService, all, List.of("价格-A级布")));
    }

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
    void getStatus_shouldAggregateTasksAndSkippedCountFromRows() {
        // P2-15：状态接口从行级记录聚合 tasks 配对列表与 skippedCount
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-TEST");
        batch.setFileName("test.xlsx");
        batch.setStatus("done");
        batch.setTotalRows(3);
        batch.setSuccessCount(2);
        batch.setFailedCount(0);
        batch.setFailures("[]");
        when(batchMapper.selectById("BATCH-TEST")).thenReturn(batch);

        com.rsdp.entity.ExcelImportRow row1 = new com.rsdp.entity.ExcelImportRow();
        row1.setStatus("success");
        row1.setAiTaskId("TASK-1");
        row1.setGeneratedRspuId("RSPU-1");
        com.rsdp.entity.ExcelImportRow row2 = new com.rsdp.entity.ExcelImportRow();
        row2.setStatus("skipped");
        com.rsdp.entity.ExcelImportRow row3 = new com.rsdp.entity.ExcelImportRow();
        row3.setStatus("success");
        row3.setGeneratedRspuId("RSPU-1");
        when(excelImportRowService.listByBatch("BATCH-TEST")).thenReturn(List.of(row1, row2, row3));

        ExcelAiImportStatusResponse response = excelAiImportService.getStatus("BATCH-TEST");

        assertEquals(1, response.getTasks().size());
        assertEquals("TASK-1", response.getTasks().get(0).getTaskId());
        assertEquals("RSPU-1", response.getTasks().get(0).getRspuId());
        assertEquals(1, response.getSkippedCount());
    }

    private void stubCommonDicts() {
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", "FS", "沙发")));
        when(dictService.listByType("style")).thenReturn(List.of());
        when(dictService.listByType("scene")).thenReturn(List.of());
        when(dictService.listByType("material")).thenReturn(List.of());
        when(dictService.listByType("size")).thenReturn(List.of());
        when(dictService.listByType("color")).thenReturn(List.of());
        when(dictService.listByType("factory_level")).thenReturn(List.of());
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

    @Test
    void confirmAndImport_shouldReclaimDoneBatchForUpdateImport() throws IOException {
        // done 批次「以更新模式重新导入」：允许重新 claim，旧行级记录整体清理，结果字段由 SQL 重置
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId("BATCH-DONE");
        batch.setFileName("test.xlsx");
        batch.setStoragePath("excel-imports/BATCH-DONE.xlsx");
        batch.setStatus("done");
        batch.setSuccessCount(1);
        batch.setFailedCount(0);
        batch.setPreviewRows("[{\"品类\":\"FS\",\"名称\":\"休闲椅A\"}]");
        batch.setPriceColumns("[]");
        when(batchMapper.selectById("BATCH-DONE")).thenReturn(batch);
        when(storageService.get(anyString()))
            .thenAnswer(inv -> new ByteArrayInputStream(createExcelWithCodeAndName()));
        stubCommonDicts();
        when(rspuMapper.insert(any(RspuMaster.class))).thenReturn(1);
        RspuVariantResponse variantResponse = new RspuVariantResponse();
        variantResponse.setVariantId("V-1");
        when(rspuVariantService.createVariant(anyString(), any())).thenReturn(variantResponse);

        ExcelAiMappingRequest request = new ExcelAiMappingRequest();
        request.setBatchId("BATCH-DONE");
        request.setMapping(Map.of("品类", "categoryCode", "名称", "productName"));

        ExcelAiImportResult result = confirmAndImport(request);

        assertEquals(1, result.getSuccessCount(), "导入失败明细: " + result.getFailures());
        verify(batchMapper).claimForImport("BATCH-DONE");
        verify(excelImportRowService).deleteByBatch("BATCH-DONE");
        assertEquals("done", batch.getStatus(), "导入完成后批次应回到 done");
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

    private byte[] createExcelWithDescriptionAndRetailPrice() {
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
                () -> excelAiImportService.cloneRowImages("BATCH-FAILED", 2, 5));
            assertTrue(e.getMessage().contains("不能再编辑"), "异常信息: " + e.getMessage());
        }
        verify(excelImportRowService, never()).updateImageOverrides(anyLong(), anyList());
    }

    @Test
    void safeErrorMessage_shouldFallbackToExceptionClassNameWhenMessageNull() throws Exception {
        // A12：message 为 null 时回退异常类名，避免 "系统异常: null" 文案
        java.lang.reflect.Method m = ExcelAiImportService.class.getDeclaredMethod(
            "safeErrorMessage", Throwable.class);
        m.setAccessible(true);
        assertEquals("NullPointerException", m.invoke(null, new NullPointerException()));
        assertEquals("自定义原因", m.invoke(null, new IllegalStateException("自定义原因")));
    }

    @Test
    void compareImageKeys_shouldSortNumericallyByComponents() {
        // 字典序会把 "0,1,10,0" 排在 "0,1,2,0" 前面，但数值序应相反
        assertTrue(ExcelAiImportService.compareImageKeys("0,1,2,0", "0,1,10,0") < 0);
        assertTrue(ExcelAiImportService.compareImageKeys("0,1,10,0", "0,1,2,0") > 0);
        assertEquals(0, ExcelAiImportService.compareImageKeys("0,1,2,0", "0,1,2,0"));

        // 同一列内按 imageIndex 排序
        assertTrue(ExcelAiImportService.compareImageKeys("0,1,5,0", "0,1,5,1") < 0);

        // sheet/行 不同也能正确比较
        assertTrue(ExcelAiImportService.compareImageKeys("0,2,1,0", "1,1,1,0") < 0);
        assertTrue(ExcelAiImportService.compareImageKeys("0,1,1,0", "0,2,1,0") < 0);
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
            List<String> result = excelAiImportService.cloneRowImages("BATCH-TEST", 2, 5);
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
                List<String> result = excelAiImportService.cloneRowImages(batchId, 2, 5);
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


    @Test
    void stripsPackagingAndDrawingDimensionsFromExistingTemplates() {
        Map<String, String> fields = org.springframework.test.util.ReflectionTestUtils.invokeMethod(
            excelAiImportService, "sanitizeMapping", Map.of(
                "包装尺寸\n长*宽*高(MM)", "dimensions,description",
                "产品尺寸图", "dimensions", "总体积m³", "dimensions",
                "Carton Size", "dimensions", "尺寸(W*D*H)", "dimensions"));
        assertEquals(Map.of("包装尺寸\n长*宽*高(MM)", "description", "尺寸(W*D*H)", "dimensions"), fields);
    }

    @Test
    void oldTemplatePreservesDescriptionButNeverUsesPackagingAsFallback() {
        var mapping = Map.of("品类", "categoryCode", "包装尺寸", "description,dimensions",
            "产品尺寸图", "dimensions", "尺寸", "dimensions");
        for (String size : List.of("", "560*590*820")) {
            com.rsdp.dto.excel.ProductImportRow row = org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                excelAiImportService, "buildProductImportRow",
                Map.of("品类", "OF", "包装尺寸", "650*340*660MM", "产品尺寸图", "=DISPIMG(ID,1)", "尺寸", size),
                mapping, null, null, null, Map.of(), null);
            assertEquals("650*340*660MM", row.getDescription());
            assertEquals(size.isEmpty() ? null : size, row.getDimensionsText());
            if (size.isEmpty()) assertNull(row.getKeySpecs());
        }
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
