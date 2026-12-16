package com.yeogong.demo.s3file;

import com.yeogong.demo.s3file.domain.FileType;
import com.yeogong.demo.s3file.dto.ValidatedImage;
import com.yeogong.demo.s3file.service.S3ImageValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("S3ImageValidator — presign 발급 전 이미지 검증(매직바이트/2:3 비율/용량)")
class S3ImageValidatorTest {

    private static final long MAX_FILE_SIZE = 5L * 1024 * 1024; // 5MB

    private S3ImageValidator validator;

    @BeforeEach
    void setUp() {
        validator = new S3ImageValidator();
        ReflectionTestUtils.setField(validator, "maxFileSize", MAX_FILE_SIZE);
    }

    private static byte[] generateImage(int width, int height, String formatName) {
        try {
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, formatName, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Nested
    @DisplayName("정상 케이스")
    class Valid {

        @Test
        @DisplayName("2:3 비율 PNG는 통과하고 FileType.PNG를 반환한다")
        void validPng_passes() {
            byte[] content = generateImage(800, 1200, "png");
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            FileType result = validator.validate(file);

            assertThat(result).isEqualTo(FileType.PNG);
        }

        @Test
        @DisplayName("2:3 비율 JPEG는 통과하고 FileType.JPEG를 반환한다")
        void validJpeg_passes() {
            byte[] content = generateImage(400, 600, "jpg");
            MockMultipartFile file = new MockMultipartFile("file", "poster.jpg", "image/jpeg", content);

            FileType result = validator.validate(file);

            assertThat(result).isEqualTo(FileType.JPEG);
        }

        @Test
        @DisplayName("TwelveMonkeys WebP 리더가 ImageIO에 정상 등록되어 있다")
        void webpReaderRegistered() {
            assertThat(ImageIO.getImageReadersByMIMEType("image/webp").hasNext()).isTrue();
        }
    }

    @Nested
    @DisplayName("거부 케이스")
    class Invalid {

        // 2:3 비율 제한 해제로 비활성화. checkRatio 복구 시 함께 주석 해제.
        // @Test
        // @DisplayName("2:3 비율에서 벗어난 이미지는 거부된다")
        // void wrongRatio_rejected() {
        //     byte[] content = generateImage(500, 500, "png"); // 1:1
        //     MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);
        //
        //     assertThatThrownBy(() -> validator.validate(file))
        //             .isInstanceOf(RuntimeException.class)
        //             .hasMessageContaining("비율");
        // }

        @Test
        @DisplayName("5MB를 초과하는 파일은 내용 검사 전에 거부된다")
        void oversizedFile_rejected() {
            byte[] content = new byte[(int) MAX_FILE_SIZE + 1];
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            assertThatThrownBy(() -> validator.validate(file))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("사이즈");
        }

        @Test
        @DisplayName("이미지가 아닌 파일(매직바이트 불일치)은 거부된다")
        void notAnImage_rejected() {
            byte[] content = "이것은 이미지가 아닙니다".getBytes();
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            assertThatThrownBy(() -> validator.validate(file))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("지원하지 않는 파일 형식");
        }

        @Test
        @DisplayName("빈 파일은 거부된다")
        void emptyFile_rejected() {
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", new byte[0]);

            assertThatThrownBy(() -> validator.validate(file))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("비어");
        }
    }

    @Nested
    @DisplayName("validateWithChecksum — 매직바이트 검증과 SHA-256을 한 번에 계산")
    class WithChecksum {

        // 단색 이미지는 압축돼 버퍼보다 작아지므로, 픽셀마다 다른 값을 넣어 여러 번 읽어야 하는 크기로 만든다.
        private byte[] generateNoisyPng(int width, int height) {
            try {
                BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                Random random = new Random(42);
                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {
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

        private String expectedSha256(byte[] content) throws NoSuchAlgorithmException {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(content));
        }

        @Test
        @DisplayName("버퍼(8KB)보다 큰 PNG도 형식·전체 길이·SHA-256이 파일 내용과 일치한다")
        void largePng_checksumMatchesContent() throws Exception {
            byte[] content = generateNoisyPng(200, 300);
            assertThat(content.length).isGreaterThan(8 * 1024);
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            ValidatedImage result = validator.validateWithChecksum(file);

            assertThat(result.fileType()).isEqualTo(FileType.PNG);
            assertThat(result.contentLength()).isEqualTo(content.length);
            assertThat(result.checksumSha256()).isEqualTo(expectedSha256(content));
        }

        @Test
        @DisplayName("닫힌 뒤 읽으면 실패하는 원본 스트림(실제 multipart 임시 파일)에서도 끝까지 읽어 체크섬을 계산한다")
        void closeSensitiveStream_doesNotCloseSourceEarly() throws Exception {
            // ByteArrayInputStream은 close() 뒤에도 읽히므로, 디코더가 끝까지 읽은 뒤 원본이 닫히는 문제를 숨긴다.
            // FileInputStream처럼 close() 뒤 읽기에 "Stream Closed"를 던지는 스트림으로 재현한다.
            byte[] content = generateNoisyPng(200, 300);
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content) {
                @Override
                public InputStream getInputStream() {
                    return new ByteArrayInputStream(content) {
                        private boolean closed;

                        @Override
                        public void close() {
                            closed = true;
                        }

                        @Override
                        public synchronized int read(byte[] b, int off, int len) {
                            if (closed) {
                                throw new IllegalStateException("Stream Closed");
                            }
                            return super.read(b, off, len);
                        }

                        @Override
                        public synchronized int read() {
                            if (closed) {
                                throw new IllegalStateException("Stream Closed");
                            }
                            return super.read();
                        }
                    };
                }
            };

            ValidatedImage result = validator.validateWithChecksum(file);

            assertThat(result.contentLength()).isEqualTo(content.length);
            assertThat(result.checksumSha256()).isEqualTo(expectedSha256(content));
        }

        @Test
        @DisplayName("JPEG도 형식을 판정하고 체크섬을 계산한다")
        void jpeg_checksumMatchesContent() throws Exception {
            byte[] content = generateImage(400, 600, "jpg");
            MockMultipartFile file = new MockMultipartFile("file", "poster.jpg", "image/jpeg", content);

            ValidatedImage result = validator.validateWithChecksum(file);

            assertThat(result.fileType()).isEqualTo(FileType.JPEG);
            assertThat(result.checksumSha256()).isEqualTo(expectedSha256(content));
        }

        @Test
        @DisplayName("이미지가 아닌 파일은 체크섬 계산 전에 거부된다")
        void notAnImage_rejected() {
            byte[] content = "이것은 이미지가 아닙니다".getBytes();
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            assertThatThrownBy(() -> validator.validateWithChecksum(file))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("지원하지 않는 파일 형식");
        }

        @Test
        @DisplayName("5MB를 초과하는 파일은 읽기 전에 거부된다")
        void oversizedFile_rejected() {
            byte[] content = new byte[(int) MAX_FILE_SIZE + 1];
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            assertThatThrownBy(() -> validator.validateWithChecksum(file))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("사이즈");
        }

        @Test
        @DisplayName("빈 파일은 거부된다")
        void emptyFile_rejected() {
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", new byte[0]);

            assertThatThrownBy(() -> validator.validateWithChecksum(file))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("비어");
        }
    }

    @Nested
    @DisplayName("validateWithChecksum — 전체 디코딩 검증·해상도 제한·SHA-256 스트림 합류")
    class FullDecode {

        private byte[] noisyPng(int width, int height) {
            try {
                BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                Random random = new Random(7);
                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {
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

        // 1비트 이미지는 해상도가 커도 테스트 힙을 거의 쓰지 않고, 압축 결과도 작다.
        private byte[] binaryPng(int width, int height) {
            try {
                BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageIO.write(image, "png", out);
                return out.toByteArray();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        private String sha256(byte[] content) throws NoSuchAlgorithmException {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(content));
        }

        // getSize()가 실제 스트림 길이와 다르게 보고되는 업로드를 흉내 낸다.
        private MockMultipartFile fileReportingSize(byte[] content, long reportedSize) {
            return new MockMultipartFile("file", "poster.png", "image/png", content) {
                @Override
                public long getSize() {
                    return reportedSize;
                }

                @Override
                public boolean isEmpty() {
                    return false;
                }
            };
        }

        @Test
        @DisplayName("이미지 끝 표식(IEND) 뒤에 붙은 바이트까지 체크섬·길이에 포함한다")
        void trailingBytesAfterImageEnd_includedInChecksum() throws Exception {
            byte[] png = noisyPng(200, 300);
            byte[] trailer = new byte[20_000];
            new Random(1).nextBytes(trailer);
            byte[] content = new byte[png.length + trailer.length];
            System.arraycopy(png, 0, content, 0, png.length);
            System.arraycopy(trailer, 0, content, png.length, trailer.length);
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            ValidatedImage result = validator.validateWithChecksum(file);

            assertThat(result.fileType()).isEqualTo(FileType.PNG);
            assertThat(result.contentLength()).isEqualTo(content.length);
            assertThat(result.checksumSha256()).isEqualTo(sha256(content));
        }

        @Test
        @DisplayName("한 변 8000픽셀(경계값) PNG는 통과한다")
        void maxDimensionBoundary_passes() throws Exception {
            byte[] content = binaryPng(8_000, 2);
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            ValidatedImage result = validator.validateWithChecksum(file);

            assertThat(result.fileType()).isEqualTo(FileType.PNG);
            assertThat(result.checksumSha256()).isEqualTo(sha256(content));
        }

        @Test
        @DisplayName("PNG 시그니처 뒤가 이미지 데이터가 아닌 위장 파일은 거부된다")
        void pngSignatureWithGarbage_rejected() {
            byte[] content = new byte[4_096];
            new Random(3).nextBytes(content);
            byte[] signature = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
            System.arraycopy(signature, 0, content, 0, signature.length);
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            assertThatThrownBy(() -> validator.validateWithChecksum(file))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("손상");
        }

        @Test
        @DisplayName("픽셀 데이터 중간이 잘린 PNG는 거부된다")
        void truncatedPng_rejected() {
            byte[] png = noisyPng(200, 300);
            byte[] content = java.util.Arrays.copyOf(png, png.length / 2);
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            assertThatThrownBy(() -> validator.validateWithChecksum(file))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("손상");
        }

        @Test
        @DisplayName("한 변이 8000픽셀을 넘는 이미지는 해상도 제한으로 거부된다")
        void dimensionOverLimit_rejected() {
            byte[] content = binaryPng(8_001, 1);
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            assertThatThrownBy(() -> validator.validateWithChecksum(file))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("해상도");
        }

        @Test
        @DisplayName("한 변은 8000 이하여도 전체 픽셀 수가 2400만을 넘으면 거부된다")
        void pixelCountOverLimit_rejected() {
            byte[] content = binaryPng(5_000, 5_000); // 2500만 픽셀
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content);

            assertThatThrownBy(() -> validator.validateWithChecksum(file))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("해상도");
        }

        @Test
        @DisplayName("getSize()가 작게 보고돼도 실제 스트림이 상한을 넘으면 크기 오류로 거부된다")
        void streamExceedsLimitDespiteSmallReportedSize_rejected() {
            byte[] content = noisyPng(200, 300);
            assertThat(content.length).isGreaterThan(10 * 1024);
            ReflectionTestUtils.setField(validator, "maxFileSize", 4L * 1024);
            MockMultipartFile file = fileReportingSize(content, 100);

            assertThatThrownBy(() -> validator.validateWithChecksum(file))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("사이즈");
        }

        @Test
        @DisplayName("실제로 읽은 길이가 getSize()와 다르면 거부된다")
        void readLengthDiffersFromReportedSize_rejected() {
            byte[] content = noisyPng(200, 300);
            MockMultipartFile file = fileReportingSize(content, content.length + 1L);

            assertThatThrownBy(() -> validator.validateWithChecksum(file))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("파일을 읽을 수 없습니다");
        }

        @Test
        @DisplayName("multipart 원본 스트림이 읽기 도중 끊기면 '손상' 대신 '파일을 읽을 수 없습니다'로 거부한다")
        void sourceReadFailure_rejectedAsUnreadable() {
            byte[] content = noisyPng(200, 300);
            MockMultipartFile file = new MockMultipartFile("file", "poster.png", "image/png", content) {
                @Override
                public InputStream getInputStream() {
                    return new FailingAfterInputStream(content, content.length / 2);
                }
            };

            assertThatThrownBy(() -> validator.validateWithChecksum(file))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("파일을 읽을 수 없습니다");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  v2 presign — 파일 없이 신고된 형식·크기만 검증
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("validateDeclaredUpload — 신고된 MIME 타입·크기만으로 presign 발급 여부 판정")
    class DeclaredUpload {

        @Test
        @DisplayName("image/png와 5MB 이하 크기면 FileType.PNG를 돌려준다")
        void png_passes() {
            assertThat(validator.validateDeclaredUpload("image/png", 204_800L)).isEqualTo(FileType.PNG);
        }

        @Test
        @DisplayName("image/jpeg면 FileType.JPEG를 돌려준다")
        void jpeg_passes() {
            assertThat(validator.validateDeclaredUpload("image/jpeg", 1_024L)).isEqualTo(FileType.JPEG);
        }

        @Test
        @DisplayName("크기가 정확히 5MB(경계값)면 통과한다")
        void exactlyMaxSize_passes() {
            assertThat(validator.validateDeclaredUpload("image/png", MAX_FILE_SIZE)).isEqualTo(FileType.PNG);
        }

        @Test
        @DisplayName("5MB를 1바이트라도 넘으면 크기 오류로 거부한다")
        void overMaxSize_rejected() {
            assertThatThrownBy(() -> validator.validateDeclaredUpload("image/png", MAX_FILE_SIZE + 1))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("사이즈");
        }

        @Test
        @DisplayName("크기가 0이면 빈 파일로 거부한다")
        void zeroSize_rejected() {
            assertThatThrownBy(() -> validator.validateDeclaredUpload("image/png", 0L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("비어");
        }

        @Test
        @DisplayName("크기가 음수면 빈 파일로 거부한다")
        void negativeSize_rejected() {
            assertThatThrownBy(() -> validator.validateDeclaredUpload("image/png", -1L))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("비어");
        }

        @Test
        @DisplayName("지원하지 않는 MIME 타입(image/gif)은 거부한다")
        void unsupportedMimeType_rejected() {
            assertThatThrownBy(() -> validator.validateDeclaredUpload("image/gif", 1_024L))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  이미지 워커 — 스토리지에 올라간 파일을 끝까지 읽어 검증
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("validateStoredImage — 스토리지 파일 전체 디코딩 검증, 읽기 끊김은 재시도 대상으로 구분")
    class StoredImage {

        private byte[] noisyPng(int width, int height) {
            try {
                BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                Random random = new Random(11);
                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {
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

        private String sha256(byte[] content) throws NoSuchAlgorithmException {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(content));
        }

        @Test
        @DisplayName("정상 PNG는 형식·전체 길이·SHA-256이 파일 내용과 일치한다")
        void validPng_passes() throws Exception {
            byte[] content = noisyPng(200, 300);

            ValidatedImage result = validator.validateStoredImage(new ByteArrayInputStream(content));

            assertThat(result.fileType()).isEqualTo(FileType.PNG);
            assertThat(result.contentLength()).isEqualTo(content.length);
            assertThat(result.checksumSha256()).isEqualTo(sha256(content));
        }

        @Test
        @DisplayName("정상 JPEG도 통과한다")
        void validJpeg_passes() {
            byte[] content = generateImage(400, 600, "jpg");

            ValidatedImage result = validator.validateStoredImage(new ByteArrayInputStream(content));

            assertThat(result.fileType()).isEqualTo(FileType.JPEG);
            assertThat(result.contentLength()).isEqualTo(content.length);
        }

        @Test
        @DisplayName("이미지가 아닌 파일은 IllegalArgumentException(실패 확정)으로 거부한다")
        void notAnImage_rejected() {
            byte[] content = "이것은 이미지가 아닙니다 - 충분히 긴 텍스트".getBytes();

            assertThatThrownBy(() -> validator.validateStoredImage(new ByteArrayInputStream(content)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("지원하지 않는 파일 형식");
        }

        @Test
        @DisplayName("12바이트보다 짧은 파일은 형식 판정 불가로 거부한다")
        void shorterThanMagicBytes_rejected() {
            assertThatThrownBy(() -> validator.validateStoredImage(new ByteArrayInputStream(new byte[5])))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("지원하지 않는 파일 형식");
        }

        @Test
        @DisplayName("PNG 시그니처만 붙인 위장 파일은 손상으로 거부한다")
        void disguisedPng_rejected() {
            byte[] content = new byte[4_096];
            new Random(5).nextBytes(content);
            byte[] signature = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
            System.arraycopy(signature, 0, content, 0, signature.length);

            assertThatThrownBy(() -> validator.validateStoredImage(new ByteArrayInputStream(content)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("손상");
        }

        @Test
        @DisplayName("중간이 잘린 PNG(정상적으로 끝난 짧은 스트림)는 손상으로 거부한다 — 읽기 오류가 아니므로 재시도 대상이 아니다")
        void truncatedPng_rejectedAsCorrupted() {
            byte[] png = noisyPng(200, 300);
            byte[] content = java.util.Arrays.copyOf(png, png.length / 2);

            assertThatThrownBy(() -> validator.validateStoredImage(new ByteArrayInputStream(content)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("손상");
        }

        @Test
        @DisplayName("한 변이 8000픽셀을 넘으면 해상도 제한으로 거부한다")
        void dimensionOverLimit_rejected() throws IOException {
            BufferedImage image = new BufferedImage(8_001, 1, BufferedImage.TYPE_BYTE_BINARY);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);

            assertThatThrownBy(() -> validator.validateStoredImage(new ByteArrayInputStream(out.toByteArray())))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("해상도");
        }

        @Test
        @DisplayName("스트림 길이가 용량 상한을 넘으면 크기 오류로 거부한다")
        void streamOverLimit_rejected() {
            byte[] content = noisyPng(200, 300);
            assertThat(content.length).isGreaterThan(10 * 1024);
            ReflectionTestUtils.setField(validator, "maxFileSize", 4L * 1024);

            assertThatThrownBy(() -> validator.validateStoredImage(new ByteArrayInputStream(content)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("사이즈");
        }

        @Test
        @DisplayName("픽셀 데이터를 읽는 도중 원본 스트림이 끊기면 '손상'이 아니라 UncheckedIOException(재시도 대상)으로 알린다")
        void sourceFailureDuringDecode_throwsUncheckedIo() {
            byte[] content = noisyPng(200, 300);
            InputStream failing = new FailingAfterInputStream(content, content.length / 2);

            assertThatThrownBy(() -> validator.validateStoredImage(failing))
                    .isInstanceOf(java.io.UncheckedIOException.class)
                    .isNotInstanceOf(IllegalArgumentException.class)
                    .hasRootCauseMessage("연결 끊김");
        }

        @Test
        @DisplayName("매직바이트를 읽는 도중 원본 스트림이 끊겨도 UncheckedIOException으로 알린다")
        void sourceFailureDuringHeader_throwsUncheckedIo() {
            byte[] content = noisyPng(200, 300);
            InputStream failing = new FailingAfterInputStream(content, 4);

            assertThatThrownBy(() -> validator.validateStoredImage(failing))
                    .isInstanceOf(java.io.UncheckedIOException.class)
                    .hasRootCauseMessage("연결 끊김");
        }

        @Test
        @DisplayName("검증이 끝나도 넘겨받은 스트림을 닫지 않는다 — 여는 쪽(워커)이 닫는다")
        void doesNotCloseGivenStream() {
            byte[] content = noisyPng(200, 300);
            boolean[] closed = {false};
            InputStream stream = new ByteArrayInputStream(content) {
                @Override
                public void close() {
                    closed[0] = true;
                }
            };

            validator.validateStoredImage(stream);

            assertThat(closed[0]).isFalse();
        }
    }

    /** 앞에서 {@code failAfter}바이트까지는 정상으로 내주고, 그 뒤 읽기에서 IOException을 던지는 스토리지 스트림 흉내. */
    private static final class FailingAfterInputStream extends InputStream {
        private final byte[] content;
        private final int failAfter;
        private int pos;

        private FailingAfterInputStream(byte[] content, int failAfter) {
            this.content = content;
            this.failAfter = failAfter;
        }

        @Override
        public int read() throws IOException {
            if (pos >= failAfter) {
                throw new IOException("연결 끊김");
            }
            return content[pos++] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (pos >= failAfter) {
                throw new IOException("연결 끊김");
            }
            int n = Math.min(len, failAfter - pos);
            System.arraycopy(content, pos, b, off, n);
            pos += n;
            return n;
        }
    }
}
