package com.rsdp.service.floorplan;

import com.rsdp.service.system.AuditLogService;

import static com.rsdp.service.floorplan.FloorPlanService.PUBLIC_OPERATOR;

import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.ImageAssets;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.floorplan.parser.dto.CadParseResult;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import javax.imageio.ImageIO;

@Slf4j
@Component
@RequiredArgsConstructor
final class FloorPlanStorage {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final StorageService storageService;
    private final AuditLogService auditLogService;
    private final FloorPlanTaskDispatch floorPlanTaskDispatch;

    void storeCadPreview(String analysisId, byte[] previewBytes, CadParseResult.Preview preview) {
        if (previewBytes == null || previewBytes.length == 0 || preview == null) {
            log.warn("CAD 规范预览为空，跳过存储，analysisId={}", analysisId);
            return;
        }
        FloorPlanAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        String imageId = storeCadPreviewImage(analysis, previewBytes, preview);
        if (imageId != null) {
            analysis.setPreviewImageId(imageId);
            analysis.setUpdatedAt(LocalDateTime.now());
            analysisMapper.updateById(analysis);
        }
    }

    /**
     * 存储 CAD 规范预览到 image_assets 并返回图片 ID（V20：预览二进制只落 image_assets，
     * Revision 仅保存 preview_image_id 引用；本方法不更新任何分析/Revision 列）。
     *
     * @param analysis     分析记录（取 createdBy 归属）
     * @param previewBytes PNG 字节；为空返回 null
     * @param preview      预览元数据
     * @return 图片 ID；无预览返回 null
     */
    String storeCadPreviewImage(FloorPlanAnalysis analysis, byte[] previewBytes,
                                        CadParseResult.Preview preview) {
        if (previewBytes == null || previewBytes.length == 0 || preview == null) {
            log.warn("CAD 规范预览为空，跳过存储，analysisId={}", analysis.getAnalysisId());
            return null;
        }
        String imageId = IdGenerator.imageId();
        String objectKey = "images/cad-preview/" + imageId + ".png";
        String storagePath;
        try {
            storagePath = storageService.store(new ByteArrayInputStream(previewBytes), objectKey,
                previewBytes.length, "image/png");
        } catch (IOException e) {
            log.error("CAD 规范预览存储失败，analysisId={}", analysis.getAnalysisId(), e);
            throw new BusinessException("CAD 规范预览存储失败");
        }
        floorPlanTaskDispatch.registerStorageRollbackCleanup(storagePath);

        LocalDateTime now = LocalDateTime.now();
        ImageAssets asset = new ImageAssets();
        asset.setImageId(imageId);
        asset.setImageType("floor_plan_cad_preview");
        asset.setStoragePath(storagePath);
        asset.setFileSize((long) previewBytes.length);
        asset.setWidth(preview.getWidth());
        asset.setHeight(preview.getHeight());
        asset.setFormat("png");
        asset.setPrimary(false);
        asset.setAiProcessed(false);
        asset.setUploadedBy(analysis.getCreatedBy());
        asset.setCreatedAt(now);
        imageAssetsMapper.insert(asset);
        auditLogService.logCreate("image_assets", imageId, asset,
            StringUtils.hasText(analysis.getCreatedBy()) ? analysis.getCreatedBy() : PUBLIC_OPERATOR);
        log.info("CAD 规范预览已存储，analysisId={}，imageId={}，size={} bytes",
            analysis.getAnalysisId(), imageId, previewBytes.length);
        return imageId;
    }

    /**
     * 读取上传文件字节；读取失败抛 400 中文提示。
     *
     * @param file 上传文件
     * @return 文件字节
     */
    static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            log.error("读取户型图上传文件失败", e);
            throw new BusinessException("读取上传文件失败");
        }
    }

    /**
     * 读取图片像素宽/高（scale_calc 的换算参照，落 image_assets.width/height）；
     * 读取失败返回 null（不阻断上传，仅放弃第②级比例尺换算）。
     *
     * @param imageBytes 图片字节（PDF 上传时为渲染后的 PNG 字节）
     * @return [widthPx, heightPx]，失败返回 null
     */
    static int[] readImagePixelSize(byte[] imageBytes) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(imageBytes));
            if (image != null && image.getWidth() > 0 && image.getHeight() > 0) {
                return new int[] {image.getWidth(), image.getHeight()};
            }
        } catch (Exception e) {
            log.warn("读取户型图像素尺寸失败，按无像素尺寸处理", e);
        }
        return null;
    }

    static String getExtension(String filename) {
        if (filename == null || filename.lastIndexOf(".") == -1) {
            return "";
        }
        return filename.substring(filename.lastIndexOf(".") + 1).toLowerCase();
    }
}
