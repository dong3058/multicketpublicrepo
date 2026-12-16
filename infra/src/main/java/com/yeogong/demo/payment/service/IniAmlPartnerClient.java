package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.IniRequestId;
import com.yeogong.demo.payment.exception.IniAmlApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Set;

/**
 * KG이니시스 AML "정보등록"(POST {@code /rest/api/openmall/upsert}) 저수준 HTTP 클라이언트 — SDK 없이
 * {@link RestTemplate}로 직접 호출한다.
 * (https://manual.inicis.com/iniweb/opmall_aml.html#popup_110 "정보등록" 탭)
 *
 * <p>이니시스 프로토콜의 세부사항(요청 필드의 Base64 인코딩, userHash 생성, 요청 헤더)은 전부 이
 * 클래스 안에 캡슐화한다. 도메인 매핑(우리 서비스의 Member/BankCode → 이니시스 필드 대응)은 호출 측인
 * {@link PlatformPartnerClientService}의 책임이다 — 이 클래스는 이미 평문으로 채워진 값을 받아 인코딩만
 * 담당한다.</p>
 *
 * <p><b>userHash 스펙(확정, 이니시스 확인):</b> 해시 알고리즘 SHA-256, 대상 파라미터는
 * "날짜[YYYYMMDD] + idMerchant + base64 Decode(noAcct) + X-API-KEY"를 구분자 없이 그대로 이어붙인
 * 문자열이다. {@code noAcct} 자체가 평문 계좌번호를 Base64 인코딩한 값이므로 "base64 Decode(noAcct)"는
 * 결국 원본 평문 계좌번호와 같다 — {@link #buildUserHash}는 인코딩 이전의 원본 accountNumber를 그대로
 * 사용한다. 키는 X-API-KEY를 그대로 쓴다.</p>
 *
 * <p>필드 길이·허용 문자 규칙은 호출 측이 {@code PartnerFieldRules}로 미리 검사한다(Base64 대상 필드는 인코딩 후 길이
 * 기준).</p>
 */
@Slf4j
public class IniAmlPartnerClient {

    private static final String UPSERT_PATH = "/rest/api/openmall/upsert";
    // 정상처리 코드 — 매뉴얼 "지급대행 AML 코드 상세" 기준 SA01(서브몰 정보 등록 성공)·SA02(서브몰 정보 수정 성공).
    // UPD 성공은 SA02로 온다. "00"은 담당자가 전달한 두 자리 결과코드 표의 정상 코드라 함께 정상으로 본다.
    private static final Set<String> RESULT_CODES_SUCCESS = Set.of("SA01", "SA02", "00");
    private static final DateTimeFormatter HASH_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");
    // 응답 필드가 code/msg 외에 더 와도 실패하지 않게 모르는 필드는 무시한다.
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    // 로그·예외 메시지에 싣는 응답 본문 최대 길이 — HTML 오류 페이지가 통째로 오는 경우 대비.
    private static final int MAX_LOGGED_BODY_LENGTH = 1000;

    private final RestTemplate restTemplate;
    private final String baseUrl;
    private final String mid;
    private final String apiKey;

    public IniAmlPartnerClient(RestTemplate restTemplate, String baseUrl, String mid, String apiKey) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
        this.mid = mid;
        this.apiKey = apiKey;
    }

    /**
     * 파트너 정보 등록/수정/삭제 — svcDmlCd로 구분한다("INS"/"UPD"/"DEL").
     * 필드 자체의 암호화(Base64)/해시(userHash)/헤더 구성은 여기서 전부 처리하며, 평문 계좌번호는 이
     * 메서드 호출 이후 즉시 버려진다(로그에도 남기지 않는다).
     */
    IniAmlUpsertResponse upsert(IniAmlUpsertCommand command) {
        String userHash = buildUserHash(command.accountNumber());

        IniAmlUpsertRequest body = new IniAmlUpsertRequest(
                mid,
                command.idMall(),
                command.clId(),
                command.businessRegistrationNumber(),
                command.companyName(),
                encode(command.representativeName()),
                encode(command.accountHolderName()),
                command.bankCode(),
                encode(command.accountNumber()),
                encode(command.phoneNumber()),
                encode(command.email()),
                encode(command.birthDate()),
                command.svcDmlCd(),
                command.svcType(),
                userHash
        );

        String requestId = IniRequestId.generate();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.valueOf("application/json;charset=utf-8"));
        headers.add("X-Request-ID", requestId);
        headers.add("X-API-KEY", apiKey);

        // 요청 요약 — Base64 필드(실명·계좌·연락처·생년월일)는 평문과 다름없어 값 대신 인코딩 후 길이만 남긴다.
        log.info("[IniAmlPartnerClient] 정보등록 요청 — requestId={}, idMall={}, svcDmlCd={}, svcType={}, clId={}, cdBank={}, "
                        + "len(nmBoss/nmRegist/noAcct/noTel/noEmail/bthDt)={}/{}/{}/{}/{}/{}",
                requestId, body.idMall(), body.svcDmlCd(), body.svcType(), body.clId(), body.cdBank(),
                length(body.nmBoss()), length(body.nmRegist()), length(body.noAcct()), length(body.noTel()),
                length(body.noEmail()), length(body.bthDt()));

        ResponseEntity<String> raw;
        try {
            raw = restTemplate.exchange(
                    baseUrl + UPSERT_PATH, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
        } catch (RestClientResponseException e) {
            // 4xx/5xx — 상태 코드와 응답 본문이 원인을 알려 주므로 둘 다 남기고, 예외 메시지(inbox failure_reason)에도 싣는다.
            String responseBody = abbreviate(e.getResponseBodyAsString());
            log.error("[IniAmlPartnerClient] 정보등록 HTTP 오류 응답 — requestId={}, idMall={}, svcDmlCd={}, status={}, body={}",
                    requestId, command.idMall(), command.svcDmlCd(), e.getStatusCode().value(), responseBody);
            throw new IniAmlApiException("이니시스 정보등록 HTTP 오류: status=" + e.getStatusCode().value()
                    + ", body=" + responseBody + ", idMall=" + command.idMall() + ", requestId=" + requestId, e);
        } catch (RestClientException e) {
            log.error("[IniAmlPartnerClient] 정보등록 통신 실패 — requestId={}, idMall={}, svcDmlCd={}, reason={}",
                    requestId, command.idMall(), command.svcDmlCd(), e.getMessage(), e);
            throw new IniAmlApiException("이니시스 정보등록 통신 중 오류가 발생했습니다: " + e.getMessage()
                    + ", idMall=" + command.idMall() + ", requestId=" + requestId, e);
        }

        String responseBody = raw.getBody();
        log.info("[IniAmlPartnerClient] 정보등록 응답 — requestId={}, idMall={}, svcDmlCd={}, status={}, body={}",
                requestId, command.idMall(), command.svcDmlCd(), raw.getStatusCode().value(), abbreviate(responseBody));

        IniAmlUpsertResponse response = parse(responseBody);
        if (response == null) {
            throw new IniAmlApiException("이니시스 정보등록 응답을 해석할 수 없습니다: status=" + raw.getStatusCode().value()
                    + ", body=" + abbreviate(responseBody) + ", idMall=" + command.idMall() + ", requestId=" + requestId);
        }
        if (!RESULT_CODES_SUCCESS.contains(response.code())) {
            log.error("[IniAmlPartnerClient] 정보등록 실패 — requestId={}, idMall={}, svcDmlCd={}, code={}, msg={}",
                    requestId, command.idMall(), command.svcDmlCd(), response.code(), response.msg());
            throw new IniAmlApiException("이니시스 정보등록 실패: code=" + response.code() + ", msg=" + response.msg()
                    + ", idMall=" + command.idMall() + ", svcDmlCd=" + command.svcDmlCd() + ", requestId=" + requestId,
                    response.code());
        }
        return response;
    }

    /// 응답 본문을 {@link IniAmlUpsertResponse}로 읽는다 — 비었거나 JSON이 아니면 null(원문은 호출부가 이미 로그로 남겼다).
    private static IniAmlUpsertResponse parse(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readValue(responseBody, IniAmlUpsertResponse.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static String abbreviate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= MAX_LOGGED_BODY_LENGTH ? value : value.substring(0, MAX_LOGGED_BODY_LENGTH) + "...(생략)";
    }

    private static int length(String value) {
        return value == null ? 0 : value.length();
    }

    /// SHA-256("날짜[YYYYMMDD]" + idMerchant + base64 Decode(noAcct) + X-API-KEY) — 클래스 javadoc의
    /// "userHash 스펙(확정)" 참고.
    private String buildUserHash(String accountNumber) {
        // svcDmlCd="DEL"(파트너 삭제)은 PlatformPartnerClientService가 BusinessAuth에서 실제 계좌번호를
        // 조회해 채워 넣지만, 그 조회가 실패하는 방어적 상황(BusinessAuth 행을 못 찾음 등)까지 대비해
        // null이면 해시 입력에 문자열 "null"이 그대로 섞여 들어가지 않도록 빈 문자열로 대체한다.
        String accountNumberForHash = accountNumber == null ? "" : accountNumber;
        String raw = HASH_DATE_FORMAT.format(LocalDate.now()) + mid + accountNumberForHash + apiKey;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException e) {
            // 표준 JDK는 항상 SHA-256을 제공하므로 실무적으로 발생하지 않는다.
            throw new IllegalStateException("SHA-256 알고리즘을 사용할 수 없습니다.", e);
        }
    }

    private static String encode(String value) {
        if (value == null) {
            return null;
        }
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    /// 정보등록 요청 커맨드 — 전부 평문 값을 받는다(Base64 인코딩은 {@link IniAmlPartnerClient} 내부 책임).
    record IniAmlUpsertCommand(
            String idMall,
            String clId,
            String businessRegistrationNumber,
            String companyName,
            String representativeName,
            String accountHolderName,
            String bankCode,
            String accountNumber,
            String phoneNumber,
            String email,
            String birthDate,
            String svcDmlCd,
            String svcType
    ) {
    }

    /// 이니시스 정보등록 실제 요청 바디 — 필드명이 곧 API 스펙(idMerchant/idMall/... )이다.
    record IniAmlUpsertRequest(
            String idMerchant,
            String idMall,
            String clId,
            String noComp,
            String nmComp,
            String nmBoss,
            String nmRegist,
            String cdBank,
            String noAcct,
            String noTel,
            String noEmail,
            String bthDt,
            String svcDmlCd,
            String svcType,
            String userHash
    ) {
    }

    record IniAmlUpsertResponse(String code, String msg) {
    }
}
