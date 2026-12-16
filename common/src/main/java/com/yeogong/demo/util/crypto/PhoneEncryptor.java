package com.yeogong.demo.util.crypto;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PhoneEncryptor extends AbstractFieldEncryptor {

    private static PhoneEncryptor instance;

    @Value("${phone.encryption.key}")
    private String base64Key;

    @PostConstruct
    public void init() {
        initKey(base64Key, "phone.encryption.key");
        instance = this;
    }

    public static PhoneEncryptor getInstance() {
        return instance;
    }
}
