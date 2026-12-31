package com.peilian.user.internal.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 鉴权配置（application.yml 的 {@code peilian.security.jwt.*}）。
 * secret 必填且 UTF-8 字节数 >= 32（HS256）；accessTtl / refreshTtl 支持 30m、7d 写法。
 */
@Component
@ConfigurationProperties(prefix = "peilian.security.jwt")
public class JwtProperties {

    private String secret;

    private String issuer = "peilian";

    private Duration accessTtl = Duration.ofMinutes(30);

    private Duration refreshTtl = Duration.ofDays(7);

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public Duration getAccessTtl() {
        return accessTtl;
    }

    public void setAccessTtl(Duration accessTtl) {
        this.accessTtl = accessTtl;
    }

    public Duration getRefreshTtl() {
        return refreshTtl;
    }

    public void setRefreshTtl(Duration refreshTtl) {
        this.refreshTtl = refreshTtl;
    }
}
