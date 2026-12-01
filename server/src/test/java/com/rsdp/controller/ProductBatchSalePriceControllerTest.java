package com.rsdp.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.ProductBatchSalePriceRequest;
import com.rsdp.dto.response.ProductBatchSalePriceRow;
import com.rsdp.dto.response.ProductBatchSalePriceRow.Status;
import com.rsdp.service.FactoryProductEntrySubmission;
import com.rsdp.service.ProductQueryService;
import com.rsdp.service.ProductService;
import com.rsdp.service.RspuMergeService;
import com.rsdp.util.ImageUploadValidator;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProductBatchSalePriceControllerTest {
    private static final String PATH = "/api/v1/products/batch-sale-price";
    private final ProductQueryService query = mock(ProductQueryService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final ProductController controller = new ProductController(mock(ProductService.class),
        mock(FactoryProductEntrySubmission.class), query, mock(RspuMergeService.class),
        mock(ImageUploadValidator.class), mapper, mock(Validator.class));
    private final org.springframework.test.web.servlet.MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

    @Test
    void routesPreviewAndSaveToSeparateOperations() throws Exception {
        var request = new ProductBatchSalePriceRequest(List.of("P1"), new BigDecimal("2.5"), true);
        when(query.previewBatchSalePrice(request)).thenReturn(List.of(
            new ProductBatchSalePriceRow("P1", "FS-TBD-0001", "沙发", BigDecimal.TEN, null,
                new BigDecimal("25.00"), Status.READY, List.of())));
        when(query.applyBatchSalePrice(request)).thenReturn(List.of(
            new ProductBatchSalePriceRow("P1", "FS-TBD-0001", "沙发", BigDecimal.TEN, null,
                new BigDecimal("25.00"), Status.UPDATED, List.of())));
        String body = mapper.writeValueAsString(request);

        mvc.perform(post(PATH + "/preview").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].status").value("READY"))
            .andExpect(jsonPath("$.data[0].newSalePrice").value(25.0));
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].status").value("UPDATED"));
    }

    @Test
    void rejectsNonPositiveMultiplierAndEmptySelectionBeforeCallingService() throws Exception {
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"rspuIds":["P1"],"multiplier":0}
                """))
            .andExpect(status().isBadRequest());
        mvc.perform(post(PATH + "/preview").contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"rspuIds":[],"multiplier":2.5}
                """))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(query);
    }
}
