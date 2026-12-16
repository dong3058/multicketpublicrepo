package com.yeogong.demo.s3file.service;

import com.yeogong.demo.s3file.dto.ValidatedImage;
import com.yeogong.demo.s3file.port.S3FilePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;

/**
 * 업로드가 끝난 스토리지 파일을 끝까지 읽어 진짜 이미지인지 확인하고, 그 결과를 {@code s3_file}에 남긴다.
 *
 * <p>스토리지 연결은 이 서비스가 아니라 호출하는 업로드 검증 큐 소비자(infra)가 열어 스트림으로 넘긴다 — 다운로드 실패를
 * 재시도할지(일시 오류), 건너뛸지(오브젝트 없음)는 메시지 재시도 정책과 함께 정해야 하는 소비자 쪽 판단이라 스토리지 포트를
 * 따로 두지 않는다.</p>
 *
 * <p>트랜잭션을 걸지 않는다 — 스트림 읽기(네트워크)가 DB 커넥션을 붙잡지 않도록, 결과 쓰기만 저장소 쪽 UPDATE 한
 * 문장의 트랜잭션으로 끝낸다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class S3UploadVerificationService {

    private final S3ImageValidator s3ImageValidator;
    private final S3FilePort s3FilePort;

    /**
     * 이미지가 아니면 예외 대신 실패로 기록하고 false를 돌려준다 — 같은 파일을 다시 읽어도 결과가 같으니 재시도할 이유가 없다.
     * 스토리지 읽기가 도중에 끊기면 {@link java.io.UncheckedIOException}이 그대로 올라가 호출자(메시지 재시도)가 다시 시도한다.
     *
     * @return 이미지로 확인되면 true
     */
    public boolean verify(String key, InputStream content) {
        ValidatedImage image;
        try {
            image = s3ImageValidator.validateStoredImage(content);
        } catch (IllegalArgumentException e) {
            int updated = s3FilePort.markVerificationFailed(key, e.getMessage());
            log.warn("업로드 파일 검증 실패 - key={}, reason={}, 갱신={}건", key, e.getMessage(), updated);
            return false;
        }
        int updated = s3FilePort.markVerified(key);
        if (updated == 0) {
            // presign을 거치지 않고 버킷에 직접 올라간 오브젝트 등 s3_file 행이 없는 키다.
            log.warn("업로드 파일 검증 통과했으나 s3_file 행 없음 - key={}", key);
        } else {
            log.info("업로드 파일 검증 완료 - key={}, type={}, size={}", key, image.fileType(), image.contentLength());
        }
        return true;
    }
}
