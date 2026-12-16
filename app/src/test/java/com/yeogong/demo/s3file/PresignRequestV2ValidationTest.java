package com.yeogong.demo.s3file;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.s3file.domain.S3RefType;
import com.yeogong.demo.s3file.dto.PresignRequestV2;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * v2 presign 요청 본문(JSON)의 Bean Validation — 컨트롤러의 {@code @Valid}가 400으로 바꾸는 입력 제약을 본다.
 * JSON 역직렬화도 실제 ObjectMapper로 거쳐, 요청이 multipart가 아니라 JSON 필드로 바인딩되는지 함께 확인한다.
 */
@DisplayName("PresignRequestV2 — 체크섬 형식·MIME 타입·크기·대상 유형 입력 검증")
class PresignRequestV2ValidationTest {

    private static final String VALID_CHECKSUM = "47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=";

    private static ValidatorFactory factory;
    private static Validator validator;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeAll
    static void setUpValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    private PresignRequestV2 parse(String checksum, String fileType, Object contentLength, String refType) throws Exception {
        StringBuilder json = new StringBuilder("{");
        appendField(json, "checksumSha256", checksum == null ? null : "\"" + checksum + "\"");
        appendField(json, "fileType", fileType == null ? null : "\"" + fileType + "\"");
        appendField(json, "contentLength", contentLength == null ? null : contentLength.toString());
        appendField(json, "s3RefType", refType == null ? null : "\"" + refType + "\"");
        json.append("}");
        return objectMapper.readValue(json.toString(), PresignRequestV2.class);
    }

    private void appendField(StringBuilder json, String name, String rawValue) {
        if (rawValue == null) {
            return;
        }
        if (json.length() > 1) {
            json.append(',');
        }
        json.append('"').append(name).append("\":").append(rawValue);
    }

    private Set<String> violatedFields(PresignRequestV2 request) {
        Set<ConstraintViolation<PresignRequestV2>> violations = validator.validate(request);
        return violations.stream()
                .map(v -> v.getPropertyPath().toString())
                .collect(java.util.stream.Collectors.toSet());
    }

    @Test
    @DisplayName("올바른 JSON 본문은 모든 필드가 바인딩되고 위반이 없다")
    void validRequest_noViolations() throws Exception {
        PresignRequestV2 request = parse(VALID_CHECKSUM, "image/png", 204_800L, "PERFORMANCE_POSTER");

        assertThat(violatedFields(request)).isEmpty();
        assertThat(request.getChecksumSha256()).isEqualTo(VALID_CHECKSUM);
        assertThat(request.getFileType()).isEqualTo("image/png");
        assertThat(request.getContentLength()).isEqualTo(204_800L);
        assertThat(request.getS3RefType()).isEqualTo(S3RefType.PERFORMANCE_POSTER);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU",      // 끝의 '=' 없음(43자)
            "47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU==",    // '=' 두 개(45자)
            "47DEQpj8HBSa-_TImW+5JCeuQeRkm5NMpJWZG3hSuFU=",     // URL-safe Base64 문자
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", // hex 표기
            "  "
    })
    @DisplayName("SHA-256 Base64(44자, '=' 하나로 끝남) 형식이 아니면 checksumSha256 위반")
    void invalidChecksum_violation(String checksum) throws Exception {
        PresignRequestV2 request = parse(checksum, "image/png", 1_024L, "PERFORMANCE_POSTER");

        assertThat(violatedFields(request)).contains("checksumSha256");
    }

    @Test
    @DisplayName("checksumSha256이 없으면 위반")
    void missingChecksum_violation() throws Exception {
        PresignRequestV2 request = parse(null, "image/png", 1_024L, "PERFORMANCE_POSTER");

        assertThat(violatedFields(request)).contains("checksumSha256");
    }

    @Test
    @DisplayName("fileType이 비어 있으면 위반")
    void blankFileType_violation() throws Exception {
        PresignRequestV2 request = parse(VALID_CHECKSUM, " ", 1_024L, "PERFORMANCE_POSTER");

        assertThat(violatedFields(request)).contains("fileType");
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L})
    @DisplayName("contentLength가 0 이하면 위반")
    void nonPositiveContentLength_violation(long contentLength) throws Exception {
        PresignRequestV2 request = parse(VALID_CHECKSUM, "image/png", contentLength, "PERFORMANCE_POSTER");

        assertThat(violatedFields(request)).contains("contentLength");
    }

    @Test
    @DisplayName("contentLength가 없으면 위반")
    void missingContentLength_violation() throws Exception {
        PresignRequestV2 request = parse(VALID_CHECKSUM, "image/png", null, "PERFORMANCE_POSTER");

        assertThat(violatedFields(request)).contains("contentLength");
    }

    @Test
    @DisplayName("s3RefType이 없으면 위반")
    void missingRefType_violation() throws Exception {
        PresignRequestV2 request = parse(VALID_CHECKSUM, "image/png", 1_024L, null);

        assertThat(violatedFields(request)).contains("s3RefType");
    }
}
