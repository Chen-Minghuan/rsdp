package com.rsdp.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** 文字对照的地址、模型与凭据按渠道一起选择，未配置时仅保留本地规则。 */
@Component
public final class BookTextEndpoint {
    private final String model;
    private final String url;
    private final String key;

    /** 仅显式选择 66opc 时才使用网关地址和独立密钥，禁止跨渠道回退。 */
    public BookTextEndpoint(@Value("${rsdp.ai.book-text.provider:deepseek}") String provider,
                            @Value("${rsdp.ai.book-text.model:deepseek-flash}") String model,
                            @Value("${rsdp.ai.book-text.base-url:https://api.deepseek.com}") String directUrl,
                            @Value("${rsdp.ai.book-text.api-key:}") String directKey,
                            @Value("${rsdp.ai.book-text.opc66-api-key:}") String gatewayKey) {
        this.model = model;
        if ("66opc".equals(provider)) {
            url = "https://66opc.com/v1";
            key = "deepseek-v4.1-flash-1214".equals(model) ? gatewayKey : "";
        } else {
            url = directUrl;
            key = "deepseek".equals(provider) && ("deepseek-flash".equals(model) || "deepseek-v4-pro".equals(model))
                ? directKey : "";
        }
    }

    String url() { return url; }
    String key() { return key; }

    /** 请求、缓存和调用记录均使用实际模型 ID。 */
    public String model() { return model; }

    /** 渠道、模型与凭据均匹配时才可发送。 */
    public boolean ready() { return StringUtils.hasText(key); }
}
