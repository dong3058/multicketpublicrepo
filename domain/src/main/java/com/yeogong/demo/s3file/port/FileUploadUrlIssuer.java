package com.yeogong.demo.s3file.port;

/**
 * 클라이언트가 파일을 스토리지(Cloudflare R2, S3 호환)에 직접 올릴 수 있는 presigned PUT URL을 발급한다.
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code S3PresignedUrlIssuer}이다. 버킷 이름과
 * URL 유효 시간(10분)은 구현체가 정한다.</p>
 */
public interface FileUploadUrlIssuer {

    /**
     * @param key           저장할 오브젝트 키
     * @param contentType   업로드할 파일의 MIME 타입 — 서명에 포함돼 다른 타입으로는 올릴 수 없다
     * @param contentLength 업로드할 파일 크기(바이트) — 서명에 포함된다
     * @return 업로드용 presigned PUT URL
     */
    String issuePutUrl(String key, String contentType, long contentLength);

    /**
     * {@link #issuePutUrl(String, String, long)}에 SHA-256 체크섬까지 서명에 넣는다(v2 presign).
     * 클라이언트는 PUT 시 {@code x-amz-checksum-sha256} 헤더로 같은 값을 보내야 하고, 스토리지는 받은 바이트의
     * 실제 해시가 이 값과 다르면 업로드를 거부한다 — 서버가 검증한 파일과 다른 파일로 바꿔치기할 수 없다.
     *
     * @param checksumSha256 파일 전체의 SHA-256 digest를 Base64로 인코딩한 값
     */
    String issuePutUrl(String key, String contentType, long contentLength, String checksumSha256);
}
