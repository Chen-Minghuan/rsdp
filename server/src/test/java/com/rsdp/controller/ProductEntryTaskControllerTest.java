package com.rsdp.controller;

import com.rsdp.service.entry.ProductEntryService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ProductEntryTaskControllerTest {
    @Test void textTrialRequiresSavedVersionsAndBoundedCandidates() throws Exception {
        var service=mock(ProductEntryService.class);
        var mvc=MockMvcBuilders.standaloneSetup(new ProductEntryTaskController(service)).build();
        mvc.perform(post("/api/v1/products/entry-tasks/E/book-text").contentType(MediaType.APPLICATION_JSON)
            .content("{}")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void deleteRequiresDisplayedRevision() throws Exception {
        var service=mock(ProductEntryService.class);
        var mvc=MockMvcBuilders.standaloneSetup(new ProductEntryTaskController(service)).build();
        var path="/api/v1/products/entry-tasks/B1";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(path))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(path).param("revision","7"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data").value(true));
        verify(service).delete("B1",7L);
    }

    @Test
    void connectAndResumeSources() throws Exception {
        var service=mock(ProductEntryService.class);
        var mvc=MockMvcBuilders.standaloneSetup(new ProductEntryTaskController(service)).build();
        mvc.perform(post("/api/v1/products/entry-tasks/collections").param("factory","T001")
            .contentType(MediaType.APPLICATION_JSON).content("[\"B1\",\"B2\"]")).andExpect(status().isOk());
        verify(service).connect("T001",java.util.List.of("B1","B2"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
            "/api/v1/products/entry-tasks/B2/mapping")).andExpect(status().isOk());
        verify(service).reopen("B2");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
            "/api/v1/products/entry-tasks/B2/supplies").param("keyword","茶桌")).andExpect(status().isOk());
        verify(service).available("B2","茶桌");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
            "/api/v1/products/entry-tasks/B2/suggestions")).andExpect(status().isOk());
        verify(service).suggestions("B2");
        var draft=UUID.randomUUID();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
            "/api/v1/products/entry-tasks/B2/reviews")).andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
            "/api/v1/products/entry-tasks/B2/analysis")).andExpect(status().isOk());
        verify(service).analysis("B2");
        mvc.perform(post("/api/v1/products/entry-tasks/B2/analysis/"+draft+"/retry")
            .param("previous","job")).andExpect(status().isOk());
        verify(service).retryAnalysis("B2",draft,"job");
        mvc.perform(post("/api/v1/products/entry-tasks/B2/analysis/missing").contentType(MediaType.APPLICATION_JSON)
            .content("{\"drafts\":[\""+draft+"\"],\"recognize\":true}")).andExpect(status().isOk());
        verify(service).fillMissing("B2",new ProductEntryService.MissingMedia(java.util.List.of(draft),true,false));
        mvc.perform(post("/api/v1/products/entry-tasks/B2/analysis/adopt").contentType(MediaType.APPLICATION_JSON)
            .content("[{\"draft\":\""+draft+"\",\"taskId\":\"job\"}]")).andExpect(status().isOk());
        verify(service).adoptAnalysis("B2",java.util.List.of(new ProductEntryService.Adoption(draft,"job")));
        mvc.perform(post("/api/v1/products/entry-tasks/B2/analysis/adopt").contentType(MediaType.APPLICATION_JSON)
            .content("[{\"draft\":\""+draft+"\",\"taskId\":\"job\",\"complete\":true}]")).andExpect(status().isOk());
        verify(service).adoptAnalysis("B2",java.util.List.of(new ProductEntryService.Adoption(draft,"job",true)));
        verify(service).reviews("B2");
        mvc.perform(post("/api/v1/products/entry-tasks/B2/reviews").contentType(MediaType.APPLICATION_JSON)
            .content("{\"draft\":\""+draft+"\",\"original\":\"old\",\"model\":\"new\"}")).andExpect(status().isOk());
        verify(service).correct("B2",new ProductEntryService.Correction(draft,"old","new"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
            "/api/v1/products/entry-tasks/B2/supplements").param("draft",draft.toString()).param("row","5")).andExpect(status().isOk());
        verify(service).inventory("B2",draft,5);
        mvc.perform(post("/api/v1/products/entry-tasks/B2/supplements").contentType(MediaType.APPLICATION_JSON)
            .content("{\"row\":5}")).andExpect(status().isOk());
        verify(service).supplement(eq("B2"),any());
    }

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
