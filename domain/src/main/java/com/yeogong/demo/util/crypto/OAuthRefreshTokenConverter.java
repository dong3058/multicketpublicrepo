package com.yeogong.demo.util.crypto;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter
public class OAuthRefreshTokenConverter implements AttributeConverter<String, String> {

    @Override
    public String convertToDatabaseColumn(String attribute) {
        return OAuthRefreshTokenEncryptor.getInstance().encrypt(attribute);
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        return OAuthRefreshTokenEncryptor.getInstance().decrypt(dbData);
    }
}
