package com.rsdp.service.ai;

import com.rsdp.dto.response.CatalogVectorCoverage;
import com.rsdp.entity.ImageAssets;
import com.rsdp.mapper.ProductImageEmbeddingMapper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.service.vector.ProductVectorProfile;
import com.rsdp.service.vector.ProductVectorStore;
import com.rsdp.service.vector.VectorStaleImageException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.List;

/** Fills missing and obsolete vectors from stored catalog images, independently of AI recognition. */
@Slf4j
@Service
@RequiredArgsConstructor
public class VectorBackfillService {

    private final ProductImageEmbeddingMapper imageEmbeddingMapper;
    private final EmbeddingService embeddingService;
    private final ProductVectorStore productVectorStore;
    private final StorageService storageService;

    /** Runs a bounded backfill from the start of the catalog. */
    public BackfillResult backfill(int batchSize) {
        int limit = batchSize > 0 && batchSize <= 1000 ? batchSize : 100;
        return indexBatch(null, limit).counts();
    }

    /** Reports coverage using the current image revision and encoding profile. */
    public CatalogVectorCoverage coverage() {
        return imageEmbeddingMapper.getCatalogVectorCoverage(ProductVectorProfile.CURRENT);
    }

    /** Processes one ordered slice. The cursor advances even if some images fail or are replaced. */
    public BatchResult indexBatch(String afterImageId, int limit) {
        List<ImageAssets> images = imageEmbeddingMapper.findMissingCatalogVectors(
            ProductVectorProfile.CURRENT, afterImageId, limit);
        int successes = 0;
        int failures = 0;
        for (ImageAssets image : images) {
            try (InputStream stream = storageService.get(image.getStoragePath());
                 var scope=AiCallScope.source(null,image.getRspuId(),null,"vector_backfill",null)) {
                var embedding = embeddingService.embedImageWithHash(stream);
                productVectorStore.upsert(image.getImageId(), image.getContentRevision(),
                    embedding.inputHash(), embedding.vector());
                successes++;
            } catch (VectorStaleImageException e) {
                log.info("编码时图片已更新或移除，imageId={}", image.getImageId());
            } catch (Exception e) {
                failures++;
                log.warn("商品图片向量生成失败，imageId={}", image.getImageId(), e);
            }
        }
        String next = images.size() == limit ? images.getLast().getImageId() : null;
        return new BatchResult(next, new BackfillResult(successes, failures));
    }

    /** API result for one manual backfill. */
    public record BackfillResult(int successCount, int failedCount) {
    }

    /** A null cursor indicates the catalog pass is complete. */
    public record BatchResult(String nextImageId, BackfillResult counts) {
    }
}
