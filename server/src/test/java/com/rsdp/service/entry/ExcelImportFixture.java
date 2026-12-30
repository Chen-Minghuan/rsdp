package com.rsdp.service.entry;

import com.rsdp.service.ai.VisionService;
import com.rsdp.service.dictionary.DictAliasService;
import com.rsdp.service.dictionary.DictResolverService;
import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.DictUnresolvedService;
import com.rsdp.service.factory.FactoryLeadTimeRuleService;
import com.rsdp.service.factory.SupplierIdentityResolutionService;
import com.rsdp.service.factory.SupplierProductRefService;
import com.rsdp.service.identity.PermissionService;
import com.rsdp.service.identity.UserRoleService;
import com.rsdp.service.product.RskuService;
import com.rsdp.service.product.RspuCodeService;
import com.rsdp.service.product.RspuFactoryMappingService;
import com.rsdp.service.product.RspuPriceSummaryService;
import com.rsdp.service.product.RspuVariantService;
import com.rsdp.service.system.AuditLogService;
import com.rsdp.service.task.AsyncTaskProcessor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.storage.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mock;
import org.mockito.Spy;
import org.springframework.transaction.PlatformTransactionManager;




/** 多组导入测试共用真实的解析、复核和写入流程，复用同一批模拟外部依赖。 */
abstract class ExcelImportFixture {
    @Mock
    com.rsdp.service.product.RspuAssociationHelper associationHelper;

    ExcelAiImportService excelAiImportService;

    @Mock
    ExcelImportBatchMapper batchMapper;
    @Mock
    com.rsdp.mapper.ExcelImportMappingTemplateMapper mappingTemplateMapper;
    @Mock
    VisionService visionService;
    @Mock
    RspuMapper rspuMapper;
    @Mock
    RspuVariantMapper rspuVariantMapper;
    @Mock
    RspuVariantService rspuVariantService;
    @Mock
    RskuService rskuService;
    @Mock
    ImageAssetsMapper imageAssetsMapper;
    @Mock
    AsyncTaskMapper asyncTaskMapper;
    @Mock
    AsyncTaskProcessor asyncTaskProcessor;
    @Mock
    StorageService storageService;
    @Mock
    DictService dictService;
    @Mock
    AuditLogService auditLogService;
    @Mock
    PlatformTransactionManager transactionManager;
    @Mock
    RspuFactoryMappingService rspuFactoryMappingService;
    @Mock
    FactoryLeadTimeRuleService factoryLeadTimeRuleService;
    @Mock
    ExcelImportRowService excelImportRowService;
    @Mock
    DictResolverService dictResolverService;
    @Mock
    DictAliasService dictAliasService;
    @Mock
    DictUnresolvedService dictUnresolvedService;
    @Mock
    RspuPriceSummaryService rspuPriceSummaryService;
    @Mock
    RspuCodeService rspuCodeService;
    @Mock
    DataScopeHelper dataScopeHelper;
    @Mock
    com.rsdp.mapper.FactoryMasterMapper factoryMasterMapper;
    @Mock
    com.rsdp.mapper.SysUserMapper sysUserMapper;
    @Mock
    UserRoleService userRoleService;
    @Mock
    PermissionService permissionService;
    @Mock
    com.rsdp.security.datascope.DataScopeContext dataScopeContext;
    @Mock
    SupplierIdentityResolutionService supplierIdentityResolutionService;
    @Mock
    SupplierProductRefService supplierProductRefService;
    @Mock
    ExcelImportPreviewSnapshotService previewSnapshotService;
    @Mock
    ExcelImportAttemptService attemptService;
    @Spy
    ObjectMapper objectMapper = new ObjectMapper();

    ExcelSupplyWriter excelSupplyWriter;
    ExcelImportRun excelImportRun;
    ExcelRowFields excelRowFields;

    @BeforeEach
    void assembleImportService() {
        var previewImages = new ExcelPreviewImages();
        var excelBatchCodec = new ExcelBatchCodec(objectMapper);
        var excelBatchData = new ExcelBatchData(rspuMapper, rspuVariantMapper, imageAssetsMapper, dictService,
            factoryLeadTimeRuleService, dictUnresolvedService, supplierIdentityResolutionService);
        var excelCategoryCodes = new ExcelCategoryCodes(dictResolverService, dictAliasService);
        var excelCategorySuggestions = new ExcelCategorySuggestions(visionService, dictService, auditLogService,
            objectMapper, dictAliasService);
        var excelPhysicalLayout = new ExcelPhysicalLayout(storageService);
        var excelSnapshotGroups = new ExcelSnapshotGroups(dictService, objectMapper, excelCategoryCodes);
        var excelCategoryReview = new ExcelCategoryReview(batchMapper, dictService, objectMapper,
            previewSnapshotService, excelBatchCodec, excelCategoryCodes, excelCategorySuggestions,
            excelPhysicalLayout, excelSnapshotGroups);
        var excelImportExecution = new ExcelImportExecution(batchMapper, asyncTaskMapper, asyncTaskProcessor,
            auditLogService, objectMapper, sysUserMapper, userRoleService, permissionService, dataScopeContext,
            excelBatchCodec);
        var excelWorkbookFiles = new ExcelWorkbookFiles(batchMapper, storageService, dataScopeHelper,
            factoryMasterMapper, excelPhysicalLayout);
        var excelPreviewEdits = new ExcelPreviewEdits(previewImages, batchMapper, storageService, objectMapper,
            excelImportRowService, excelWorkbookFiles, excelPhysicalLayout);
        var excelImageTasks = new ExcelImageTasks(asyncTaskMapper, asyncTaskProcessor, objectMapper);
        var excelRowValidation = new ExcelRowValidation(null, objectMapper);
        var excelProductWriter = new ExcelProductWriter(rspuMapper, null, null, auditLogService,
            associationHelper, objectMapper, dataScopeHelper, rspuCodeService, sysUserMapper,
            supplierIdentityResolutionService, excelBatchCodec, excelRowValidation);
        var excelRowImages = new ExcelRowImages(imageAssetsMapper, storageService, auditLogService, objectMapper,
            excelImportRowService, excelPreviewEdits);
        excelRowFields = new ExcelRowFields(objectMapper, excelCategoryCodes);
        var excelRowPreparation = new ExcelRowPreparation(excelImportRowService, excelCategoryCodes,
            excelRowFields, excelRowImages);
        var excelVariantWriter = new ExcelVariantWriter(rspuVariantMapper, rspuVariantService, objectMapper);
        excelSupplyWriter = new ExcelSupplyWriter(rspuVariantService, rskuService, rspuFactoryMappingService,
            factoryLeadTimeRuleService, factoryMasterMapper, excelVariantWriter);
        var excelRowWriter = new ExcelRowWriter(rspuMapper, transactionManager, dataScopeHelper,
            supplierProductRefService, attemptService, excelImageTasks, excelProductWriter, excelRowImages,
            excelRowPreparation, excelSupplyWriter);
        excelImportRun = new ExcelImportRun(previewImages, batchMapper, storageService, objectMapper,
            transactionManager, excelImportRowService, dictAliasService, rspuPriceSummaryService, attemptService,
            excelBatchCodec, excelBatchData, excelCategorySuggestions, excelPhysicalLayout, excelPreviewEdits,
            excelRowWriter, excelSnapshotGroups, excelWorkbookFiles);
        var excelMappingTemplates = new ExcelMappingTemplates(mappingTemplateMapper, objectMapper,
            excelBatchCodec);
        var excelImportCoordinator = new ExcelImportCoordinator(batchMapper, auditLogService, objectMapper,
            dataScopeHelper, factoryMasterMapper, sysUserMapper, dataScopeContext, previewSnapshotService,
            attemptService, excelBatchCodec, excelCategoryReview, excelImportExecution, excelImportRun,
            excelMappingTemplates);
        var excelImportStatus = new ExcelImportStatus(previewImages, batchMapper, storageService, objectMapper,
            excelImportRowService, excelBatchCodec, excelPhysicalLayout, excelPreviewEdits, excelWorkbookFiles);
        var excelWorkbookPreview = new ExcelWorkbookPreview(batchMapper, visionService, storageService,
            objectMapper, transactionManager, factoryMasterMapper, excelCategoryReview, excelCategorySuggestions,
            excelMappingTemplates, excelWorkbookFiles);
        excelAiImportService = new ExcelAiImportService(previewImages, storageService, dictService, objectMapper,
            excelImportRowService, dictAliasService, sysUserMapper, dataScopeContext,
            supplierIdentityResolutionService, excelBatchCodec, excelBatchData, excelCategoryCodes,
            excelCategoryReview, excelImportCoordinator, excelImportExecution, excelImportStatus,
            excelMappingTemplates, excelPhysicalLayout, excelPreviewEdits, excelRowImages, excelRowWriter,
            excelSnapshotGroups, excelWorkbookFiles, excelWorkbookPreview);
    }
}
