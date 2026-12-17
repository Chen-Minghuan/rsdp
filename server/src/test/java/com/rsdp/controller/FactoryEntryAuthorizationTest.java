package com.rsdp.controller;

import com.rsdp.exception.GlobalExceptionHandler;
import com.rsdp.service.FactoryProductEntrySubmission;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class FactoryEntryAuthorizationTest {
    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    static class MethodSecurity {}

    @Test
    void factoryEntryRequiresBothFactoryRoleAndCreatePermission() throws Exception {
        var submission = mock(FactoryProductEntrySubmission.class);
        var request = new MockMultipartFile("request", "", "application/json", """
            {"categoryCode":"FS","positioningLabel":"MC","productName":"单椅","externalCode":"NOVA",
             "productLevel":"A","variantDisplayName":"标准","variantMaterialCode":"MT",
             "factoryCode":"DEMO","factoryPrice":1}
            """.getBytes(StandardCharsets.UTF_8));
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(MethodSecurity.class);
            context.registerBean(ProductController.class,
                () -> new ProductController(null, submission, null, null, null, null, null));
            context.refresh();
            var mvc = MockMvcBuilders.standaloneSetup(context.getBean(ProductController.class))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
            for (var roles : List.of("ROLE_ADMIN,product:create", "ROLE_EDITOR,product:create",
                    "ROLE_USER", "ROLE_FACTORY_ADMIN", "ROLE_FACTORY_ADMIN,product:create")) {
                var auth = new UsernamePasswordAuthenticationToken("tester", null,
                    AuthorityUtils.commaSeparatedStringToAuthorityList(roles));
                SecurityContextHolder.getContext().setAuthentication(auth);
                var response = mvc.perform(multipart("/api/v1/products/factory-entry")
                    .file(request).header("Idempotency-Key", "test"));
                if (roles.equals("ROLE_FACTORY_ADMIN,product:create")) {
                    response.andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
                    verify(submission).create(any(), isNull(), eq("test"));
                } else {
                    response.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403))
                        .andExpect(jsonPath("$.message").value("权限不足，无法执行该操作"));
                    verifyNoInteractions(submission);
                }
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
