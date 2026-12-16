package com.yeogong.demo.kopisrest.client;

import com.yeogong.demo.kopisrest.dto.KopisrestMonthlyRequest;
import com.yeogong.demo.kopisrest.dto.KopisrestRequest;
import com.yeogong.demo.kopisrest.dto.KopisrestResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.List;

/**
 * kopisrest(공연예술통합전산망 수신용 Web서비스) 저수준 HTTP 클라이언트 — SDK 없이 {@link RestTemplate}로
 * 직접 호출한다(kopisDev.pdf 3.2절 REST 클라이언트 가이드, {@code IniPayReqClient} 패턴과 동일한 구조).
 *
 * <p>응답 {@code statusCode}가 {@value #RESULT_CODE_SUCCESS}가 아니면 {@link KopisrestApiException}을
 * 던진다. 단 {@value #RESULT_CODE_ALREADY_TRANSMITTED}("이미 전송완료된 데이터")와
 * {@value #RESULT_CODE_ALREADY_EXISTS}("이미 존재하는 전문")는 멱등 성공으로 흡수한다 — KOPIS는 받아 처리했는데
 * 우리 쪽 SENT 기록이 커밋되기 전에 끊기면 그 청크가 재시작 때 다시 나가므로, "이미 받았다"는 응답은 성공으로
 * 봐야 한다({@code IniPayReqClient}의 {@code EH06} 중복 접수 처리와 동일한 사상). 같은 전문인데 내용이 다르면
 * KOPIS가 1013(기존 전문과 데이터 불일치)을 따로 주므로 1012는 "같은 전문을 이미 받았다"로 읽는다 — 1013은
 * 실제로 데이터가 어긋난 것이라 실패로 둔다. 성공/흡수 모두 실제 응답 코드를 돌려줘 전송 이력에 그대로 남긴다.</p>
 */
@Slf4j
public class KopisrestClient {

    private static final String TICKET_LIST_PATH = "/kopisrest/ticketList";
    private static final String DAILY_SUM_LIST_PATH = "/kopisrest/dailysumList";
    private static final String MONTHLY_SUM_LIST_PATH = "/kopisrest/monthlysumList";

    private static final String RESULT_CODE_SUCCESS = "0000";
    /** "이미 전송완료된 데이터입니다." — kopisDev.pdf [붙임 1] 응답 코드 12번. */
    private static final String RESULT_CODE_ALREADY_TRANSMITTED = "1020";
    /** "이미 존재하는 전문입니다." — 운영정책 [붙임 1] 응답 코드 ⑦. */
    private static final String RESULT_CODE_ALREADY_EXISTS = "1012";

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public KopisrestClient(RestTemplate restTemplate, String baseUrl) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
    }

    /** @return 성공으로 처리한 KOPIS 응답 코드(0000/1020/1012) */
    public String sendTicketList(KopisrestRequest<?> request) {
        return post(TICKET_LIST_PATH, request);
    }

    /** @return 성공으로 처리한 KOPIS 응답 코드(0000/1020/1012) */
    public String sendDailySumList(KopisrestRequest<?> request) {
        return post(DAILY_SUM_LIST_PATH, request);
    }

    /** @return 성공으로 처리한 KOPIS 응답 코드(0000/1020/1012) */
    public String sendMonthlySumList(KopisrestMonthlyRequest<?> request) {
        return post(MONTHLY_SUM_LIST_PATH, request);
    }

    private String post(String path, Object body) {
        // Content-Type을 JSON으로 못박는다 — jackson-dataformat-xml이 클래스패스에 있으면(domain 모듈 의존성)
        // RestTemplate이 헤더 없는 요청 본문을 XML 컨버터로 먼저 직렬화해 application/xml로 보내고, KOPIS는
        // 1004(지원하지 않는 컨텐트 타입)로 거절한다. 개발가이드 샘플도 Content-Type: application/json이다.
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        KopisrestResponse response;
        try {
            response = restTemplate.postForObject(baseUrl + path, new HttpEntity<>(body, headers), KopisrestResponse.class);
        } catch (RestClientException e) {
            throw new KopisrestApiException("[KopisrestClient] 통신 중 오류가 발생했습니다. path=" + path, e);
        }
        if (response == null) {
            throw new KopisrestApiException("[KopisrestClient] 응답이 비어 있습니다. path=" + path);
        }
        if (RESULT_CODE_SUCCESS.equals(response.statusCode())) {
            return response.statusCode();
        }
        if (RESULT_CODE_ALREADY_TRANSMITTED.equals(response.statusCode())
                || RESULT_CODE_ALREADY_EXISTS.equals(response.statusCode())) {
            log.info("[KopisrestClient] 이미 받은 전문({}) — 멱등 성공으로 처리. path={}, statusMsg={}",
                    response.statusCode(), path, response.statusMsg());
            return response.statusCode();
        }
        throw new KopisrestApiException("[KopisrestClient] 전송 실패 — path=" + path
                + ", statusCode=" + response.statusCode() + ", statusMsg=" + response.statusMsg());
    }
}
