package com.rsdp.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.OfficeProductIntakeRequest;
import com.rsdp.dto.request.OfficeDisplayPriceRequest;
import com.rsdp.dto.response.OfficeCatalogPolicyResponse;
import com.rsdp.dto.response.OfficeProductReviewResponse.Receipt;
import com.rsdp.service.product.OfficeProductReviewService;
import com.rsdp.service.product.OfficeCatalogPolicyService;
import com.rsdp.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfficeProductReviewControllerTest {
    private static final String KEY = "isolated-office-test-key-for-review";
    private static final String READ_KEY = "isolated-office-test-key-for-link-reads";
    private final OfficeProductReviewService service = mock(OfficeProductReviewService.class);
    private final OfficeCatalogPolicyService policy = mock(OfficeCatalogPolicyService.class);
    private final OfficeProductReviewController controller = new OfficeProductReviewController(
        service, policy, new ObjectMapper(), KEY, READ_KEY, "WORKSPACE-A=FACTORY-A|FACTORY-B");

    @Test
    void sendsOnlyWorkspaceLinksAndExplicitDisplayPrices() {
        assertEquals(403, controller.officeCatalogPolicy(KEY, "WORKSPACE-A").getStatusCode().value());
        assertEquals(403, controller.officeCatalogPolicy(READ_KEY, "WORKSPACE-B").getStatusCode().value());
        verifyNoInteractions(policy);
        var snapshot = new OfficeCatalogPolicyResponse(List.of(new OfficeCatalogPolicyResponse.Link("L1", "P1", Map.of("LV1", "PV1"))),
            List.of(new OfficeCatalogPolicyResponse.Price("P2", "PV2", new BigDecimal("1280.00"))));
        when(policy.policy("WORKSPACE-A")).thenReturn(snapshot);
        assertEquals(snapshot, controller.officeCatalogPolicy(READ_KEY, "WORKSPACE-A").getBody().getData());
    }

    @Test
    void onlyChangesGrantsForRegisteredWorkspaces() {
        var amount = new BigDecimal("1280.00");
        var change = new OfficeDisplayPriceRequest(amount);
        assertThrows(BusinessException.class, () -> controller.changeDisplayPrice("WORKSPACE-B", "PV1", change));
        assertThrows(BusinessException.class, () -> controller.changeDisplayPrice("WORKSPACE-A", "PV1", new OfficeDisplayPriceRequest(null)));
        verifyNoInteractions(policy);
        controller.changeDisplayPrice("WORKSPACE-A", "PV1", change);
        controller.revokeDisplayPrice("WORKSPACE-A", "PV1");
        verify(policy).changePrice("WORKSPACE-A", "PV1", amount);
        verify(policy).changePrice("WORKSPACE-A", "PV1", null);
    }

    @Test
    void onlyDedicatedKeyCanReadConfirmedLinksForAnAuthorizedWorkspace() {
        assertEquals(403, controller.linkedProducts(KEY, "WORKSPACE-A").getStatusCode().value());
        assertEquals(403, controller.linkedProducts(READ_KEY, "WORKSPACE-B").getStatusCode().value());
        verifyNoInteractions(service);
        when(service.linkedRspuIds("WORKSPACE-A")).thenReturn(List.of("P-1"));
        assertEquals(List.of("P-1"), controller.linkedProducts(READ_KEY, "WORKSPACE-A").getBody().getData());
    }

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
