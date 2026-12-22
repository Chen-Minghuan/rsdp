package com.rsdp.controller;

import com.rsdp.service.entry.ProductAiService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ProductAiControllerTest {
    @Test void validatesReportAndFeedbackAndRequiresBothPermissions() throws Exception {
        var service=mock(ProductAiService.class);
        var mvc=MockMvcBuilders.standaloneSetup(new ProductAiController(service)).build();
        var base="/api/v1/products/ai-review/";
        var auth=ProductAiController.class.getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class);
        org.junit.jupiter.api.Assertions.assertEquals("hasAuthority('product:read') and hasAuthority('product:update')",auth.value());
        mvc.perform(post(base+"report").contentType(MediaType.APPLICATION_JSON).content("""
            {"page":1,"size":501}
            """)).andExpect(status().isBadRequest());
        mvc.perform(post(base+"report").contentType(MediaType.APPLICATION_JSON).content("""
            {"page":1,"size":30,"from":"2026-12-22","category":"FS"}
            """)).andExpect(status().isOk());
        verify(service).report(argThat(query->query.size()==30 && "FS".equals(query.category())));
        mvc.perform(post(base+"feedback").contentType(MediaType.APPLICATION_JSON).content("""
            {"item":{"rspuId":"RSPU-1"},"verdicts":{"salePrice":"correct"}}
            """)).andExpect(status().isBadRequest());
        mvc.perform(post(base+"feedback").contentType(MediaType.APPLICATION_JSON).content("""
            {"item":{"rspuId":"RSPU-1","taskId":"T"},"verdicts":{"A":"correct","B":"incorrect"}}
            """)).andExpect(status().isOk());
        verify(service).feedback(argThat(feedback->feedback.verdicts().size()==2));
    }

    @Test void previewAndExecuteRequireExplicitProducts() throws Exception {
        var service=mock(ProductAiService.class);
        var mvc=MockMvcBuilders.standaloneSetup(new ProductAiController(service)).build();
        var base="/api/v1/products/ai-review/";
        mvc.perform(post(base+"preview").contentType(MediaType.APPLICATION_JSON).content("""
            {"ids":["RSPU-1"]}
            """)).andExpect(status().isOk());
        verify(service).preview(List.of("RSPU-1"));
        mvc.perform(post(base+"execute").contentType(MediaType.APPLICATION_JSON).content("""
            {"action":"adopt","items":[]}
            """)).andExpect(status().isBadRequest());
        mvc.perform(post(base+"execute").contentType(MediaType.APPLICATION_JSON).content("""
            {"action":"missing","items":[{"rspuId":"RSPU-1"}]}
            """)).andExpect(status().isOk());
        verify(service).execute(argThat(cmd->cmd.action()==ProductAiService.Action.missing && cmd.items().size()==1));
    }
}
