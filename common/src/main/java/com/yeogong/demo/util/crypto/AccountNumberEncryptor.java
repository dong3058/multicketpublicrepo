package com.yeogong.demo.util.crypto;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AccountNumberEncryptor extends AbstractFieldEncryptor {

    private static AccountNumberEncryptor instance;

    @Value("${account.encryption.key}")
    private String base64Key;

    @PostConstruct
    public void init() {
        initKey(base64Key, "account.encryption.key");
        instance = this;
    }

    public static AccountNumberEncryptor getInstance() {
        return instance;
    }
}
