package com.rsdp.service.system;

import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.DesignOrderItemMapper;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.storage.StorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * {@link ImageService} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
class ImageServiceTest {

    @Mock
    private ImageAssetsMapper imageAssetsMapper;

    @Mock
    private FloorPlanAnalysisMapper floorPlanAnalysisMapper;

    @Mock
    private StorageService storageService;

    @Mock
    private DataScopeHelper dataScopeHelper;

    @Mock
    private RskuSupplyMapper rskuSupplyMapper;

    @Mock
    private DesignOrderItemMapper designOrderItemMapper;

    @Mock
    private RspuMapper rspuMasterMapper;

    @InjectMocks
    private ImageService imageService;

    private MockedStatic<SecurityOperatorContext> securityContextMock;

    @BeforeEach
    void authenticate() {
        securityContextMock = Mockito.mockStatic(SecurityOperatorContext.class);
        securityContextMock.when(SecurityOperatorContext::isAuthenticated).thenReturn(true);
        securityContextMock.when(SecurityOperatorContext::currentUsername).thenReturn("designer-a");
    }

    @AfterEach
    void clearAuthentication() {
        if (securityContextMock != null) {
            securityContextMock.close();
        }
    }

    @Test
    void loadImageResource_shouldReturnLoadedImage() throws Exception {
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-TEST01");
        asset.setRspuId("RSPU-TEST01");
        asset.setStoragePath("images/IMG-TEST01.jpg");
        asset.setFormat("jpg");

        when(imageAssetsMapper.selectById("IMG-TEST01")).thenReturn(asset);
        when(dataScopeHelper.canAccessRspu("RSPU-TEST01")).thenReturn(true);
        when(storageService.get("images/IMG-TEST01.jpg"))
            .thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        ImageService.LoadedImage loaded = imageService.loadImageResource("IMG-TEST01");

        assertThat(loaded).isNotNull();
        assertThat(loaded.resource()).isNotNull();
        assertThat(loaded.contentType()).isEqualTo("image/jpeg");
    }

    @Test
    void loadImageResource_shouldDenyUnauthorizedUser() {
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-TEST01");
        asset.setRspuId("RSPU-TEST01");
        asset.setStoragePath("images/IMG-TEST01.jpg");
        asset.setFormat("jpg");

        when(imageAssetsMapper.selectById("IMG-TEST01")).thenReturn(asset);
        when(dataScopeHelper.canAccessRspu("RSPU-TEST01")).thenReturn(false);

        assertThatThrownBy(() -> imageService.loadImageResource("IMG-TEST01"))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("图片不存在");
    }

    @Test
    void loadImageResource_shouldThrowWhenNotFound() {
        when(imageAssetsMapper.selectById("IMG-NOTEXIST")).thenReturn(null);

        assertThatThrownBy(() -> imageService.loadImageResource("IMG-NOTEXIST"))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("图片不存在");
    }

    @Test
    void loadImageResource_shouldAllowAnonymousCmsImage() throws Exception {
        securityContextMock.when(SecurityOperatorContext::isAuthenticated).thenReturn(false);
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-CMS01");
        asset.setImageType("cms");
        asset.setStoragePath("cms/IMG-CMS01.png");
        asset.setFormat("png");

        when(imageAssetsMapper.selectById("IMG-CMS01")).thenReturn(asset);
        when(storageService.get("cms/IMG-CMS01.png"))
            .thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        ImageService.LoadedImage loaded = imageService.loadImageResource("IMG-CMS01");

        assertThat(loaded).isNotNull();
        assertThat(loaded.contentType()).isEqualTo("image/png");
    }

    @Test
    void loadImageResource_shouldAllowAnonymousActiveProductImage() throws Exception {
        securityContextMock.when(SecurityOperatorContext::isAuthenticated).thenReturn(false);
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-PUB01");
        asset.setRspuId("RSPU-PUB01");
        asset.setImageType("white_bg");
        asset.setStoragePath("images/IMG-PUB01.jpg");
        asset.setFormat("jpg");
        RspuMaster rspu = new RspuMaster();
        rspu.setStatus("active");

        when(imageAssetsMapper.selectById("IMG-PUB01")).thenReturn(asset);
        when(rspuMasterMapper.selectById("RSPU-PUB01")).thenReturn(rspu);
        when(storageService.get("images/IMG-PUB01.jpg"))
            .thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        ImageService.LoadedImage loaded = imageService.loadImageResource("IMG-PUB01");

        assertThat(loaded).isNotNull();
        assertThat(loaded.resource()).isNotNull();
    }

    @Test
    void loadImageResource_shouldDenyAnonymousInactiveProductImage() {
        securityContextMock.when(SecurityOperatorContext::isAuthenticated).thenReturn(false);
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-INACTIVE01");
        asset.setRspuId("RSPU-INACTIVE01");
        asset.setImageType("white_bg");
        asset.setStoragePath("images/IMG-INACTIVE01.jpg");
        RspuMaster rspu = new RspuMaster();
        rspu.setStatus("inactive");

        when(imageAssetsMapper.selectById("IMG-INACTIVE01")).thenReturn(asset);
        when(rspuMasterMapper.selectById("RSPU-INACTIVE01")).thenReturn(rspu);

        assertThatThrownBy(() -> imageService.loadImageResource("IMG-INACTIVE01"))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("图片不存在");
    }

    @Test
    void loadImageResource_shouldAllowOwnerFloorPlanImage() throws Exception {
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-FP01");
        asset.setImageType("floor_plan");
        asset.setStoragePath("images/IMG-FP01.jpg");
        asset.setFormat("jpg");

        when(imageAssetsMapper.selectById("IMG-FP01")).thenReturn(asset);
        when(floorPlanAnalysisMapper.selectCount(any())).thenReturn(1L);
        when(storageService.get("images/IMG-FP01.jpg"))
            .thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        ImageService.LoadedImage loaded = imageService.loadImageResource("IMG-FP01");

        assertThat(loaded).isNotNull();
        assertThat(loaded.contentType()).isEqualTo("image/jpeg");
    }

    @Test
    void loadImageResource_shouldAllowOwnerFloorPlanCadPreview() throws Exception {
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-FP-PREVIEW01");
        asset.setImageType("floor_plan_cad_preview");
        asset.setStoragePath("images/cad-preview/IMG-FP-PREVIEW01.png");
        asset.setFormat("png");

        when(imageAssetsMapper.selectById("IMG-FP-PREVIEW01")).thenReturn(asset);
        when(floorPlanAnalysisMapper.selectCount(any())).thenReturn(1L);
        when(storageService.get("images/cad-preview/IMG-FP-PREVIEW01.png"))
            .thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        ImageService.LoadedImage loaded = imageService.loadImageResource("IMG-FP-PREVIEW01");

        assertThat(loaded).isNotNull();
        assertThat(loaded.contentType()).isEqualTo("image/png");
    }

    @Test
    void loadImageResource_shouldDenyAnonymousFloorPlanCadPreview() {
        securityContextMock.when(SecurityOperatorContext::isAuthenticated).thenReturn(false);
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-FP-PREVIEW02");
        asset.setImageType("floor_plan_cad_preview");
        asset.setStoragePath("images/cad-preview/IMG-FP-PREVIEW02.png");
        asset.setFormat("png");

        when(imageAssetsMapper.selectById("IMG-FP-PREVIEW02")).thenReturn(asset);

        assertThatThrownBy(() -> imageService.loadImageResource("IMG-FP-PREVIEW02"))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("图片不存在");
    }

    @Test
    void loadImageResource_shouldDenyAnonymousFloorPlanImage() {
        securityContextMock.when(SecurityOperatorContext::isAuthenticated).thenReturn(false);
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-FP02");
        asset.setImageType("floor_plan");
        asset.setStoragePath("images/IMG-FP02.jpg");
        asset.setFormat("jpg");

        when(imageAssetsMapper.selectById("IMG-FP02")).thenReturn(asset);
        assertThatThrownBy(() -> imageService.loadImageResource("IMG-FP02"))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("图片不存在");
    }

    @Test
    void loadImageResource_shouldDenyNonOwnerFloorPlanImage() {
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-FP03");
        asset.setImageType("floor_plan");
        asset.setStoragePath("images/IMG-FP03.jpg");

        when(imageAssetsMapper.selectById("IMG-FP03")).thenReturn(asset);
        when(floorPlanAnalysisMapper.selectCount(any())).thenReturn(0L);

        assertThatThrownBy(() -> imageService.loadImageResource("IMG-FP03"))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("图片不存在");
    }

    @Test
    void loadImageResource_shouldAllowPlatformStaffFloorPlanImage() throws Exception {
        securityContextMock.when(SecurityOperatorContext::isPlatformStaff).thenReturn(true);
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-FP04");
        asset.setImageType("floor_plan");
        asset.setStoragePath("images/IMG-FP04.jpg");
        asset.setFormat("jpg");

        when(imageAssetsMapper.selectById("IMG-FP04")).thenReturn(asset);
        when(storageService.get("images/IMG-FP04.jpg"))
            .thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        ImageService.LoadedImage loaded = imageService.loadImageResource("IMG-FP04");

        assertThat(loaded.contentType()).isEqualTo("image/jpeg");
    }

    @Test
    void loadImageResourceForPublicFloorPlan_shouldAllowBoundPreview() throws Exception {
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-PUBLIC-PREVIEW");
        asset.setImageType("floor_plan_cad_preview");
        asset.setStoragePath("images/cad-preview/IMG-PUBLIC-PREVIEW.png");
        asset.setFormat("png");
        FloorPlanAnalysis analysis = new FloorPlanAnalysis();
        analysis.setAnalysisId("FPA-PUBLIC-1");
        analysis.setSource("public");
        analysis.setPreviewImageId("IMG-PUBLIC-PREVIEW");

        when(imageAssetsMapper.selectById("IMG-PUBLIC-PREVIEW")).thenReturn(asset);
        when(floorPlanAnalysisMapper.selectById("FPA-PUBLIC-1")).thenReturn(analysis);
        when(storageService.get("images/cad-preview/IMG-PUBLIC-PREVIEW.png"))
            .thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        ImageService.LoadedImage loaded = imageService.loadImageResourceForPublicFloorPlan(
            "IMG-PUBLIC-PREVIEW", "FPA-PUBLIC-1");

        assertThat(loaded.contentType()).isEqualTo("image/png");
    }

    @Test
    void loadImageResourceForPublicFloorPlan_shouldRejectImageFromAnotherAnalysis() {
        ImageAssets asset = new ImageAssets();
        asset.setImageId("IMG-OTHER");
        asset.setImageType("floor_plan");
        FloorPlanAnalysis analysis = new FloorPlanAnalysis();
        analysis.setAnalysisId("FPA-PUBLIC-1");
        analysis.setSource("public");
        analysis.setImageId("IMG-PUBLIC-1");

        when(imageAssetsMapper.selectById("IMG-OTHER")).thenReturn(asset);
        when(floorPlanAnalysisMapper.selectById("FPA-PUBLIC-1")).thenReturn(analysis);

        assertThatThrownBy(() -> imageService.loadImageResourceForPublicFloorPlan(
            "IMG-OTHER", "FPA-PUBLIC-1"))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("图片不存在");
    }

    @Test
    void resolveContentType_shouldReturnCorrectMimeType() {
        assertThat(imageService.resolveContentType("photo.jpg")).isEqualTo("image/jpeg");
        assertThat(imageService.resolveContentType("photo.jpeg")).isEqualTo("image/jpeg");
        assertThat(imageService.resolveContentType("photo.png")).isEqualTo("image/png");
        assertThat(imageService.resolveContentType("photo.webp")).isEqualTo("image/webp");
        assertThat(imageService.resolveContentType("photo.gif")).isEqualTo("image/gif");
        assertThat(imageService.resolveContentType("photo.bmp")).isEqualTo("image/bmp");
        assertThat(imageService.resolveContentType("file.txt")).isEqualTo("application/octet-stream");
    }
}
