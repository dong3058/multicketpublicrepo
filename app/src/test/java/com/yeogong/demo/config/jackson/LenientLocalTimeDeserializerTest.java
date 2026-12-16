package com.yeogong.demo.config.jackson;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yeogong.demo.performance.dto.request.EnableDatePreviewScheduleRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * task.md 2번 — LocalTime 요청 필드가 문자열/객체/숫자배열 어느 형태로 와도 동일하게
 * 역직렬화되는지 검증한다. UtilityConfig.objectMapper()와 동일한 순서(JavaTimeModule 등록 후
 * LenientTimeModule 등록)로 ObjectMapper를 직접 구성해, Spring 컨텍스트 없이도 실제 앱과
 * 동일한 역직렬화 동작을 검증할 수 있게 했다.
 */
class LenientLocalTimeDeserializerTest {

    private final ObjectMapper objectMapper = buildObjectMapper();

    private static ObjectMapper buildObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        SimpleModule lenientTimeModule = new SimpleModule("LenientTimeModule");
        lenientTimeModule.addDeserializer(LocalTime.class, new LenientLocalTimeDeserializer());
        mapper.registerModule(lenientTimeModule);
        return mapper;
    }

    @Test
    @DisplayName("\"19:30:00\" 문자열을 LocalTime으로 역직렬화한다")
    void parsesFullString() throws Exception {
        LocalTime result = objectMapper.readValue("\"19:30:00\"", LocalTime.class);
        assertThat(result).isEqualTo(LocalTime.of(19, 30, 0));
    }

    @Test
    @DisplayName("초가 생략된 \"19:30\" 문자열도 역직렬화한다")
    void parsesStringWithoutSeconds() throws Exception {
        LocalTime result = objectMapper.readValue("\"19:30\"", LocalTime.class);
        assertThat(result).isEqualTo(LocalTime.of(19, 30));
    }

    @Test
    @DisplayName("{hour,minute,second,nano} 객체 형태도 역직렬화한다 — 앱이 스펙대로 보내는 형태")
    void parsesObjectShape() throws Exception {
        String json = "{\"hour\":19,\"minute\":30,\"second\":0,\"nano\":0}";
        LocalTime result = objectMapper.readValue(json, LocalTime.class);
        assertThat(result).isEqualTo(LocalTime.of(19, 30, 0, 0));
    }

    @Test
    @DisplayName("객체 형태에서 second/nano가 생략되면 0으로 채운다")
    void parsesObjectShapeWithMissingOptionalFields() throws Exception {
        String json = "{\"hour\":9,\"minute\":5}";
        LocalTime result = objectMapper.readValue(json, LocalTime.class);
        assertThat(result).isEqualTo(LocalTime.of(9, 5));
    }

    @Test
    @DisplayName("[시,분,초,나노] 숫자 배열 형태도 여전히 역직렬화한다")
    void parsesArrayShape() throws Exception {
        LocalTime result = objectMapper.readValue("[19,30,15]", LocalTime.class);
        assertThat(result).isEqualTo(LocalTime.of(19, 30, 15));
    }

    @Test
    @DisplayName("숫자 등 지원하지 않는 형태는 명확한 예외를 던진다")
    void rejectsUnsupportedShape() {
        assertThatThrownBy(() -> objectMapper.readValue("12345", LocalTime.class))
                .isInstanceOf(Exception.class);
    }

    @Test
    @DisplayName("EnableDatePreviewScheduleRequest.time — 문자열/객체 두 형태 모두 실제 요청 DTO에 바인딩된다")
    void enableDatePreviewScheduleRequest_acceptsBothShapes() throws Exception {
        EnableDatePreviewScheduleRequest fromString = objectMapper.readValue(
                "{\"dayMask\":10,\"time\":\"19:30:00\"}", EnableDatePreviewScheduleRequest.class);
        EnableDatePreviewScheduleRequest fromObject = objectMapper.readValue(
                "{\"dayMask\":10,\"time\":{\"hour\":19,\"minute\":30,\"second\":0,\"nano\":0}}",
                EnableDatePreviewScheduleRequest.class);

        assertThat(fromString.getTime()).isEqualTo(LocalTime.of(19, 30));
        assertThat(fromObject.getTime()).isEqualTo(LocalTime.of(19, 30));
    }
}
