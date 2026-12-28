package com.rsdp.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class EntryMockProfileTest {
    @Test void devWithoutKeyRequiresExplicitMock() throws Exception {
        var env=new MockEnvironment();
        var source=new YamlPropertySourceLoader().load("dev",new ClassPathResource("application-dev.yml")).getFirst();
        env.getPropertySources().addLast(source);
        var config=new AiApiConfig();
        ReflectionTestUtils.setField(config,"apiKey",env.getRequiredProperty("rsdp.ai.api-key"));
        assertFalse(env.getRequiredProperty("rsdp.ai.mock.enabled",Boolean.class));
        assertThrows(IllegalStateException.class,config::validateApiKey);
        env.setProperty("RSDP_AI_MOCK_ENABLED","true");
        ReflectionTestUtils.setField(config,"mockEnabled",env.getRequiredProperty("rsdp.ai.mock.enabled",Boolean.class));
        assertDoesNotThrow(config::validateApiKey);
    }
}
