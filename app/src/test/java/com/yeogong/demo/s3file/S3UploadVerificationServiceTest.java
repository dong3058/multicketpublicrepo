package com.yeogong.demo.s3file;

import com.yeogong.demo.s3file.port.S3FilePort;
import com.yeogong.demo.s3file.service.S3ImageValidator;
import com.yeogong.demo.s3file.service.S3UploadVerificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 이미지 워커가 부르는 업로드 검증 결과 기록. 검증 기준 자체는 {@link S3ImageValidatorTest}가 보고, 여기서는 검증 결과에 따라
 * 포트의 어느 쪽(성공/실패 기록)을 부르는지와 일시 오류를 재시도 대상으로 올려 보내는지만 본다. 실제 UPDATE 쿼리는
 * {@code S3RepositoryAdvanceVerificationTest}가 실제 Postgres로 확인한다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("S3UploadVerificationService — 스토리지 파일 검증 결과를 s3_file에 기록")
class S3UploadVerificationServiceTest {

    private static final String KEY = "img/performance_poster/uuid.png";

    @Mock
    private S3FilePort s3FilePort;

    private S3UploadVerificationService service;

    @BeforeEach
    void setUp() {
        // 검증기는 실제 객체를 쓴다 — mock으로 바꾸면 "이미지가 아님"과 "읽기 끊김"의 예외 구분이 테스트에서 사라진다.
        S3ImageValidator validator = new S3ImageValidator();
        ReflectionTestUtils.setField(validator, "maxFileSize", 5L * 1024 * 1024);
        service = new S3UploadVerificationService(validator, s3FilePort);
    }

    private static byte[] noisyPng() {
        try {
            BufferedImage image = new BufferedImage(200, 300, BufferedImage.TYPE_INT_RGB);
            Random random = new Random(21);
            for (int x = 0; x < 200; x++) {
                for (int y = 0; y < 300; y++) {
                    image.setRGB(x, y, random.nextInt(0xFFFFFF));
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    @DisplayName("진짜 이미지면 markVerified를 부르고 true를 돌려준다(실패 기록은 하지 않는다)")
    void validImage_marksVerified() {
        when(s3FilePort.markVerified(KEY)).thenReturn(1);

        boolean result = service.verify(KEY, new ByteArrayInputStream(noisyPng()));

        assertThat(result).isTrue();
        verify(s3FilePort).markVerified(KEY);
        verify(s3FilePort, never()).markVerificationFailed(anyString(), anyString());
    }

    @Test
    @DisplayName("검증은 통과했지만 s3_file 행이 없는 키(갱신 0건)여도 예외 없이 true를 돌려준다")
    void validImage_noRow_stillTrue() {
        when(s3FilePort.markVerified(KEY)).thenReturn(0);

        boolean result = service.verify(KEY, new ByteArrayInputStream(noisyPng()));

        assertThat(result).isTrue();
        verify(s3FilePort, never()).markVerificationFailed(anyString(), anyString());
    }

    @Test
    @DisplayName("이미지가 아니면 예외 대신 검증기 사유와 함께 markVerificationFailed를 부르고 false를 돌려준다")
    void notAnImage_marksFailedWithReason() {
        byte[] content = "이것은 이미지가 아닙니다 - 위장 업로드".getBytes();

        boolean result = service.verify(KEY, new ByteArrayInputStream(content));

        assertThat(result).isFalse();
        verify(s3FilePort).markVerificationFailed(eq(KEY), contains("지원하지 않는 파일 형식"));
        verify(s3FilePort, never()).markVerified(any());
    }

    @Test
    @DisplayName("PNG 시그니처만 붙인 손상 파일도 실패로 기록하고 false를 돌려준다")
    void corruptedImage_marksFailed() {
        byte[] content = new byte[4_096];
        new Random(9).nextBytes(content);
        byte[] signature = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(signature, 0, content, 0, signature.length);

        boolean result = service.verify(KEY, new ByteArrayInputStream(content));

        assertThat(result).isFalse();
        verify(s3FilePort).markVerificationFailed(eq(KEY), contains("손상"));
        verify(s3FilePort, never()).markVerified(any());
    }

    @Test
    @DisplayName("스토리지 읽기가 도중에 끊기면 아무것도 기록하지 않고 UncheckedIOException을 올려 보낸다(메시지 재시도 대상)")
    void sourceReadFailure_propagatesWithoutRecording() {
        byte[] content = noisyPng();
        InputStream failing = new InputStream() {
            private int pos;

            @Override
            public int read() throws IOException {
                if (pos >= content.length / 2) {
                    throw new IOException("연결 끊김");
                }
                return content[pos++] & 0xFF;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (len == 0) {
                    return 0;
                }
                int limit = content.length / 2;
                if (pos >= limit) {
                    throw new IOException("연결 끊김");
                }
                int n = Math.min(len, limit - pos);
                System.arraycopy(content, pos, b, off, n);
                pos += n;
                return n;
            }
        };

        assertThatThrownBy(() -> service.verify(KEY, failing))
                .isInstanceOf(UncheckedIOException.class);

        verify(s3FilePort, never()).markVerified(any());
        verify(s3FilePort, never()).markVerificationFailed(any(), any());
    }

    @Test
    @DisplayName("성공 기록(DB 쓰기)이 실패하면 예외가 그대로 올라간다(메시지 재시도 대상)")
    void markVerifiedFails_propagates() {
        when(s3FilePort.markVerified(KEY)).thenThrow(new RuntimeException("DB 연결 끊김"));

        assertThatThrownBy(() -> service.verify(KEY, new ByteArrayInputStream(noisyPng())))
                .hasMessageContaining("DB 연결 끊김");
    }
}
