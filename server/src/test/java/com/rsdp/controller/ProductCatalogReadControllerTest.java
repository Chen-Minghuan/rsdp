package com.rsdp.controller;

import com.rsdp.dto.request.CatalogPageRequest;
import com.rsdp.dto.response.CatalogPageResponse;
import com.rsdp.dto.response.CatalogVariantResponse;
import com.rsdp.service.factory.FactoryProductEntrySubmission;
import com.rsdp.service.product.ProductQueryService;
import com.rsdp.service.product.ProductService;
import com.rsdp.service.product.RspuMergeService;
import com.rsdp.util.ImageUploadValidator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductCatalogReadControllerTest {
    private final ProductQueryService query = mock(ProductQueryService.class);
    private final ProductController controller = new ProductController(mock(ProductService.class),
        mock(FactoryProductEntrySubmission.class), query,
        mock(RspuMergeService.class), mock(ImageUploadValidator.class));

    @Test
    void catalogEndpointsUseDedicatedReadContracts() {
        var request = new CatalogPageRequest();
        var page = new CatalogPageResponse(1, 5, 5, 1, 20, List.of());
        var item = new CatalogVariantResponse("P1", "桌子", null, "规格", null, null, null);
        when(query.variantCatalogItems(List.of("V1"))).thenReturn(Map.of("V1", item));
        var prices = Map.of("V1", new BigDecimal("120"));
        when(query.listCatalogPage(request)).thenReturn(page);
        when(query.variantRetailPrices(List.of("V1"), "managed", "A001")).thenReturn(prices);

        assertEquals(page, controller.catalogPage(request).getData());
        assertEquals(Map.of("V1", item), controller.variantCatalogItems(List.of("V1")).getData());
        assertEquals(prices, controller.variantRetailPrices(List.of("V1"), "managed", "A001").getData());
    }
}
