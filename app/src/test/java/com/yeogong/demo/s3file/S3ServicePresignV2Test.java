package com.yeogong.demo.s3file;

import com.yeogong.demo.s3file.domain.FileType;
import com.yeogong.demo.s3file.domain.S3RefType;
import com.yeogong.demo.s3file.domain.entitiy.S3File;
import com.yeogong.demo.s3file.dto.PresignRequestV2;
import com.yeogong.demo.s3file.dto.PresignResponseV2;
import com.yeogong.demo.s3file.port.FileUploadUrlIssuer;
import com.yeogong.demo.s3file.port.S3FilePort;
import com.yeogong.demo.s3file.service.S3ImageValidator;
import com.yeogong.demo.s3file.service.S3Service;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * v2 presign 발급 — 파일 없이 클라이언트가 신고한 SHA-256·MIME 타입·크기를 그대로 서명에 넣는지 본다.
 * 저장소·스토리지 서명은 포트 위임뿐이라 mock으로 확인한다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("S3Service.providePresignUrlV2 — 신고값으로 presigned PUT URL 발급")
class S3ServicePresignV2Test {

    private static final String CDN = "cdn.example.com";
    private static final String CHECKSUM = "47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=";
    private static final long MAX_FILE_SIZE = 5L * 1024 * 1024;

    @Mock private FileUploadUrlIssuer fileUploadUrlIssuer;
    @Mock private S3FilePort s3FilePort;

    private S3Service s3Service;

    @BeforeEach
    void setUp() {
        S3ImageValidator validator = new S3ImageValidator();
        ReflectionTestUtils.setField(validator, "maxFileSize", MAX_FILE_SIZE);
        s3Service = new S3Service(fileUploadUrlIssuer, s3FilePort, validator);
        ReflectionTestUtils.setField(s3Service, "cdnUrl", CDN);
    }

    private static PresignRequestV2 request(String mimeType, Long contentLength, S3RefType refType) {
        PresignRequestV2 request = new PresignRequestV2();
        ReflectionTestUtils.setField(request, "checksumSha256", CHECKSUM);
        ReflectionTestUtils.setField(request, "fileType", mimeType);
        ReflectionTestUtils.setField(request, "contentLength", contentLength);
        ReflectionTestUtils.setField(request, "s3RefType", refType);
        return request;
    }

    @Test
    @DisplayName("신고한 MIME 타입·크기·체크섬을 그대로 서명에 넣고, 응답에 같은 체크섬과 CDN URL을 돌려준다")
    void issuesUrlWithDeclaredValues() {
        when(fileUploadUrlIssuer.issuePutUrl(anyString(), anyString(), eq(204_800L), eq(CHECKSUM)))
                .thenReturn("https://storage.example.com/signed");

        PresignResponseV2 response = s3Service.providePresignUrlV2(
                request("image/png", 204_800L, S3RefType.PERFORMANCE_POSTER));

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(fileUploadUrlIssuer).issuePutUrl(keyCaptor.capture(), eq(FileType.PNG.getMimeType()),
                eq(204_800L), eq(CHECKSUM));
        String key = keyCaptor.getValue();
        assertThat(key)
                .startsWith(FileType.PNG.getFolderName() + "/performance_poster/")
                .endsWith("." + FileType.PNG.getExtension());

        assertThat(response.getPresignUrl()).isEqualTo("https://storage.example.com/signed");
        assertThat(response.getCdnUrl()).isEqualTo("https://" + CDN + "/" + key);
        assertThat(response.getChecksumSha256()).isEqualTo(CHECKSUM);
    }

    @Test
    @DisplayName("서명한 key와 같은 key·refType으로 s3_file 행을 먼저 등록한다")
    void registersS3FileWithSameKey() {
        when(fileUploadUrlIssuer.issuePutUrl(anyString(), anyString(), eq(1_024L), eq(CHECKSUM)))
                .thenReturn("https://storage.example.com/signed");

        s3Service.providePresignUrlV2(request("image/jpeg", 1_024L, S3RefType.PERFORMANCE_POSTER));

        ArgumentCaptor<S3File> fileCaptor = ArgumentCaptor.forClass(S3File.class);
        verify(s3FilePort).save(fileCaptor.capture());
        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(fileUploadUrlIssuer).issuePutUrl(keyCaptor.capture(), eq(FileType.JPEG.getMimeType()),
                eq(1_024L), eq(CHECKSUM));

        S3File saved = fileCaptor.getValue();
        assertThat(saved.getKey()).isEqualTo(keyCaptor.getValue());
        assertThat(saved.getRefType()).isEqualTo(S3RefType.PERFORMANCE_POSTER);
        assertThat(saved.isUpdated()).isFalse();
        assertThat(saved.isVerificationFailed()).isFalse();
    }

    @Test
    @DisplayName("5MB를 넘는 크기를 신고하면 s3_file 등록·URL 발급 없이 거부한다")
    void oversized_rejectedBeforeRegistering() {
        assertThatThrownBy(() -> s3Service.providePresignUrlV2(
                request("image/png", MAX_FILE_SIZE + 1, S3RefType.PERFORMANCE_POSTER)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("사이즈");

        verifyNoInteractions(s3FilePort, fileUploadUrlIssuer);
    }

    @Test
    @DisplayName("지원하지 않는 MIME 타입을 신고하면 s3_file 등록·URL 발급 없이 거부한다")
    void unsupportedMime_rejectedBeforeRegistering() {
        assertThatThrownBy(() -> s3Service.providePresignUrlV2(
                request("image/gif", 1_024L, S3RefType.PERFORMANCE_POSTER)))
                .isInstanceOf(RuntimeException.class);

        verifyNoInteractions(s3FilePort, fileUploadUrlIssuer);
    }

    @Test
    @DisplayName("크기 0을 신고하면 거부한다")
    void zeroSize_rejected() {
        assertThatThrownBy(() -> s3Service.providePresignUrlV2(
                request("image/png", 0L, S3RefType.PERFORMANCE_POSTER)))
                .isInstanceOf(IllegalArgumentException.class);

        verify(s3FilePort, org.mockito.Mockito.never()).save(any(S3File.class));
    }
}
