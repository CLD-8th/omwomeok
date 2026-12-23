package com.example.omwomeok.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** app.jwt.* 설정. secret 은 JWT_SECRET (ExternalSecret 이 만든 Secret) 에서 옴. */
@ConfigurationProperties("app.jwt")
public record JwtProperties(String secret, @DefaultValue("60") long ttlMinutes) {
}
