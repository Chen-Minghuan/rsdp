package com.rsdp.controller;

import com.rsdp.service.ProductEntryService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ProductEntryTaskControllerTest {
    @Test
    void switchSectionUsesOnlyOwnedBatchAndLocation() throws Exception {
        var service = mock(ProductEntryService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new ProductEntryTaskController(service)).build();
        mvc.perform(post("/api/v1/products/entry-tasks/excel/B1/sections")
                .param("sheetIndex","1").param("sectionIndex","2"))
            .andExpect(status().isOk());
        verify(service).switchWorkbookSection("B1",1,2);
        verifyNoMoreInteractions(service);
    }

    @Test
    void previewDoesNotInvokeConfirmAndRequiresSelection() throws Exception {
        var service = mock(ProductEntryService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new ProductEntryTaskController(service)).build();
        var token = UUID.randomUUID();
        when(service.preview(eq("B1"),any())).thenReturn(new ProductEntryService.Summary(token,1,2,"T001"));
        mvc.perform(post("/api/v1/products/entry-tasks/B1/preview").contentType(MediaType.APPLICATION_JSON)
            .content("{\"revision\":2,\"ids\":[\""+UUID.randomUUID()+"\"]}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.token").value(token.toString()));
        mvc.perform(post("/api/v1/products/entry-tasks/B1/preview").contentType(MediaType.APPLICATION_JSON)
            .content("{\"revision\":2}")).andExpect(status().isBadRequest());
        verify(service,times(1)).preview(eq("B1"),any());
        verify(service,never()).confirm(any(),any());
    }
}
