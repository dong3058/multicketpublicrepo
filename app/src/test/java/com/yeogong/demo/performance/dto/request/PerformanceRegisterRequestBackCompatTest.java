package com.yeogong.demo.performance.dto.request;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * UtilityConfig#objectMapper()와 같은 설정(JavaTimeModule, WRITE_DATES_AS_TIMESTAMPS 비활성)으로,
 * 옛 클라이언트가 등록 요청(v1·v2)에 여전히 보내는 startDate·schedules 필드가 더 이상
 * 400(Unrecognized field)을 일으키지 않고 무시되는지 검증한다 — PerformanceUpdateRequest의
 * startDate·schedules와 같은 하위호환 패턴.
 */
class PerformanceRegisterRequestBackCompatTest {

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @Nested
    @DisplayName("v1 (PerformanceRegisterRequest)")
    class V1 {

        @Test
        @DisplayName("옛 클라이언트가 보내는 startDate·schedules 필드가 있어도 역직렬화가 실패하지 않는다")
        void deserialize_withLegacyFields_doesNotThrow() {
            String json = """
                    {
                      "title": "테스트 공연",
                      "venueName": "테스트 공연장",
                      "startDate": "2025-06-01T14:00:00",
                      "ticketOpenDate": "2025-05-01T10:00:00",
                      "genres": ["MUSICAL"],
                      "area": "SEOUL",
                      "isOpenRun": false,
                      "runTime": "2시간",
                      "ageLimit": 7,
                      "amount": 100,
                      "enableDates": ["2025-06-01T14:00:00"],
                      "schedules": [{"dayMask": 10, "time": "19:30:00"}],
                      "ticketInfos": [],
                      "inquiryContent": "문의",
                      "maxReservationPerPerson": 4
                    }
                    """;

            assertThatCode(() -> objectMapper.readValue(json, PerformanceRegisterRequest.class))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("startDate·schedules가 있어도 나머지 필드는 그대로 바인딩된다")
        void deserialize_withLegacyFields_othersFieldsBindCorrectly() throws Exception {
            String json = """
                    {
                      "title": "테스트 공연",
                      "venueName": "테스트 공연장",
                      "startDate": "2025-06-01T14:00:00",
                      "ticketOpenDate": "2025-05-01T10:00:00",
                      "genres": ["MUSICAL"],
                      "area": "SEOUL",
                      "isOpenRun": false,
                      "runTime": "2시간",
                      "ageLimit": 7,
                      "amount": 100,
                      "enableDates": ["2025-06-01T14:00:00"],
                      "schedules": [{"dayMask": 10, "time": "19:30:00"}],
                      "ticketInfos": [],
                      "inquiryContent": "문의",
                      "maxReservationPerPerson": 4
                    }
                    """;

            PerformanceRegisterRequest request = objectMapper.readValue(json, PerformanceRegisterRequest.class);

            assertThat(request.getTitle()).isEqualTo("테스트 공연");
            assertThat(request.getVenueName()).isEqualTo("테스트 공연장");
            assertThat(request.getAmount()).isEqualTo(100L);
            assertThat(request.getEnableDates()).hasSize(1);
        }

        @Test
        @DisplayName("startDate·schedules 없이도 여전히 역직렬화된다(신규 클라이언트 경로 유지)")
        void deserialize_withoutLegacyFields_stillWorks() {
            String json = """
                    {
                      "title": "테스트 공연",
                      "venueName": "테스트 공연장",
                      "ticketOpenDate": "2025-05-01T10:00:00",
                      "genres": ["MUSICAL"],
                      "area": "SEOUL",
                      "isOpenRun": false,
                      "runTime": "2시간",
                      "ageLimit": 7,
                      "amount": 100,
                      "enableDates": ["2025-06-01T14:00:00"],
                      "ticketInfos": [],
                      "inquiryContent": "문의",
                      "maxReservationPerPerson": 4
                    }
                    """;

            assertThatCode(() -> objectMapper.readValue(json, PerformanceRegisterRequest.class))
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("v2 (PerformanceRegisterRequestV2)")
    class V2 {

        @Test
        @DisplayName("옛 클라이언트가 보내는 startDate·schedules 필드가 있어도 역직렬화가 실패하지 않는다")
        void deserialize_withLegacyFields_doesNotThrow() {
            String json = """
                    {
                      "title": "테스트 공연",
                      "venueName": "테스트 공연장",
                      "startDate": "2025-06-01T14:00:00",
                      "ticketOpenDate": "2025-05-01T10:00:00",
                      "genres": ["MUSICAL"],
                      "region": "SEOUL",
                      "isOpenRun": false,
                      "runTime": "2시간",
                      "ageLimit": 7,
                      "amount": 100,
                      "enableDates": ["2025-06-01T14:00:00"],
                      "schedules": [{"dayMask": 10, "time": "19:30:00"}],
                      "ticketInfos": [],
                      "inquiryContent": "문의",
                      "maxReservationPerPerson": 4
                    }
                    """;

            assertThatCode(() -> objectMapper.readValue(json, PerformanceRegisterRequestV2.class))
                    .doesNotThrowAnyException();
        }
    }
}
