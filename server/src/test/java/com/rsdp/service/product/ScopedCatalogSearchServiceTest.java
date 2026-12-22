package com.rsdp.service.product;

import com.rsdp.service.ai.EmbeddingService;

import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ExternalServiceException;
import com.rsdp.service.vector.ProductVectorStore;
import com.rsdp.service.vector.VectorHit;
import com.rsdp.util.ImageUploadValidator;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ScopedCatalogSearchServiceTest {
    private final EmbeddingService embeddings = mock(EmbeddingService.class);
    private final ProductVectorStore vectors = mock(ProductVectorStore.class);
    private final ProductQueryService catalog = mock(ProductQueryService.class);
    private final ScopedCatalogSearchService service =
        new ScopedCatalogSearchService(embeddings, vectors, catalog, new ImageUploadValidator());
    private final String scope = "a".repeat(64);

    @Test
    void referenceQueryEncodesOnceAndRechecksCurrentVisibility() {
        var image = new MockMultipartFile("image", "chair.png", "image/png", new byte[]{1});
        float[] vector = new float[1024];
        vector[0] = 1f;
        when(embeddings.embedImage(any())).thenReturn(vector);
        var query = service.start("account", scope, "", image);
        var ids = List.of("VISIBLE", "DENIED");
        when(catalog.visibleCatalogSearchCandidates(ids)).thenReturn(List.of(product("VISIBLE", "访客椅")));
        when(vectors.scoreCatalogCandidates(vector, List.of("VISIBLE"))).thenReturn(List.of(new VectorHit(null, "VISIBLE", 0.1)));

        assertThat(service.rank("account", scope, query.searchId(), ids))
            .containsExactly(new ScopedCatalogSearchService.Hit("VISIBLE", 0, 0.1));
        verify(embeddings).embedImage(any());

        when(catalog.visibleCatalogSearchCandidates(ids)).thenReturn(List.of());
        assertThat(service.rank("account", scope, query.searchId(), ids)).isEmpty();
    }

    @Test
    void textFallsBackToCatalogFieldsWhenTheModelIsUnavailable() {
        when(embeddings.embedText("A01")).thenThrow(new ExternalServiceException("timeout"));
        var result = service.start("account", scope, " A01 ", null);
        var match = product("VISIBLE", "办公椅");
        match.setExternalCode("A01");
        var ids = List.of("VISIBLE", "NONMATCH");
        when(catalog.visibleCatalogSearchCandidates(ids)).thenReturn(List.of(match, product("NONMATCH", "茶几")));

        assertThat(result.keywordOnly()).isTrue();
        assertThat(service.rank("account", scope, result.searchId(), ids))
            .containsExactly(new ScopedCatalogSearchService.Hit("VISIBLE", 2, null));
        verifyNoInteractions(vectors);
    }

    @Test
    void refusesQueryReplayFromAnotherIdentityOrWorkspace() {
        when(embeddings.embedText("A01")).thenThrow(new ExternalServiceException("timeout"));
        var result = service.start("account", scope, "A01", null);

        assertThatThrownBy(() -> service.rank("another-account", scope, result.searchId(), List.of()))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.rank("account", "b".repeat(64), result.searchId(), List.of()))
            .isInstanceOf(BusinessException.class);
        verifyNoInteractions(catalog, vectors);
    }

    private RspuMaster product(String id, String name) {
        var product = new RspuMaster();
        product.setRspuId(id);
        product.setProductName(name);
        return product;
    }
}
