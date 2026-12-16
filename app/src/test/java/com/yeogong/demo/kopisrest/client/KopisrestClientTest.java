package com.yeogong.demo.kopisrest.client;

import com.yeogong.demo.kopisrest.dto.KopisrestRequest;
import com.yeogong.demo.kopisrest.dto.KopisrestResponse;
import com.yeogong.demo.kopisrest.dto.TicketListItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * {@link KopisrestClient#sendTicketList} — statusCode 분기(0000 성공 / 1020 멱등 흡수 / 그 외 실패)
 * 검증. 세 메서드(ticketList/dailysumList/monthlysumList)가 동일한 {@code post()} 사설 로직을
 * 공유하므로 분기 검증은 sendTicketList 하나로 충분하다.
 */
@ExtendWith(MockitoExtension.class)
class KopisrestClientTest {

    @Mock
    private RestTemplate restTemplate;

    private KopisrestClient kopisrestClient;

    private static final String BASE_URL = "http://kopisrest.test";

    @BeforeEach
    void setUp() {
        kopisrestClient = new KopisrestClient(restTemplate, BASE_URL);
    }

    private KopisrestRequest<TicketListItem> request() {
        return KopisrestRequest.<TicketListItem>builder()
                .accessKey("key").totCnt(1).fromCnt(1).toCnt(1)
                .contextName("일별결제").gubun("01")
                .trnsmisBsnmCode("CODE").trnsmisBsnmNm("NAME")
                .trnsmisDate("20260310").ntssDate("20260310")
                .items(List.of())
                .build();
    }

    @Nested
    @DisplayName("statusCode 0000 — 정상 처리")
    class Success {
        @Test
        @DisplayName("예외 없이 반환한다")
        void success_doesNotThrow() {
            when(restTemplate.postForObject(eq(BASE_URL + "/kopisrest/ticketList"),
                    any(), eq(KopisrestResponse.class)))
                    .thenReturn(new KopisrestResponse("0000", "정상처리"));

            assertThat(kopisrestClient.sendTicketList(request())).isEqualTo("0000");
        }
    }

    @Nested
    @DisplayName("statusCode 1020 — 이미 전송완료된 데이터")
    class AlreadyTransmitted {
        @Test
        @DisplayName("예외 없이 멱등 성공으로 흡수한다")
        void alreadyTransmitted_isAbsorbedAsSuccess() {
            when(restTemplate.postForObject(eq(BASE_URL + "/kopisrest/ticketList"),
                    any(), eq(KopisrestResponse.class)))
                    .thenReturn(new KopisrestResponse("1020", "이미 전송완료된 데이터입니다."));

            assertThat(kopisrestClient.sendTicketList(request())).isEqualTo("1020");
        }
    }

    @Nested
    @DisplayName("statusCode 1012 — 이미 존재하는 전문")
    class AlreadyExists {
        @Test
        @DisplayName("KOPIS는 받았는데 우리 SENT 기록 전에 끊긴 청크의 재전송 — 예외 없이 멱등 성공으로 흡수하고 코드를 돌려준다")
        void alreadyExists_isAbsorbedAsSuccess() {
            when(restTemplate.postForObject(eq(BASE_URL + "/kopisrest/ticketList"),
                    any(), eq(KopisrestResponse.class)))
                    .thenReturn(new KopisrestResponse("1012", "이미 존재하는 전문입니다."));

            assertThat(kopisrestClient.sendTicketList(request())).isEqualTo("1012");
        }

        @Test
        @DisplayName("1013(기존 전문과 데이터 불일치)은 실제로 데이터가 어긋난 것이라 실패로 던진다")
        void dataMismatch_throwsApiException() {
            when(restTemplate.postForObject(eq(BASE_URL + "/kopisrest/ticketList"),
                    any(), eq(KopisrestResponse.class)))
                    .thenReturn(new KopisrestResponse("1013", "기존전문과 데이터가 일치하지 않습니다."));

            assertThatThrownBy(() -> kopisrestClient.sendTicketList(request()))
                    .isInstanceOf(KopisrestApiException.class)
                    .hasMessageContaining("1013");
        }
    }

    @Nested
    @DisplayName("그 외 실패")
    class Failure {
        @Test
        @DisplayName("statusCode가 0000/1020/1012가 아니면 KopisrestApiException을 던진다")
        void otherStatusCode_throwsApiException() {
            when(restTemplate.postForObject(eq(BASE_URL + "/kopisrest/ticketList"),
                    any(), eq(KopisrestResponse.class)))
                    .thenReturn(new KopisrestResponse("1002", "데이터 형식이 맞지 않습니다."));

            assertThatThrownBy(() -> kopisrestClient.sendTicketList(request()))
                    .isInstanceOf(KopisrestApiException.class)
                    .hasMessageContaining("1002");
        }

        @Test
        @DisplayName("응답이 null이면 KopisrestApiException을 던진다")
        void nullResponse_throwsApiException() {
            when(restTemplate.postForObject(eq(BASE_URL + "/kopisrest/ticketList"),
                    any(), eq(KopisrestResponse.class)))
                    .thenReturn(null);

            assertThatThrownBy(() -> kopisrestClient.sendTicketList(request()))
                    .isInstanceOf(KopisrestApiException.class);
        }

        @Test
        @DisplayName("HTTP 통신 자체가 실패하면 KopisrestApiException으로 감싸 던진다")
        void restClientException_wrapsIntoApiException() {
            ResourceAccessException networkFailure = new ResourceAccessException("연결 타임아웃");
            when(restTemplate.postForObject(eq(BASE_URL + "/kopisrest/ticketList"),
                    any(), eq(KopisrestResponse.class)))
                    .thenThrow(networkFailure);

            assertThatThrownBy(() -> kopisrestClient.sendTicketList(request()))
                    .isInstanceOf(KopisrestApiException.class)
                    .hasCause(networkFailure);
        }
    }

    @Nested
    @DisplayName("요청 형식 — 실제 RestTemplate")
    class RequestFormat {
        @Test
        @DisplayName("jackson-dataformat-xml이 클래스패스에 있어도 본문을 JSON(application/json)으로 보낸다 — XML이면 KOPIS가 1004로 거절")
        void sendsJsonContentType() {
            RestTemplate realRestTemplate = new RestTemplate();
            MockRestServiceServer server = MockRestServiceServer.bindTo(realRestTemplate).build();
            server.expect(requestTo(BASE_URL + "/kopisrest/ticketList"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE))
                    .andExpect(jsonPath("$.accessKey").value("key"))
                    .andExpect(jsonPath("$.gubun").value("01"))
                    .andRespond(withSuccess("{\"statusCode\":\"0000\",\"statusMsg\":\"정상처리\"}", MediaType.APPLICATION_JSON));

            String statusCode = new KopisrestClient(realRestTemplate, BASE_URL).sendTicketList(request());

            assertThat(statusCode).isEqualTo("0000");
            server.verify();
        }
    }
}
