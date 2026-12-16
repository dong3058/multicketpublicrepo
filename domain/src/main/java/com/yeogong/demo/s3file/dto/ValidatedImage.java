package com.yeogong.demo.s3file.dto;

import com.yeogong.demo.s3file.domain.FileType;

/**
 * {@code S3ImageValidator#validateWithChecksum} 결과 — 끝까지 디코딩된 이미지의 형식, 실제로 읽은 바이트의 SHA-256(Base64), 그 길이.
 *
 * @param fileType       매직바이트로 판정한 이미지 형식
 * @param checksumSha256 파일 전체의 SHA-256 digest를 Base64로 인코딩한 값({@code x-amz-checksum-sha256} 헤더 형식)
 * @param contentLength  체크섬 계산에 쓴 실제 바이트 수
 */
public record ValidatedImage(FileType fileType, String checksumSha256, long contentLength) {
}
