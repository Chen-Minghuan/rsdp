package com.rsdp.service.product;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.rsdp.entity.ImageAssets;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.service.system.AuditLogService;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.IdGenerator;
import com.rsdp.util.ImageUploadValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 只修改已建档商品的图片。与单品编辑共用主档行锁，不提交其他商品字段。 */
@Service
@RequiredArgsConstructor
public class ProductImageService {
    private final RspuMapper products;
    private final DataScopeHelper scope;
    private final ImageAssetsMapper images;
    private final ImageUploadValidator validator;
    private final StorageService storage;
    private final AuditLogService audit;
    private final JdbcTemplate db;

    private List<ImageAssets> lockImages(String rspuId) {
        var product = products.selectForUpdate(rspuId);
        if (product == null) throw new BusinessException(404, "商品不存在或已删除");
        scope.assertCanManageRspu(product);
        return images.selectList(new QueryWrapper<ImageAssets>()
            .eq("rspu_id", rspuId).isNull("rsku_id").orderByAsc("display_order", "image_id").last("FOR UPDATE"));
    }

    /** 新增整款图，保留原主图和规格绑定。 */
    @Transactional(rollbackFor = Exception.class)
    public String add(String rspuId, MultipartFile file) throws IOException {
        validator.validate(file, 10L * 1024 * 1024);
        var before = lockImages(rspuId);
        var upload = ProductImageUpload.read(file);
        String hash = ContentHashes.sha256Hex(upload.bytes());
        images.lockUploadHash(hash);
        if (images.selectByContentHash(hash) != null) throw new BusinessException("图片已存在，请勿重复上传");
        String id = IdGenerator.imageId();
        String path = storage.store(new ByteArrayInputStream(upload.bytes()), "images/" + id + "." + upload.format(),
            upload.bytes().length, "image/" + upload.format());
        ProductEntryImages.registerStorageRollbackCleanup(storage, List.of(path));

        String operator = SecurityOperatorContext.currentUsername();
        boolean primary = before.stream().noneMatch(a -> Boolean.TRUE.equals(a.getPrimary()));
        var image = new ImageAssets();
        image.setImageId(id);
        image.setRspuId(rspuId);
        image.setPrimary(primary);
        image.setImageType("original");
        image.setStoragePath(path);
        image.setContentHash(hash);
        image.setFileSize((long) upload.bytes().length);
        image.setFormat(upload.format());
        image.setWidth(upload.width());
        image.setHeight(upload.height());
        image.setUploadedBy(operator);
        image.setDisplayOrder(before.stream().map(ImageAssets::getDisplayOrder).filter(Objects::nonNull)
            .max(Integer::compareTo).orElse(-1) + 1);
        images.insert(image);
        db.update("""
            INSERT INTO product_image_binding(binding_id, image_id, rspu_id, role, is_primary)
            VALUES (?, ?, ?, 'style', ?)
            """, UUID.randomUUID(), id, rspuId, primary);
        touch(rspuId);
        audit.logCreate("image_assets", id, image, operator);
        audit.logUpdate("rspu_master", rspuId, null, Map.of("addedImage", id, "primary", primary), operator);
        return id;
    }

    /** 软删该商品的一张图，保留历史原件与录入来源。 */
    @Transactional
    public void remove(String rspuId, String imageId) {
        var before = lockImages(rspuId);
        var image = before.stream().filter(a -> imageId.equals(a.getImageId())).findFirst()
            .orElseThrow(() -> new BusinessException(404, "商品图片不存在或已移除"));
        // 旧录入任务在模型返回后直接写主档。与重新识别共用商品锁，防止删除后写回旧图的结果。
        if (Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT FROM async_task WHERE task_type = 'product_entry'
                AND status IN ('pending', 'processing') AND input_data->>'rspuId' = ? AND input_data->>'imageId' = ?)
            """, Boolean.class, rspuId, imageId))) {
            throw new BusinessException(409, "该图片正在识别，请在任务结束后再删除");
        }
        var removed = db.queryForList("""
            DELETE FROM product_image_binding WHERE rspu_id = ? AND image_id = ?
            RETURNING variant_id, role, is_primary
            """, rspuId, imageId);
        if (images.update(null, new UpdateWrapper<ImageAssets>()
                .eq("image_id", imageId).eq("rspu_id", rspuId).isNull("rsku_id")
                .setSql("deleted_at = now()").set("is_primary", false)) != 1) {
            throw new BusinessException(409, "图片已变化，请刷新商品详情");
        }

        String replacement = null;
        if (Boolean.TRUE.equals(image.getPrimary()) && before.stream().noneMatch(a ->
                !imageId.equals(a.getImageId()) && Boolean.TRUE.equals(a.getPrimary()))) {
            replacement = promoteCover(rspuId);
        }
        touch(rspuId);
        String operator = SecurityOperatorContext.currentUsername();
        audit.logDelete("image_assets", imageId, Map.of("image", image, "bindings", removed), operator);
        audit.logUpdate("rspu_master", rspuId, Map.of("removedImage", imageId),
            replacement == null ? Map.of() : Map.of("primaryImage", replacement), operator);
    }

    private void touch(String rspuId) {
        db.update("UPDATE rspu_master SET updated_at = clock_timestamp() WHERE rspu_id = ?", rspuId);
    }

    // 与录入和商品列表共用候补规则。历史未绑定的整款原图也可作封面，场景图、色板等不晋升。
    private String promoteCover(String rspuId) {
        var candidates = images.selectCoverCandidates(List.of(rspuId));
        String next = candidates.isEmpty() ? db.queryForList("""
            SELECT image_id FROM image_assets a
            WHERE rspu_id = ? AND deleted_at IS NULL AND rsku_id IS NULL AND variant_id IS NULL
              AND image_type IN ('original', 'white_bg')
              AND NOT EXISTS (SELECT FROM product_image_binding b WHERE b.image_id = a.image_id)
            ORDER BY display_order, image_id LIMIT 1
            """, String.class, rspuId).stream().findFirst().orElse(null) : candidates.getFirst().getImageId();
        if (next == null) return null;
        if (db.update("""
            UPDATE image_assets SET is_primary = true
            WHERE image_id = ? AND rspu_id = ? AND rsku_id IS NULL AND deleted_at IS NULL
            """, next, rspuId) != 1) return null;
        db.update("""
            UPDATE product_image_binding SET is_primary = true
            WHERE image_id = ? AND rspu_id = ? AND role = 'style' AND variant_id IS NULL
            """, next, rspuId);
        return next;
    }
}
