package com.yeogong.demo.s3file.service;

import com.yeogong.demo.s3file.domain.FileType;
import com.yeogong.demo.s3file.dto.ValidatedImage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Iterator;

/**
 * 업로드 이미지를 검증한다. 파일을 S3에 올리거나 전체를 메모리에 적재하지 않는다.
 * v1 presign({@link #validate})은 받은 파일의 매직바이트(최대 12바이트)만, v2 presign({@link #validateDeclaredUpload})은
 * 파일 없이 신고된 형식·크기만 본다. 전체 디코딩 검증은 업로드가 끝난 뒤 업로드 검증 큐 소비자가 {@link #validateStoredImage}로 한다.
 */
@Component
public class S3ImageValidator {

    private static final double TARGET_RATIO = 2.0 / 3.0;
    private static final double RATIO_TOLERANCE = 0.02;
    private static final int MAGIC_BYTE_LENGTH = 12;
    // 스트림을 읽어 버릴 때 한 번에 메모리에 올리는 크기 — 파일 크기와 무관하게 이 버퍼 하나만 쓴다.
    private static final int DIGEST_BUFFER_SIZE = 8 * 1024;
    private static final String SHA_256 = "SHA-256";
    // 헤더가 선언한 해상도 상한. 디코더(특히 WebP)는 원본 크기의 래스터를 내부에 잡을 수 있어 픽셀 수로 힙 사용량을 묶는다.
    private static final int MAX_DIMENSION = 8_000;
    private static final long MAX_PIXELS = 24_000_000L;
    // 디코딩 결과 래스터의 한 변 목표 크기 — 서브샘플링 간격을 정하는 기준이다.
    private static final int DECODE_TARGET_SIDE = 1_024;

    @Value("${spring.filesize}")
    private long maxFileSize;

    static {
        // Spring Boot fat jar 환경에서 ServiceLoader 기반 ImageIO 플러그인 탐색이 누락되는 것을 방지
        ImageIO.scanForPlugins();
    }

    public FileType validate(MultipartFile file) {
        checkSize(file);

        FileType fileType = detectFileType(readHeader(file));
        // 2:3 비율 제한은 일시 해제. 다시 적용하려면 아래 주석을 풀 것.
        // checkRatio(file);
        return fileType;
    }

    /**
     * 매직바이트 검증, 이미지 전체 디코딩 검증(해상도 제한 포함), SHA-256 체크섬 계산을 스트림 한 번 읽기로
     * 함께 처리한다. 업로드된 multipart 파일용이며, 스토리지에 올라간 파일은 {@link #validateStoredImage}가 같은 기준으로 본다.
     *
     * <p>파일을 byte[]로 올리지 않는다. 원본 스트림을 {@link MeteredInputStream}으로 감싸 디코더가 읽어 가는
     * 바이트가 그대로 digest·길이 집계를 거치게 하므로, 체크섬 계산을 위해 스트림을 다시 열지 않는다.
     * 디코더는 이미지 끝 표식(PNG IEND, JPEG EOI 등)에서 멈추므로 그 뒤 남은 바이트는 마저 흘려 읽어 digest에
     * 넣는다 — 체크섬은 스토리지에 올라갈 파일 전체 바이트와 같아야 하기 때문이다.</p>
     *
     * <p>매직바이트만으로는 헤더만 이미지인 위장 파일을 막지 못하므로, 실제 픽셀 데이터까지 끝까지 디코딩해
     * 깨진 파일을 거부한다. 앞 {@value #MAGIC_BYTE_LENGTH}바이트로 형식을 먼저 판정해, 이미지가 아니면
     * 디코더를 띄우기 전에 바로 거부한다.</p>
     *
     * <p>체크섬은 실제로 읽은 바이트로 계산하므로, 서명에 넣을 길이도 {@code getSize()}가 아니라 읽은 길이를
     * 쓴다 — 둘이 다르면 서명된 길이와 체크섬이 서로 다른 내용을 가리키게 되므로 거부한다.</p>
     */
    public ValidatedImage validateWithChecksum(MultipartFile file) {
        checkSize(file);

        try (InputStream raw = file.getInputStream()) {
            ValidatedImage image = readAndDecode(raw);
            if (image.contentLength() != file.getSize()) {
                throw new IllegalArgumentException("파일을 읽을 수 없습니다");
            }
            return image;
        } catch (IOException | UncheckedIOException e) {
            throw new IllegalArgumentException("파일을 읽을 수 없습니다");
        }
    }

    /**
     * v2 presign — 파일을 받지 않고 클라이언트가 신고한 형식·크기만 확인한다. 실제 바이트는 스토리지가 서명된 체크섬·길이로
     * 대조하고, 이미지인지는 업로드 뒤 업로드 검증 큐 소비자가 {@link #validateStoredImage}로 끝까지 읽어 확인한다.
     */
    public FileType validateDeclaredUpload(String mimeType, long contentLength) {
        if (contentLength <= 0) {
            throw new IllegalArgumentException("파일이 비어 있습니다");
        }
        if (contentLength > maxFileSize) {
            throw new IllegalArgumentException("파일이 사이즈가 너무 큽니다");
        }
        return FileType.fromMimeType(mimeType);
    }

    /**
     * 스토리지에 올라간 파일을 끝까지 읽어 {@link #validateWithChecksum}과 같은 기준(매직바이트, 해상도 제한, 전체 디코딩,
     * 용량 상한)으로 검증한다. 스트림을 닫지 않는다 — 여는 쪽이 닫는다.
     *
     * @throws IllegalArgumentException 이미지가 아니거나 제한을 넘음 — 다시 읽어도 결과가 같으므로 실패로 확정해도 된다
     * @throws UncheckedIOException     스토리지에서 읽는 도중 끊김 — 파일 탓이 아니므로 다시 시도해야 한다
     */
    public ValidatedImage validateStoredImage(InputStream content) {
        try {
            return readAndDecode(content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 매직바이트 판정, 전체 디코딩, SHA-256·길이 집계를 스트림 한 번 읽기로 한다.
     *
     * <p>원본 스트림 자체가 읽기 도중 예외를 내면 디코더는 그것을 "손상된 이미지"로 바꿔 던진다. 네트워크로 읽는 스토리지
     * 파일에서 이를 그대로 두면 일시적인 끊김이 "이미지가 아님"으로 확정되므로, 원본 읽기 실패가 있었으면 디코더 결과보다
     * 먼저 {@link UncheckedIOException}으로 알린다.</p>
     */
    private ValidatedImage readAndDecode(InputStream raw) throws IOException {
        MeteredInputStream metered = new MeteredInputStream(raw, newSha256(), maxFileSize);
        try {
            byte[] header = metered.readNBytes(MAGIC_BYTE_LENGTH);
            if (header.length < MAGIC_BYTE_LENGTH) {
                throw new IllegalArgumentException("지원하지 않는 파일 형식입니다");
            }
            FileType fileType = detectFileType(header);

            try {
                // 형식 판정에 이미 소비한 헤더를 앞에 다시 이어 붙여, 디코더가 파일 처음부터 읽게 한다.
                decodeFully(new SequenceInputStream(new ByteArrayInputStream(header), metered));
                metered.transferTo(OutputStream.nullOutputStream());
            } catch (IllegalArgumentException | IOException e) {
                // 상한에서 스트림을 EOF로 끊으면 디코더는 "손상된 이미지"로 실패하므로, 원인이 크기면 크기 오류로 알린다.
                if (metered.limitExceeded()) {
                    throw new IllegalArgumentException("파일이 사이즈가 너무 큽니다");
                }
                throw e;
            }
            if (metered.limitExceeded()) {
                throw new IllegalArgumentException("파일이 사이즈가 너무 큽니다");
            }

            String checksum = Base64.getEncoder().encodeToString(metered.digest());
            return new ValidatedImage(fileType, checksum, metered.count());
        } catch (IllegalArgumentException | IOException e) {
            if (metered.sourceFailure() != null) {
                throw new UncheckedIOException(metered.sourceFailure());
            }
            throw e;
        }
    }

    /**
     * 이미지를 마지막 픽셀까지 디코딩해 실제로 읽히는 이미지인지 확인한다.
     *
     * <p>해상도는 픽셀을 풀기 전에 헤더 값으로 먼저 제한한다 — 작은 파일이 거대한 해상도를 선언하는
     * 압축 폭탄이 디코딩 단계에서 힙을 다 쓰지 않게 하기 위해서다. 디코딩은 소스 서브샘플링으로 결과 래스터를
     * 한 변 {@value #DECODE_TARGET_SIDE}픽셀 안팎으로 줄여 받는다 — JPEG·PNG 디코더는 서브샘플링이어도 압축
     * 데이터를 처음부터 끝까지 풀어야 하므로 검증 범위는 같고, 원본 해상도만큼의 래스터를 힙에 만들지 않는다.</p>
     *
     * <p>{@link ImageIO#createImageInputStream}은 기본 설정에서 디스크 캐시를 쓰므로 스트림 버퍼도 힙에 쌓이지 않는다.</p>
     */
    private void decodeFully(InputStream source) throws IOException {
        try (ImageInputStream iis = ImageIO.createImageInputStream(source)) {
            if (iis == null) {
                throw new IllegalArgumentException("이미지를 읽을 수 없습니다");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException("이미지를 읽을 수 없습니다");
            }

            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                checkResolution(width, height);

                ImageReadParam param = reader.getDefaultReadParam();
                int step = Math.max(1, (Math.max(width, height) + DECODE_TARGET_SIDE - 1) / DECODE_TARGET_SIDE);
                param.setSourceSubsampling(step, step, 0, 0);
                reader.read(0, param);
            } catch (IOException e) {
                throw new IllegalArgumentException("이미지가 손상되었거나 읽을 수 없습니다");
            } catch (IllegalArgumentException e) {
                throw e;
            } catch (RuntimeException e) {
                // 손상된 데이터에서 일부 디코더가 IOException 대신 런타임 예외(IndexOutOfBounds 등)를 던진다.
                throw new IllegalArgumentException("이미지가 손상되었거나 읽을 수 없습니다");
            } finally {
                reader.dispose();
            }
        }
    }

    private void checkResolution(int width, int height) {
        if (width <= 0 || height <= 0
                || width > MAX_DIMENSION || height > MAX_DIMENSION
                || (long) width * height > MAX_PIXELS) {
            throw new IllegalArgumentException(
                    "이미지 해상도가 허용 범위를 벗어났습니다 (width=%d, height=%d)".formatted(width, height));
        }
    }

    private void checkSize(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("파일이 비어 있습니다");
        }
        if (file.getSize() > maxFileSize) {
            throw new IllegalArgumentException("파일이 사이즈가 너무 큽니다");
        }
    }

    private MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance(SHA_256);
        } catch (NoSuchAlgorithmException e) {
            // 모든 JDK 구현체가 SHA-256을 필수로 제공하므로 도달하지 않는다.
            throw new IllegalStateException(e);
        }
    }

    // header는 앞 MAGIC_BYTE_LENGTH바이트만 본다 — 그보다 긴 버퍼를 넘겨도 된다.
    private FileType detectFileType(byte[] header) {
        if (isJpeg(header)) return FileType.JPEG;
        if (isPng(header)) return FileType.PNG;
        if (isWebp(header)) return FileType.WEBP;

        throw new IllegalArgumentException("지원하지 않는 파일 형식입니다");
    }

    private byte[] readHeader(MultipartFile file) {
        try (InputStream is = file.getInputStream()) {
            byte[] header = new byte[MAGIC_BYTE_LENGTH];
            int read = is.readNBytes(header, 0, MAGIC_BYTE_LENGTH);
            if (read < MAGIC_BYTE_LENGTH) {
                throw new IllegalArgumentException("지원하지 않는 파일 형식입니다");
            }
            return header;
        } catch (IOException e) {
            throw new IllegalArgumentException("파일을 읽을 수 없습니다");
        }
    }

    private boolean isJpeg(byte[] header) {
        return (header[0] & 0xFF) == 0xFF && (header[1] & 0xFF) == 0xD8 && (header[2] & 0xFF) == 0xFF;
    }

    private boolean isPng(byte[] header) {
        int[] signature = {0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        for (int i = 0; i < signature.length; i++) {
            if ((header[i] & 0xFF) != signature[i]) return false;
        }
        return true;
    }

    private boolean isWebp(byte[] header) {
        boolean riff = header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F';
        boolean webp = header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P';
        return riff && webp;
    }

    private void checkRatio(MultipartFile file) {
        try (InputStream is = file.getInputStream();
             ImageInputStream iis = ImageIO.createImageInputStream(is)) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException("이미지를 읽을 수 없습니다");
            }

            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);

                double ratio = width / (double) height;
                if (Math.abs(ratio - TARGET_RATIO) / TARGET_RATIO > RATIO_TOLERANCE) {
                    throw new IllegalArgumentException(
                            "이미지 비율이 2:3이 아닙니다 (width=%d, height=%d)".formatted(width, height));
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("이미지를 읽을 수 없습니다");
        }
    }

    /**
     * 읽히는 바이트를 그대로 SHA-256 digest에 넣고 길이를 세는 스트림. 디코더와 체크섬 계산이 같은 한 번의
     * 읽기를 공유하게 하는 연결 지점이다.
     *
     * <p>상한을 넘으면 예외 대신 EOF를 돌려준다 — 디코더(JPEG 네이티브 콜백 등)를 거치면 런타임 예외가 어떤
     * 형태로 바뀌어 나올지 보장되지 않으므로, 호출자가 {@link #limitExceeded()}로 원인을 따로 확인한다.
     * 상한 초과 여부를 알기 위해 상한보다 1바이트까지만 더 읽는다.</p>
     */
    private static final class MeteredInputStream extends FilterInputStream {

        private final MessageDigest digest;
        private final long limit;
        private long count;
        // 원본 스트림이 던진 읽기 예외 — 디코더가 이를 다른 예외로 감싸도 원인이 파일이 아니라 읽기였음을 알 수 있게 남긴다.
        private IOException sourceFailure;

        private MeteredInputStream(InputStream in, MessageDigest digest, long limit) {
            super(in);
            this.digest = digest;
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            if (count > limit) {
                return -1;
            }
            int b;
            try {
                b = in.read();
            } catch (IOException e) {
                sourceFailure = e;
                throw e;
            }
            if (b != -1) {
                digest.update((byte) b);
                count++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            long remaining = limit + 1 - count;
            if (remaining <= 0) {
                return -1;
            }
            int n;
            try {
                n = in.read(b, off, (int) Math.min(len, remaining));
            } catch (IOException e) {
                sourceFailure = e;
                throw e;
            }
            if (n > 0) {
                digest.update(b, off, n);
                count += n;
            }
            return n;
        }

        // FilterInputStream 기본 skip은 원본 스트림을 바로 건너뛰어 digest를 거치지 않으므로 읽어서 버린다.
        @Override
        public long skip(long n) throws IOException {
            byte[] discard = new byte[DIGEST_BUFFER_SIZE];
            long skipped = 0;
            while (skipped < n) {
                int read = read(discard, 0, (int) Math.min(discard.length, n - skipped));
                if (read == -1) {
                    break;
                }
                skipped += read;
            }
            return skipped;
        }

        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public synchronized void mark(int readlimit) {
        }

        @Override
        public synchronized void reset() throws IOException {
            throw new IOException("mark/reset not supported");
        }

        // 원본 스트림은 닫지 않는다 — 닫는 책임은 validateWithChecksum의 try-with-resources에 있다.
        // SequenceInputStream은 끝까지 읽은 하위 스트림을 스스로 close()하므로, 디코더가 파일 끝까지 미리 읽으면
        // 여기서 원본이 닫혀 뒤이은 transferTo가 "Stream Closed"로 실패한다. 닫아도 무해한 ByteArrayInputStream과
        // 달리 실제 업로드(Tomcat multipart 임시 파일의 FileInputStream)에서는 정상 이미지가 전부 거부됐다.
        @Override
        public void close() {
        }

        private boolean limitExceeded() {
            return count > limit;
        }

        private IOException sourceFailure() {
            return sourceFailure;
        }

        private long count() {
            return count;
        }

        private byte[] digest() {
            return digest.digest();
        }
    }
}
