package com.rsdp.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.rsdp.service.ai.BookTextClient;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.*;

class BookTextEndpointTest {
    private static final String FLASH = "deepseek-v4.1-flash-1214";
    private static final String DIRECT = "https://api.deepseek.com";

    @Test
    void directModelsKeepTheirOwnCredentials() {
        for (String model : List.of("deepseek-flash", "deepseek-v4-pro")) {
            var endpoint = new BookTextEndpoint("deepseek", model, DIRECT, "direct-only", "gateway-only");
            assertTrue(endpoint.ready());
            assertEquals(DIRECT, endpoint.url());
            assertEquals("direct-only", endpoint.key());
        }
    }

    @Test
    void missingKeyOrUnrecognizedRouteNeverUsesTheOtherKey() {
        for (var endpoint : List.of(
            new BookTextEndpoint("66opc", FLASH, DIRECT, "direct-only", " "),
            new BookTextEndpoint("66opc", "deepseek-flash", DIRECT, "direct-only", "gateway-only"),
            new BookTextEndpoint("deepseek", "deepseek-flash", DIRECT, "", "gateway-only"),
            new BookTextEndpoint("deepseek", FLASH, DIRECT, "direct-only", "gateway-only"),
            new BookTextEndpoint("unknown", "deepseek-flash", DIRECT, "direct-only", "gateway-only"))) {
            assertFalse(endpoint.ready());
        }
    }

    @Test
    void gatewayUsesVersionedPathAndOnlyTheGatewayCredential() throws Exception {
        var endpoint = new BookTextEndpoint("66opc", FLASH, DIRECT, "direct-only", "gateway-only");
        assertEquals("https://66opc.com/v1", endpoint.url());
        var wire = new WireMockServer(0);
        wire.start();
        try {
            var json = new ObjectMapper();
            var payload = Map.of("matches", List.of(Map.of("id", "C1", "confidence", 0.9,
                "reason", "型号一致", "conflicts", List.of())), "reason", "请核对");
            var choice = Map.of("finish_reason", "stop", "message", Map.of("content", json.writeValueAsString(payload)));
            var path = urlEqualTo("/v1/chat/completions");
            wire.stubFor(post(path).willReturn(okJson(json.writeValueAsString(Map.of("choices", List.of(choice))))));
            var http = new AiApiConfig().bookTextHttp(null, endpoint, 5).mutate()
                .baseUrl(wire.baseUrl() + java.net.URI.create(endpoint.url()).getPath()).build();
            var client = new BookTextClient(http, json, endpoint);
            ReflectionTestUtils.setField(client, "enabled", true);
            var candidate = UUID.randomUUID();
            var options = new LinkedHashMap<UUID, Map<String, String>>();
            var facts = Map.of("型号", "TEST-1");
            options.put(candidate, facts);
            var result = client.compare("test", 1, facts, options);
            assertEquals("review", result.status());
            assertEquals(FLASH, result.model());
            assertEquals(candidate, result.matches().getFirst().candidate());
            assertTrue(client.compare("test", 1, facts, options).cached());
            wire.verify(1, postRequestedFor(path)
                .withHeader("Authorization", equalTo("Bearer gateway-only"))
                .withRequestBody(matchingJsonPath("$.model", equalTo(FLASH)))
                .withRequestBody(matchingJsonPath("$.thinking.type", equalTo("disabled")))
                .withRequestBody(matchingJsonPath("$.response_format.type", equalTo("json_object"))));
        } finally {
            wire.stop();
        }
    }
}
