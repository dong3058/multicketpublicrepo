package com.yeogong.demo.util.crypto;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * OAuth provider(구글/카카오/네이버/애플) refresh_token 컬럼 전용 암호화 키 — {@link PhoneEncryptor},
 * {@link AccountNumberEncryptor}와 동일하게 {@link AbstractFieldEncryptor}(AES-256-GCM)를 그대로
 * 재사용하되, 필드 카테고리별로 키를 분리한다는 기존 원칙에 따라 별도 키를 쓴다.
 */
@Component
public class OAuthRefreshTokenEncryptor extends AbstractFieldEncryptor {

    private static OAuthRefreshTokenEncryptor instance;

    @Value("${oauth.refresh-token.encryption.key}")
    private String base64Key;

    @PostConstruct
    public void init() {
        initKey(base64Key, "oauth.refresh-token.encryption.key");
        instance = this;
    }

    public static OAuthRefreshTokenEncryptor getInstance() {
        return instance;
    }
}
