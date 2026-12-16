package com.rsdp.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.service.FactoryProductEntrySubmission;
import com.rsdp.service.ProductQueryService;
import com.rsdp.service.ProductService;
import com.rsdp.service.RspuMergeService;
import com.rsdp.util.ImageUploadValidator;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProductImageEntryControllerTest {
    @Test
    void acceptsLegacyAndEnrichedUploads() throws Exception {
        var service = mock(ProductService.class);
        var controller = new ProductController(service, mock(FactoryProductEntrySubmission.class),
            mock(ProductQueryService.class), mock(RspuMergeService.class), mock(ImageUploadValidator.class),
            new ObjectMapper(), mock(Validator.class));
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(multipart("/api/v1/products/entry").file("images", new byte[]{1}))
            .andExpect(status().isOk());
        verify(service).createEntry(anyList(), isNull(), eq(false), isNull(), isNull(), isNull());
        mvc.perform(multipart("/api/v1/products/entry").file("images", new byte[]{1})
            .param("description","单人位").param("dimensions","740*820*920").param("force","true"))
            .andExpect(status().isOk());
        verify(service).createEntry(anyList(), isNull(), eq(true), eq("单人位"), eq("740*820*920"), isNull());
        mvc.perform(multipart("/api/v1/products/entry").file("images", new byte[]{1})
            .file("subjectImage", new byte[]{2}).param("description","单人位"))
            .andExpect(status().isOk());
        verify(service).createEntry(anyList(), isNull(), eq(false), eq("单人位"), isNull(), notNull());
    }
}
