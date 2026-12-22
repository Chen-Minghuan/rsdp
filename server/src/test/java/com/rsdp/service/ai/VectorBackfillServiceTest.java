package com.rsdp.service.ai;

import com.rsdp.dto.response.CatalogVectorCoverage;
import com.rsdp.entity.ImageAssets;
import com.rsdp.mapper.ProductImageEmbeddingMapper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.service.vector.ProductVectorProfile;
import com.rsdp.service.vector.ProductVectorStore;
import com.rsdp.service.vector.VectorStaleImageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VectorBackfillServiceTest {

    @Mock
    private ProductImageEmbeddingMapper mapper;

    @Mock
    private EmbeddingService embeddingService;

    @Mock
    private ProductVectorStore productVectorStore;

    @Mock
    private StorageService storageService;

    @InjectMocks
    private VectorBackfillService service;

    @Test
    void indexesUnrecognizedImageAndContinuesPastAnUnreadableImage() throws Exception {
        var broken = image("IMG-A", 1);
        var ready = image("IMG-B", 4);
        when(mapper.findMissingCatalogVectors(ProductVectorProfile.CURRENT, null, 2))
            .thenReturn(List.of(broken, ready));
        when(storageService.get(broken.getStoragePath())).thenThrow(new IOException("missing object"));
        var embedding = stubEmbedding(ready);

        var batch = service.indexBatch(null, 2);

        assertThat(batch.nextImageId()).isEqualTo("IMG-B");
        assertThat(batch.counts()).isEqualTo(new VectorBackfillService.BackfillResult(1, 1));
        verify(productVectorStore).upsert("IMG-B", 4, embedding.inputHash(), embedding.vector());

        when(mapper.findMissingCatalogVectors(ProductVectorProfile.CURRENT, batch.nextImageId(), 2))
            .thenReturn(List.of());
        assertThat(service.indexBatch(batch.nextImageId(), 2).nextImageId()).isNull();
    }

    @Test
    void doesNotCountAnImageReplacedDuringEncodingAsAFailure() throws Exception {
        var ready = image("IMG-A", 2);
        when(mapper.findMissingCatalogVectors(ProductVectorProfile.CURRENT, null, 100)).thenReturn(List.of(ready));
        var embedding = stubEmbedding(ready);
        doThrow(new VectorStaleImageException("changed"))
            .when(productVectorStore).upsert("IMG-A", 2, embedding.inputHash(), embedding.vector());

        assertThat(service.backfill(0)).isEqualTo(new VectorBackfillService.BackfillResult(0, 0));
    }

    @Test
    void readsCoverageWithoutAttemptingToEncode() {
        var coverage = new CatalogVectorCoverage(4, 3, 2, 5, 3);
        when(mapper.getCatalogVectorCoverage(ProductVectorProfile.CURRENT)).thenReturn(coverage);

        assertThat(service.coverage()).isEqualTo(coverage);
        verifyNoInteractions(embeddingService, productVectorStore, storageService);
    }

    private ImageAssets image(String id, long revision) {
        var image = new ImageAssets();
        image.setImageId(id);
        image.setStoragePath("images/" + id + ".jpg");
        image.setContentRevision(revision);
        image.setAiProcessed(false);
        return image;
    }

    private EmbeddingService.ImageEmbedding stubEmbedding(ImageAssets image) throws IOException {
        when(storageService.get(image.getStoragePath())).thenReturn(new ByteArrayInputStream(new byte[]{1}));
        var embedding = new EmbeddingService.ImageEmbedding(new float[]{0.1f}, "hash");
        when(embeddingService.embedImageWithHash(any())).thenReturn(embedding);
        return embedding;
    }
}
