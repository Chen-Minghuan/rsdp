package com.rsdp.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class AiApiConfig {

    @Value("${rsdp.ai.base-url}")
    private String baseUrl;

    @Value("${rsdp.ai.api-key}")
    private String apiKey;

    @Value("${rsdp.ai.embedding-base-url}")
    private String embeddingBaseUrl;

    @Value("${rsdp.ai.timeout-seconds:60}")
    private int aiTimeoutSeconds;

    @Value("${rsdp.ai.max-retries:2}")
    private int aiMaxRetries;

    @Value("${rsdp.ai.embedding-timeout-seconds:30}")
    private int embeddingTimeoutSeconds;

    @Value("${rsdp.ai.embedding-max-retries:2}")
    private int embeddingMaxRetries;

    @Value("${rsdp.ai.mock.enabled:false}")
    private boolean mockEnabled;

    /**
     * 启动时校验 AI API Key，避免使用默认/空值调用外部接口导致 401。
     *
     * <p>显式启用 Mock 模式（rsdp.ai.mock.enabled=true）时跳过校验，
     * 允许无真实 Key 的本地联调。</p>
     */
    @PostConstruct
    public void validateApiKey() {
        if (mockEnabled) {
            return;
        }
        if (!StringUtils.hasText(apiKey)) {
            throw new IllegalStateException("AI API Key 未配置：请设置环境变量 DASHSCOPE_API_KEY 或在 deploy/.env 中填写有效 Key"
                + "（本地联调可设置 rsdp.ai.mock.enabled=true 使用 Mock 模式）");
        }
        if (apiKey.contains("your-api-key") || apiKey.contains("CHANGE_ME")) {
            throw new IllegalStateException("AI API Key 为占位符：请将 deploy/.env 中的 DASHSCOPE_API_KEY 替换为真实 Key"
                + "（本地联调可设置 rsdp.ai.mock.enabled=true 使用 Mock 模式）");
        }
    }

    /** 视觉和文本共用的计量客户端。 */
    @Bean
    public RestClient aiRestClient(com.rsdp.service.ai.AiCallLedger ledger) {
        return RestClient.builder()
            .baseUrl(baseUrl)
            .defaultHeader("Authorization", "Bearer " + apiKey)
            .defaultHeader("Content-Type", "application/json")
            .requestFactory(requestFactory(aiTimeoutSeconds))
            .requestInterceptor(new RetryInterceptor(aiMaxRetries,ledger))
            .build();
    }

    /** 独立凭据，复用计量与退避。 */
    @Bean
    public RestClient bookTextHttp(com.rsdp.service.ai.AiCallLedger ledger,
            @Value("${rsdp.ai.book-text.api-key:}") String key,
            @Value("${rsdp.ai.book-text.base-url:https://api.deepseek.com}") String url,
            @Value("${rsdp.ai.book-text.timeout:12}") int timeout) {
        return RestClient.builder().baseUrl(url)
            .defaultHeader("Authorization","Bearer "+key)
            .requestFactory(requestFactory(Math.clamp(timeout,1,30)))
            .requestInterceptor(new RetryInterceptor(1,ledger)).build();
    }

    /** 图片与文字向量的计量客户端。 */
    @Bean
    public RestClient embeddingRestClient(com.rsdp.service.ai.AiCallLedger ledger) {
        return RestClient.builder()
            .baseUrl(embeddingBaseUrl)
            .defaultHeader("Authorization", "Bearer " + apiKey)
            .defaultHeader("Content-Type", "application/json")
            .requestFactory(requestFactory(embeddingTimeoutSeconds))
            .requestInterceptor(new RetryInterceptor(embeddingMaxRetries,ledger))
            .build();
    }

    /**
     * AI 调用的 HTTP 请求工厂：使用 JDK 自带 {@link HttpClient}（java.net.http，内置连接池，
     * 连接按目标主机复用），替代每次新建 TCP 的 SimpleClientHttpRequestFactory；零新增依赖。
     *
     * @param timeoutSeconds 连接/读取超时（秒）
     * @return 支持连接池的请求工厂
     */
    private ClientHttpRequestFactory requestFactory(int timeoutSeconds) {
        Duration timeout = Duration.ofSeconds(timeoutSeconds);
        HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(timeout)
            .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(timeout);
        return new org.springframework.http.client.BufferingClientHttpRequestFactory(factory);
    }
}
