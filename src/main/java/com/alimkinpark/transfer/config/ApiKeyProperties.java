package com.alimkinpark.transfer.config;

import com.alimkinpark.transfer.config.ApiKeyProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "app.security")
public record ApiKeyProperties(List<String> apiKeys) {

    public ApiKeyProperties {
        apiKeys = apiKeys == null ? List.of() : apiKeys.stream()
                .filter(k -> k != null && !k.isBlank())
                .toList();
    }
}
