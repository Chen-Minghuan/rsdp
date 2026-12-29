package com.rsdp.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class PdfEntryUploadConfigTest {
    @Test
    void requestHasRoomForMultipartHeadersAtBookLimit() throws Exception {
        // 测试类路径上的 application.yml 只包含测试凭据，上传限制需从应用配置读取。
        var source = new FileSystemResource("src/main/resources/application.yml");
        var env = new MockEnvironment();
        env.getPropertySources().addLast(new YamlPropertySourceLoader().load("main", source).getFirst());
        var multipart = Binder.get(env).bind("spring.servlet.multipart", MultipartProperties.class)
            .get().createMultipartConfig();
        long limit = env.getRequiredProperty("rsdp.pdf-entry.max-file-size-mb", Long.class);
        assertEquals(200, limit);
        assertEquals(limit * 1024 * 1024, multipart.getMaxFileSize());
        assertTrue(multipart.getMaxRequestSize() > multipart.getMaxFileSize());
        assertEquals(100, env.getRequiredProperty("rsdp.document-import.pdf.max-file-size-mb", Integer.class));
        assertEquals(100, env.getRequiredProperty("rsdp.document-import.pdf.max-pages", Integer.class));
    }
}
