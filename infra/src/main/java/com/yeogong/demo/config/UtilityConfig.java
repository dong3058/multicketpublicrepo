package com.yeogong.demo.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yeogong.demo.config.jackson.LenientLocalTimeDeserializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.LocalTime;


@Configuration
public class UtilityConfig {
    @Bean
    public ObjectMapper objectMapper() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        // task.md 2번 — LocalTime 요청 필드가 문자열뿐 아니라 {hour,minute,second,nano} 객체로
        // 와도 역직렬화되도록 JavaTimeModule의 기본 LocalTime 역직렬화를 덮어쓴다. 반드시
        // JavaTimeModule *뒤에* 등록해야 한다 — 같은 타입에 대해 나중에 등록한 모듈이 우선한다.
        SimpleModule lenientTimeModule = new SimpleModule("LenientTimeModule");
        lenientTimeModule.addDeserializer(LocalTime.class, new LenientLocalTimeDeserializer());
        objectMapper.registerModule(lenientTimeModule);
        objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return objectMapper;
    }
    @Bean
    public RestTemplate restTemplate(){
        return new RestTemplate();
    }
}
