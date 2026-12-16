package com.yeogong.demo.userlog.metadata;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.MetaData;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter
public class MetaDataConverter implements AttributeConverter<MetaData, String> {

    private static final ObjectMapper mapper = new ObjectMapper();

    @Override
    public String convertToDatabaseColumn(MetaData attribute) {
        if (attribute == null) return null;
        try {
            return mapper.writeValueAsString(attribute);
        } catch (Exception e) {
            throw new RuntimeException("MetaData 직렬화 실패", e);
        }
    }

    @Override
    public MetaData convertToEntityAttribute(String dbData) {
        if (dbData == null) return null;
        try {
            return mapper.readValue(dbData, MetaData.class);
        } catch (Exception e) {
            throw new RuntimeException("MetaData 역직렬화 실패", e);
        }
    }
}
