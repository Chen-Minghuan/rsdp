package com.rsdp.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.OfficeProductIntakeRequest;
import com.rsdp.dto.response.OfficeProductReviewResponse.Receipt;
import com.rsdp.service.OfficeProductReviewService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OfficeProductReviewControllerTest {
    private static final String KEY = "isolated-office-test-key-for-review";
    private final OfficeProductReviewService service = mock(OfficeProductReviewService.class);
    private final OfficeProductReviewController controller = new OfficeProductReviewController(
        service, new ObjectMapper(), KEY, "WORKSPACE-A=FACTORY-A|FACTORY-B");

    @Test
    void rejectsMissingKeyOrUnboundWorkspaceBeforeReadingSensitiveData() throws Exception {
        assertEquals(403, controller.receive("", request("not-json")).getStatusCode().value());
        assertEquals(403, controller.receive(KEY, request("{\"workspaceId\":\"WORKSPACE-B\"}")).getStatusCode().value());
        verifyNoInteractions(service);
    }

    @Test
    void bindsReceivedBatchToConfiguredFactoryScope() throws Exception {
        Receipt receipt = new Receipt(UUID.randomUUID());
        when(service.receive(any(OfficeProductIntakeRequest.class), eq(Set.of("FACTORY-A", "FACTORY-B"))))
            .thenReturn(receipt);

        var result = controller.receive(KEY, request("{\"workspaceId\":\"WORKSPACE-A\"}"));
        assertEquals(200, result.getStatusCode().value());
        assertEquals(receipt, result.getBody().getData());
    }

    private MockHttpServletRequest request(String body) {
        var request = new MockHttpServletRequest();
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
