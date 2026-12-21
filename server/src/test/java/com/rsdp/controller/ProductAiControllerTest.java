package com.rsdp.controller;

import com.rsdp.service.ProductAiService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ProductAiControllerTest {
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
