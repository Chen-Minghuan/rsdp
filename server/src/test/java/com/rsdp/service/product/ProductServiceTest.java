package com.rsdp.service.product;

import com.rsdp.service.dictionary.DictResolverService;
import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.DictUnresolvedService;
import com.rsdp.service.dictionary.SixDimSelectionService;
import com.rsdp.service.identity.UserFactoryService;
import com.rsdp.service.system.AuditLogService;
import com.rsdp.service.task.AsyncTaskProcessor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.OfficeProductIntakeRequest;
import com.rsdp.dto.response.RspuVariantResponse;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.ImageUploadValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * {@link ProductService} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

    @Mock
    private com.rsdp.mapper.SysUserMapper sysUserMapper;

    @Mock
    private RspuMapper rspuMapper;

    @Mock
    private AsyncTaskMapper asyncTaskMapper;

    @Mock
    private ImageAssetsMapper imageAssetsMapper;

    @Mock
    private AsyncTaskProcessor asyncTaskProcessor;

    @Mock
    private StorageService storageService;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private DictService dictService;

    @Mock
    private RspuCodeService rspuCodeService;

    @Mock
    private RspuVariantService rspuVariantService;

    @Mock
    private RskuService rskuService;

    @Mock
    private UserFactoryService userFactoryService;

    @Mock
    private ProductSubjectCropService subjectCropService;

    @Mock
    private com.rsdp.security.datascope.DataScopeHelper dataScopeHelper;

    @Mock
    private DictUnresolvedService dictUnresolvedService;

    private final ImageUploadValidator imageUploadValidator = new ImageUploadValidator();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private com.rsdp.service.product.RspuAssociationHelper associationHelper;

    @InjectMocks
    private ProductService productService;

    @BeforeEach
    void setUp() throws Exception {
        setField("maxFileSize", "20MB");
        setField("imageUploadValidator", imageUploadValidator);
        setField("objectMapper", objectMapper);
        setField("storageService", storageService);
        setField("auditLogService", auditLogService);
        setField("dictService", dictService);
        setField("rspuCodeService", rspuCodeService);
    }

    private void setField(String name, Object value) throws Exception {
        Field field = ProductService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(productService, value);
    }

    @Test
    void createsReviewedOfficeProductWithoutASalePrice() throws IOException {
        authenticateWithRoles("admin", "ADMIN");
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(dictService.listByType("factory_level")).thenReturn(List.of(createDict("factory_level", "L1", "一级")));
        var sourceVariant = new OfficeProductIntakeRequest.Variant(UUID.randomUUID(), "标准款",
            new OfficeProductIntakeRequest.Dimensions(new BigDecimal("1200"), new BigDecimal("600"), null, "mm"),
            null, null, null);
        var source = new OfficeProductIntakeRequest.Product(UUID.randomUUID(), 1, "办公桌", "DT", "A001", "D1",
            List.of(sourceVariant), List.of());
        var variant = new RspuVariantResponse();
        variant.setVariantId("PUBLIC-V1");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variant);

        var reviewed = productService.publishOfficeProduct(source, List.of(), null, Map.of(), Map.of(),
            "L1", new ProductService.ReviewedOfficeEntry("WS-1", UUID.randomUUID(), "U1", "录入人"));

        var saved = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper).insert(saved.capture());
        assertThat(saved.getValue().getRetailPrice()).isNull();
        assertThat(saved.getValue().getRspuId()).isEqualTo(reviewed.rspuId());
        assertThat(reviewed.variants()).containsEntry(sourceVariant.id(), "PUBLIC-V1");
    }

    private List<CategoryDict> categoryDicts() {
        return List.of(
            createDict("category", "FS", "座椅"),
            createDict("category", "DT", "桌子")
        );
    }

    private CategoryDict createDict(String dictType, String dictCode, String dictName) {
        CategoryDict dict = new CategoryDict();
        dict.setDictType(dictType);
        dict.setDictCode(dictCode);
        dict.setDictName(dictName);
        return dict;
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateWithRoles(String username, String... roles) {
        SecurityContextHolder.clearContext();
        var user = User.withUsername(username).password("").roles(roles).build();
        var auth = new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private ImageAssets duplicateImageAsset() {
        ImageAssets dup = new ImageAssets();
        dup.setImageId("IMG-DUP");
        dup.setRspuId("RSPU-DUP");
        return dup;
    }

    private RspuMaster duplicateRspu() {
        RspuMaster dupRspu = new RspuMaster();
        dupRspu.setRspuId("RSPU-DUP");
        dupRspu.setProductName("扶摇沙发");
        dupRspu.setRspuCode("FS-WJ-001-M");
        return dupRspu;
    }

    @Test
    void createEntryFromStream_shouldDeleteFileWhenTransactionRollsBack() throws Exception {
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(storageService.store(any(ByteArrayInputStream.class), anyString(), anyLong(), anyString()))
            .thenReturn("images/IMG-STREAM.jpg");

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            productService.createEntryFromStream(
                new ByteArrayInputStream("fake-image".getBytes()), "chair.jpg", 100, null, null, "pdf-user"
            );

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).isNotEmpty();
            for (TransactionSynchronization sync : syncs) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }

            verify(storageService).delete("images/IMG-STREAM.jpg");
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    @Test
    void createEntryFromStream_shouldNotDeleteFileWhenTransactionCommits() throws Exception {
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(storageService.store(any(ByteArrayInputStream.class), anyString(), anyLong(), anyString()))
            .thenReturn("images/IMG-STREAM.jpg");

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            productService.createEntryFromStream(
                new ByteArrayInputStream("fake-image".getBytes()), "chair.jpg", 100, null, null, "pdf-user"
            );

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            for (TransactionSynchronization sync : syncs) {
                sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
            }

            verify(storageService, never()).delete(anyString());
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    @Test
    void createFactoryEntry_shouldCreateRspuAndDefaultVariant() throws Exception {
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-001");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);

        var request = factoryRequest();
        request.setCategoryCode("FS");
        request.setPositioningLabel("mc");
        request.setProductLevel("a");
        request.setVariantDisplayName("标准版");
        request.setVariantMaterialCode("WO");

        Map<String, Object> result = productService.createFactoryEntry(request, null);

        assertThat(result).containsKeys("rspuId", "variantId", "imageIds", "message");
        assertThat(result.get("variantId")).isEqualTo("VAR-001");
        assertThat(result.get("imageIds")).asList().isEmpty();

        ArgumentCaptor<RspuMaster> rspuCaptor = ArgumentCaptor.forClass(RspuMaster.class);
        verify(rspuMapper, times(1)).insert(rspuCaptor.capture());
        assertThat(rspuCaptor.getValue().getStatus()).isEqualTo("active");
        assertThat(rspuCaptor.getValue().getCategoryCode()).isEqualTo("FS");
        assertThat(rspuCaptor.getValue().getPositioningLabel()).isEqualTo("MC");
        assertThat(rspuCaptor.getValue().getProductLevel()).isEqualTo("A");

        verify(rspuCodeService, times(1)).tryAssignCode(anyString(), eq("FS"), eq("MC"));
        // 录入场景必须走 createVariantForEntry（跳过数据权限校验），禁止走 createVariant
        verify(rspuVariantService, times(1)).createVariantForEntry(anyString(), any());
        verify(rspuVariantService, never()).createVariant(anyString(), any());
        verify(auditLogService, times(1)).logCreate(eq("rspu_master"), anyString(), any(), any());
    }

    @Test
    void createFactoryEntry_normalizesAndDeduplicatesScenes() throws Exception {
        // 2.6：工厂录入补写 rspu_style（is_primary=true）与 rspu_scene，供列表风格/场景筛选命中
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(dictService.listByType("style")).thenReturn(List.of(createDict("style", "MC", "中古风")));
        when(dictService.listByType("scene")).thenReturn(List.of(
            createDict("scene", "LIVING", "客厅"),
            createDict("scene", "BEDROOM", "卧室")
        ));
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-S01");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);

        var request = factoryRequest();
        request.setCategoryCode("FS");
        request.setPositioningLabel("mc");
        request.setProductLevel("A");
        request.setVariantDisplayName("标准版");
        request.setVariantMaterialCode("WO");
        // 场景码大小写混合 + 重复值：归一后去重，只插 LIVING/BEDROOM 两条
        request.setSceneTags(List.of("living", "BEDROOM", "LIVING"));

        Map<String, Object> result = productService.createFactoryEntry(request, null);

        assertThat(result.get("message")).isEqualTo("工厂产品录入成功");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RspuStyle>> styleCaptor = ArgumentCaptor.forClass(List.class);
        verify(associationHelper).replaceStyles(anyString(), styleCaptor.capture(), any(), eq(true));
        RspuStyle style = styleCaptor.getValue().get(0);
        assertThat(style.getStyleCode()).isEqualTo("MC");
        assertThat(style.getDictType()).isEqualTo("style");
        assertThat(style.getIsPrimary()).isTrue();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RspuScene>> sceneCaptor = ArgumentCaptor.forClass(List.class);
        verify(associationHelper).replaceScenes(anyString(), sceneCaptor.capture(), any(), eq(true));
        assertThat(sceneCaptor.getValue())
            .extracting(RspuScene::getSceneCode)
            .containsExactly("LIVING", "BEDROOM");
        assertThat(sceneCaptor.getValue())
            .allMatch(s -> "scene".equals(s.getDictType()));
    }

    @Test
    void createFactoryEntry_invalidSceneTag_shouldSkipAndStillSucceed() throws Exception {
        // 2.6：非法 scene 值跳过（不写 rspu_scene，避免复合外键违例），不影响建档；
        // 2.7：未命中值同步采集 dict_unresolved_value 待治理
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(dictService.listByType("style")).thenReturn(List.of(createDict("style", "MC", "中古风")));
        when(dictService.listByType("scene")).thenReturn(List.of(createDict("scene", "LIVING", "客厅")));
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-S02");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);

        var request = factoryRequest();
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("标准版");
        request.setVariantMaterialCode("WO");
        request.setSceneTags(List.of("LIVING", "NOT_A_SCENE", ""));

        Map<String, Object> result = productService.createFactoryEntry(request, null);

        assertThat(result.get("message")).isEqualTo("工厂产品录入成功");
        verify(rspuMapper, times(1)).insert(any(RspuMaster.class));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RspuScene>> sceneCaptor = ArgumentCaptor.forClass(List.class);
        verify(associationHelper).replaceScenes(anyString(), sceneCaptor.capture(), any(), eq(true));
        assertThat(sceneCaptor.getValue().get(0).getSceneCode()).isEqualTo("LIVING");
        // 2.7：未归一场景值采集待治理（空串由 record 内部忽略，但服务层会调用；此处断言非空值被采集）
        verify(dictUnresolvedService).record(eq("scene"), eq("NOT_A_SCENE"), isNull(), any());
    }

    @Test
    void createFactoryEntry_gradePositioningLabel_shouldSkipStyleAssociation() throws Exception {
        // 2.6：办公家具职级码（grade 字典，如 EX）不写 rspu_style——与既有三条链路
        // （Excel 导入 / Excel AI 导入 / AI 识别回填）只写 style 字典码的口径一致
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(dictService.listByType("style")).thenReturn(List.of(createDict("style", "MC", "中古风")));
        when(dictService.listByType("grade")).thenReturn(List.of(createDict("grade", "EX", "总裁级")));
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-S03");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);

        var request = factoryRequest();
        request.setCategoryCode("FS");
        request.setPositioningLabel("EX");
        request.setProductLevel("A");
        request.setVariantDisplayName("总裁桌");
        request.setVariantMaterialCode("WO");

        Map<String, Object> result = productService.createFactoryEntry(request, null);

        assertThat(result.get("message")).isEqualTo("工厂产品录入成功");
        verify(rspuMapper, times(1)).insert(any(RspuMaster.class));
        verify(associationHelper, never()).replaceStyles(anyString(), any(), any(), eq(true));
        // 未写入任何关联时不重复记审计（rspu_master 的 logCreate 快照已含原始值）
        verify(auditLogService, never()).logUpdate(eq("rspu_style"), anyString(), any(), any(), any());
        verify(auditLogService, never()).logUpdate(eq("rspu_scene"), anyString(), any(), any(), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"PD,A,单片直立,C,片间铰链", "DK,C,无明显侧件,D,板式落地侧板"})
    void factoryEntryReportsWarningsInSuccessfulResults(
            String category, String dim, String first, String otherDim, String second) throws Exception {
        var selection = new SixDimSelectionService(new DictResolverService(dictService, objectMapper), null, objectMapper);
        org.springframework.test.util.ReflectionTestUtils.setField(productService, "sixDimSelectionService", selection);
        when(dictService.listByType("category")).thenReturn(List.of(createDict("category", category, "测试品类")));
        for (var term : Map.of(dim, first, otherDim, second).entrySet()) {
            String type = "six_dim_" + term.getKey();
            var item = createDict(type, category + "-" + term.getValue(), term.getValue());
            item.setParentCode(category);
            when(dictService.listByType(type)).thenReturn(List.of(item));
        }
        when(userFactoryService.getFactoryCodesByUsername(anyString())).thenReturn(List.of("A004"));
        var variant = new com.rsdp.dto.response.RspuVariantResponse();
        variant.setVariantId("VAR-PD");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variant);
        when(rskuService.createRsku(any())).thenReturn("RSKU-PD");
        var factory = new com.rsdp.dto.request.FactoryProductEntryRequest();
        factory.setCategoryCode(category);
        factory.setProductLevel("A");
        factory.setPositioningLabel("TBD");
        factory.setFactoryCode("A004");
        factory.setFactoryPrice(java.math.BigDecimal.TEN);
        factory.setSixDimTags(Map.of(dim, first, otherDim, second));
        var factoryResult = productService.createFactoryEntry(factory, null);
        assertThat(factoryResult.get("sixDimWarning")).asString().contains(first, second);
        assertThat(factoryResult)
            .containsEntry("rskuId","RSKU-PD");
    }

    @Test
    void createFactoryEntry_shouldWriteStyleAndSceneAssociations() throws Exception {
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(dictService.listByType("style")).thenReturn(List.of(createDict("style", "MC", "中古风")));
        when(dictService.listByType("scene")).thenReturn(List.of(createDict("scene", "OFFICE", "办公室")));
        when(userFactoryService.getFactoryCodesByUsername(anyString())).thenReturn(List.of("A004"));
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-S04");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);
        when(rskuService.createRsku(any())).thenReturn("RSKU-S04");

        com.rsdp.dto.request.FactoryProductEntryRequest request = new com.rsdp.dto.request.FactoryProductEntryRequest();
        request.setFactoryCode("A004");
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("工厂标准版");
        request.setVariantMaterialCode("WO");
        request.setFactoryPrice(new java.math.BigDecimal("999.00"));
        request.setSceneTags(List.of("OFFICE"));

        Map<String, Object> result = productService.createFactoryEntry(request, null);

        assertThat(result.get("message")).isEqualTo("工厂产品录入成功");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RspuStyle>> styleCaptor = ArgumentCaptor.forClass(List.class);
        verify(associationHelper).replaceStyles(anyString(), styleCaptor.capture(), any(), eq(true));
        assertThat(styleCaptor.getValue().get(0).getStyleCode()).isEqualTo("MC");
        assertThat(styleCaptor.getValue().get(0).getIsPrimary()).isTrue();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RspuScene>> sceneCaptor = ArgumentCaptor.forClass(List.class);
        verify(associationHelper).replaceScenes(anyString(), sceneCaptor.capture(), any(), eq(true));
        assertThat(sceneCaptor.getValue().get(0).getSceneCode()).isEqualTo("OFFICE");
    }

    @Test
    void createFactoryEntry_shouldRejectWhenFactoryPriceNotPositive() {
        // 2.9：工厂录入的 0 价/负价由 RskuService.createRsku 服务层兜底拒绝并向上抛出
        //（入口侧 DTO 另有 @Positive 前置校验）
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(userFactoryService.getFactoryCodesByUsername(anyString())).thenReturn(List.of("A004"));
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-S05");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);
        when(rskuService.createRsku(any())).thenThrow(new BusinessException("出厂价必须大于 0"));

        com.rsdp.dto.request.FactoryProductEntryRequest request = new com.rsdp.dto.request.FactoryProductEntryRequest();
        request.setFactoryCode("A004");
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("工厂标准版");
        request.setVariantMaterialCode("WO");
        request.setFactoryPrice(java.math.BigDecimal.ZERO);

        assertThatThrownBy(() -> productService.createFactoryEntry(request, null))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("出厂价必须大于 0");
    }

    @Test
    void createFactoryEntry_withImages_shouldStoreImages() throws Exception {
        MockMultipartFile image = new MockMultipartFile(
            "image", "chair.jpg", "image/jpeg", "fake-image".getBytes()
        );
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(storageService.store(any(ByteArrayInputStream.class), anyString(), anyLong(), anyString())).thenReturn("images/IMG-FACTORY.jpg");
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-002");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);

        var request = factoryRequest();
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("标准版");
        request.setVariantMaterialCode("WO");

        Map<String, Object> result = productService.createFactoryEntry(request, List.of(image));

        assertThat(result.get("imageIds")).asList().hasSize(1);
        ArgumentCaptor<ImageAssets> imageCaptor = ArgumentCaptor.forClass(ImageAssets.class);
        verify(imageAssetsMapper, times(1)).insert(imageCaptor.capture());
        assertThat(imageCaptor.getValue().getPrimary()).isTrue();
        assertThat(imageCaptor.getValue().getImageType()).isEqualTo("white_bg");
        assertThat(imageCaptor.getValue().getVariantId()).isEqualTo("VAR-002");
        // 2.5：工厂录入图片写入 content_hash（图片字节的 SHA-256）
        assertThat(imageCaptor.getValue().getContentHash())
            .isEqualTo(ContentHashes.sha256Hex("fake-image".getBytes()));
        // 主图裁剪不在录入事务内同步调用 AI（无活动事务时直接走异步入口）
        verify(subjectCropService, never()).cropAndReplacePrimary(any(), any(), any(), any(), any());
        verify(subjectCropService, times(1)).cropAndReplacePrimaryAsync(any(), any(), any(), any(), any());
    }

    @Test
    void createFactoryEntry_duplicateImage_shouldReject() throws Exception {
        // 2.5 查重拦截（平台员工 ADMIN 视角）：同 hash 图片已在库时拒绝，文案带产品定位信息
        authenticateWithRoles("admin", "ADMIN");
        MockMultipartFile image = new MockMultipartFile(
            "image", "sofa.jpg", "image/jpeg", "fake-image".getBytes()
        );
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-DUP");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);
        when(imageAssetsMapper.selectByContentHash(anyString())).thenReturn(duplicateImageAsset());
        when(rspuMapper.selectById("RSPU-DUP")).thenReturn(duplicateRspu());

        var request = factoryRequest();
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("标准版");
        request.setVariantMaterialCode("WO");

        assertThatThrownBy(() -> productService.createFactoryEntry(request, List.of(image)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("已录入过")
            .hasMessageContaining("扶摇沙发")
            .hasMessageContaining("FS-WJ-001-M")
            .hasMessageContaining("暂不支持强制跳过");
        // 拦截在图片存储与登记之前（RSPU/变体在同事务内会随异常回滚）
        verify(storageService, never()).store(any(ByteArrayInputStream.class), anyString(), anyLong(), anyString());
        verify(imageAssetsMapper, never()).insert(any(ImageAssets.class));
    }

    @Test
    void createFactoryEntry_duplicateImage_forFactoryAdmin_shouldMaskDuplicateInfo() throws Exception {
        // 2.5 查重拦截（非平台员工 FACTORY_ADMIN 视角）：报错脱敏，不含已有产品品名/编码
        authenticateWithRoles("factory", "FACTORY_ADMIN");
        MockMultipartFile image = new MockMultipartFile(
            "image", "sofa.jpg", "image/jpeg", "fake-image".getBytes()
        );
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(userFactoryService.getFactoryCodesByUsername(anyString())).thenReturn(List.of("A004"));
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-FDUP");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);
        when(imageAssetsMapper.selectByContentHash(anyString())).thenReturn(duplicateImageAsset());

        com.rsdp.dto.request.FactoryProductEntryRequest request = new com.rsdp.dto.request.FactoryProductEntryRequest();
        request.setFactoryCode("A004");
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("工厂标准版");
        request.setVariantMaterialCode("WO");
        request.setFactoryPrice(new java.math.BigDecimal("999.00"));

        assertThatThrownBy(() -> productService.createFactoryEntry(request, List.of(image)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("已录入过系统")
            .hasMessageContaining("请勿重复录入")
            .hasMessageNotContaining("扶摇沙发")
            .hasMessageNotContaining("FS-WJ-001-M")
            .hasMessageNotContaining("RSPU-DUP");
        // 脱敏分支不查询已有产品主档
        verify(rspuMapper, never()).selectById(anyString());
        verify(storageService, never()).store(any(ByteArrayInputStream.class), anyString(), anyLong(), anyString());
        verify(imageAssetsMapper, never()).insert(any(ImageAssets.class));
    }

    @Test
    void createFactoryEntry_sameImageTwiceInRequest_shouldRegisterOnce() throws Exception {
        // 2.5 边界：同一请求内多图相同（用户重复选同一张图）——保留首次出现的图，静默跳过重登记，不拦截整单
        MockMultipartFile first = new MockMultipartFile(
            "image", "chair.jpg", "image/jpeg", "fake-image".getBytes()
        );
        MockMultipartFile sameAgain = new MockMultipartFile(
            "image", "chair-copy.jpg", "image/jpeg", "fake-image".getBytes()
        );
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(storageService.store(any(ByteArrayInputStream.class), anyString(), anyLong(), anyString())).thenReturn("images/IMG-FACTORY.jpg");
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-005");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);

        var request = factoryRequest();
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("标准版");
        request.setVariantMaterialCode("WO");

        Map<String, Object> result = productService.createFactoryEntry(request, List.of(first, sameAgain));

        // 只登记一张（首图为主图），重复图不触发查重也不入库
        assertThat(result.get("imageIds")).asList().hasSize(1);
        verify(imageAssetsMapper, times(1)).insert(any(ImageAssets.class));
        verify(storageService, times(1)).store(any(ByteArrayInputStream.class), anyString(), anyLong(), anyString());
        verify(imageAssetsMapper, times(1)).selectByContentHash(anyString());
    }

    @Test
    void createFactoryEntry_withImages_shouldDispatchCropAfterCommit() throws Exception {
        MockMultipartFile image = new MockMultipartFile(
            "image", "chair.jpg", "image/jpeg", "fake-image".getBytes()
        );
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(storageService.store(any(ByteArrayInputStream.class), anyString(), anyLong(), anyString())).thenReturn("images/IMG-FACTORY.jpg");
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-003");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);

        var request = factoryRequest();
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("标准版");
        request.setVariantMaterialCode("WO");

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            Map<String, Object> result = productService.createFactoryEntry(request, List.of(image));
            String imageId = ((List<String>) result.get("imageIds")).get(0);

            // 事务提交前：不同步调裁剪，也不投递异步任务
            verify(subjectCropService, never()).cropAndReplacePrimary(any(), any(), any(), any(), any());
            verify(subjectCropService, never()).cropAndReplacePrimaryAsync(any(), any(), any(), any(), any());

            // 模拟事务提交：afterCommit 回调投递异步裁剪任务
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).isNotEmpty();
            for (TransactionSynchronization sync : syncs) {
                sync.afterCommit();
            }

            verify(subjectCropService, times(1)).cropAndReplacePrimaryAsync(
                any(byte[].class), anyString(), eq("VAR-003"), eq(imageId), eq("images/IMG-FACTORY.jpg"));
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    @Test
    void createFactoryEntry_withImages_shouldNotDispatchCropWhenRolledBack() throws Exception {
        MockMultipartFile image = new MockMultipartFile(
            "image", "chair.jpg", "image/jpeg", "fake-image".getBytes()
        );
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(storageService.store(any(ByteArrayInputStream.class), anyString(), anyLong(), anyString())).thenReturn("images/IMG-FACTORY.jpg");
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-004");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);

        var request = factoryRequest();
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("标准版");
        request.setVariantMaterialCode("WO");

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            productService.createFactoryEntry(request, List.of(image));

            // 模拟事务回滚：afterCompletion(STATUS_ROLLED_BACK) 不触发 afterCommit，裁剪不会执行
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            for (TransactionSynchronization sync : syncs) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }

            verify(subjectCropService, never()).cropAndReplacePrimary(any(), any(), any(), any(), any());
            verify(subjectCropService, never()).cropAndReplacePrimaryAsync(any(), any(), any(), any(), any());
            // 回滚清理仍覆盖原始图键
            verify(storageService).delete("images/IMG-FACTORY.jpg");
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    @Test
    void createFactoryEntry_shouldRejectInvalidCategory() {
        when(dictService.listByType("category")).thenReturn(categoryDicts());

        var request = factoryRequest();
        request.setCategoryCode("XX");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("标准版");
        request.setVariantMaterialCode("WO");

        assertThatThrownBy(() -> productService.createFactoryEntry(request, null))
            .isInstanceOf(BusinessException.class);
        verify(rspuMapper, never()).insert(any(RspuMaster.class));
    }

    @Test
    void createFactoryEntry_assignCodeSucceeds_shouldReturnRspuCode() throws Exception {
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(rspuCodeService.tryAssignCode(anyString(), eq("FS"), eq("MC"))).thenReturn("FS-MC-0001");
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-004");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);

        var request = factoryRequest();
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("标准版");
        request.setVariantMaterialCode("WO");
        request.setSizeCode("m");

        Map<String, Object> result = productService.createFactoryEntry(request, null);

        assertThat(result.get("rspuCode")).isEqualTo("FS-MC-0001");
    }

    @Test
    void createFactoryEntry_assignCodeFails_shouldSucceedAndReturnNullRspuCode() throws Exception {
        // 工厂录入发号失败：录入照常成功、响应含 rspuCode=null
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(userFactoryService.getFactoryCodesByUsername(anyString())).thenReturn(List.of("A004"));
        when(rspuCodeService.tryAssignCode(anyString(), anyString(), anyString())).thenReturn(null);
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-F02");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);
        when(rskuService.createRsku(any())).thenReturn("RSKU-F02");

        com.rsdp.dto.request.FactoryProductEntryRequest request = new com.rsdp.dto.request.FactoryProductEntryRequest();
        request.setFactoryCode("A004");
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("工厂标准版");
        request.setVariantMaterialCode("WO");
        request.setFactoryPrice(new java.math.BigDecimal("999.00"));

        Map<String, Object> result = productService.createFactoryEntry(request, null);

        assertThat(result).containsKey("rspuCode");
        assertThat(result.get("rspuCode")).isNull();
        assertThat(result.get("message")).isEqualTo("工厂产品录入成功");
        verify(rspuMapper, times(1)).insert(any(RspuMaster.class));
        verify(rskuService, times(1)).createRsku(any());
    }

    @Test
    void createFactoryEntry_shouldUseCreateVariantForEntry() throws Exception {
        when(dictService.listByType("category")).thenReturn(categoryDicts());
        when(userFactoryService.getFactoryCodesByUsername(anyString())).thenReturn(List.of("A004"));
        com.rsdp.dto.response.RspuVariantResponse variantResponse = new com.rsdp.dto.response.RspuVariantResponse();
        variantResponse.setVariantId("VAR-F01");
        when(rspuVariantService.createVariantForEntry(anyString(), any())).thenReturn(variantResponse);
        when(rskuService.createRsku(any())).thenReturn("RSKU-F01");

        com.rsdp.dto.request.FactoryProductEntryRequest request = new com.rsdp.dto.request.FactoryProductEntryRequest();
        request.setFactoryCode("A004");
        request.setCategoryCode("FS");
        request.setPositioningLabel("MC");
        request.setProductLevel("A");
        request.setVariantDisplayName("工厂标准版");
        request.setVariantMaterialCode("WO");
        request.setFactoryPrice(new java.math.BigDecimal("1234.56"));

        Map<String, Object> result = productService.createFactoryEntry(request, null);

        assertThat(result).containsKeys("rspuId", "variantId", "rskuId", "imageIds", "message");
        assertThat(result.get("variantId")).isEqualTo("VAR-F01");
        assertThat(result.get("rskuId")).isEqualTo("RSKU-F01");

        // 录入场景必须走 createVariantForEntry（跳过数据权限校验），禁止走 createVariant
        verify(rspuVariantService, times(1)).createVariantForEntry(anyString(), any());
        verify(rspuVariantService, never()).createVariant(anyString(), any());
        verify(rspuMapper, times(1)).insert(any(RspuMaster.class));
        verify(rskuService, times(1)).createRsku(any());
    }

    @Test
    void reRecognize_shouldPreserveSalesStatusAndCreateTask() {
        authenticateWithRoles("admin", "ADMIN");
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-1");
        rspu.setStatus("active");
        when(rspuMapper.selectForUpdate("RSPU-1")).thenReturn(rspu);

        ImageAssets primary = new ImageAssets();
        primary.setImageId("IMG-1");
        primary.setRspuId("RSPU-1");
        primary.setPrimary(true);
        primary.setStoragePath("images/IMG-1.jpg");
        when(imageAssetsMapper.selectOne(any())).thenReturn(primary);
        when(asyncTaskMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> result = productService.reRecognize("RSPU-1");

        assertThat(result).containsKeys("taskId", "message");

        verify(rspuMapper, never()).updateById(any(RspuMaster.class));
        assertThat(rspu.getStatus()).isEqualTo("active");

        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper).insert(taskCaptor.capture());
        AsyncTask task = taskCaptor.getValue();
        assertThat(task.getTaskType()).isEqualTo("product_entry");
        assertThat(task.getStatus()).isEqualTo("pending");
        assertThat(task.getInputData()).contains("\"rspuId\":\"RSPU-1\"")
            .contains("\"imageId\":\"IMG-1\"");

        verify(dataScopeHelper).assertCanManageRspu(rspu);
        verify(asyncTaskProcessor).processProductEntry(anyString(), eq("RSPU-1"), eq("IMG-1"), eq("images/IMG-1.jpg"));
    }

    @Test
    void reRecognize_shouldRejectWhenNoPrimaryImage() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-1");
        rspu.setStatus("processing");
        when(rspuMapper.selectForUpdate("RSPU-1")).thenReturn(rspu);
        when(imageAssetsMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> productService.reRecognize("RSPU-1"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("产品没有主图，无法重新识别");
        verify(asyncTaskMapper, never()).insert(any(AsyncTask.class));
        verify(rspuMapper, never()).updateById(any(RspuMaster.class));
    }

    @Test
    void reRecognize_shouldRejectWhenInflightTaskExists() {
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-1");
        rspu.setStatus("processing");
        when(rspuMapper.selectForUpdate("RSPU-1")).thenReturn(rspu);

        ImageAssets primary = new ImageAssets();
        primary.setImageId("IMG-1");
        primary.setRspuId("RSPU-1");
        primary.setPrimary(true);
        primary.setStoragePath("images/IMG-1.jpg");
        when(imageAssetsMapper.selectOne(any())).thenReturn(primary);

        AsyncTask inflight = new AsyncTask();
        inflight.setTaskId("TASK-RUNNING");
        inflight.setTaskType("product_entry");
        inflight.setStatus("processing");
        inflight.setInputData("{\"rspuId\":\"RSPU-1\",\"imageId\":\"IMG-1\"}");
        when(asyncTaskMapper.selectList(any())).thenReturn(List.of(inflight));

        assertThatThrownBy(() -> productService.reRecognize("RSPU-1"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("已有识别任务在执行中");
        verify(asyncTaskMapper, never()).insert(any(AsyncTask.class));
        verify(rspuMapper, never()).updateById(any(RspuMaster.class));
    }

    @Test
    void reRecognize_shouldRejectWhenFactoryCannotAccessRspu() {
        // 非本厂可信录入产品：维护权校验拒绝
        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId("RSPU-1");
        when(rspuMapper.selectForUpdate("RSPU-1")).thenReturn(rspu);
        doThrow(new BusinessException("只能维护本厂录入的产品: RSPU-1"))
            .when(dataScopeHelper).assertCanManageRspu(rspu);

        assertThatThrownBy(() -> productService.reRecognize("RSPU-1"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("只能维护本厂录入的产品");
        verify(asyncTaskMapper, never()).insert(any(AsyncTask.class));
    }

    @Test
    void reRecognize_shouldRejectWhenRspuNotFound() {
        when(rspuMapper.selectForUpdate("RSPU-X")).thenReturn(null);

        assertThatThrownBy(() -> productService.reRecognize("RSPU-X"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("产品不存在");
    }

    private com.rsdp.dto.request.FactoryProductEntryRequest factoryRequest() {
        when(userFactoryService.getFactoryCodesByUsername(anyString())).thenReturn(List.of("A004"));
        var request = new com.rsdp.dto.request.FactoryProductEntryRequest();
        request.setFactoryCode("A004");
        request.setFactoryPrice(java.math.BigDecimal.TEN);
        return request;
    }
}
