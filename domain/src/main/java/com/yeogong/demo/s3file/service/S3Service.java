package com.yeogong.demo.s3file.service;

import com.yeogong.demo.s3file.port.S3FilePort;
import com.yeogong.demo.s3file.domain.FileType;
import com.yeogong.demo.s3file.domain.S3RefType;
import com.yeogong.demo.s3file.domain.entitiy.S3File;
import com.yeogong.demo.s3file.dto.PresignRequest;
import com.yeogong.demo.s3file.dto.PresignResponse;
import com.yeogong.demo.s3file.dto.PresignRequestV2;
import com.yeogong.demo.s3file.dto.PresignResponseV2;
import com.yeogong.demo.s3file.port.FileUploadUrlIssuer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class S3Service {

    @Value("${spring.cdnurl}")
    private String cdnUrl;

    private final FileUploadUrlIssuer fileUploadUrlIssuer;
    private final S3FilePort s3FilePort;
    private final S3ImageValidator s3ImageValidator;

    public PresignResponse providePresignUrl(PresignRequest request) {

        MultipartFile file = request.getFile();
        FileType fileType = s3ImageValidator.validate(file);
        String key = registerKey(fileType, request.getS3RefType());

        String uploadUrl = fileUploadUrlIssuer.issuePutUrl(key, fileType.getMimeType(), file.getSize());
        log.info("Presign URL 발급: key={}, refType={}", key, request.getS3RefType());
        return new PresignResponse(uploadUrl, toCdnUrl(key));
    }

    /**
     * v2 presign — 파일을 받지 않고, 클라이언트가 신고한 SHA-256·MIME 타입·크기를 그대로 서명에 넣는다.
     * 스토리지가 PUT 바이트의 해시·길이를 서명값과 대조하므로 신고와 다른 파일은 올라가지 않고, 신고한 파일이 진짜
     * 이미지인지는 업로드 완료 웹훅 뒤 업로드 검증 큐 소비자가 파일을 끝까지 디코딩해 확인한다({@link S3UploadVerificationService}).
     * 검증용 사본을 한 번 더 전송하던 v1과 달리 파일 바이트가 이 서버를 전혀 거치지 않는다.
     */
    public PresignResponseV2 providePresignUrlV2(PresignRequestV2 request) {
        FileType fileType = s3ImageValidator.validateDeclaredUpload(request.getFileType(), request.getContentLength());
        String key = registerKey(fileType, request.getS3RefType());

        String uploadUrl = fileUploadUrlIssuer.issuePutUrl(
                key, fileType.getMimeType(), request.getContentLength(), request.getChecksumSha256());
        log.info("Presign URL 발급(v2, 체크섬 포함): key={}, refType={}", key, request.getS3RefType());
        return new PresignResponseV2(uploadUrl, toCdnUrl(key), request.getChecksumSha256());
    }

    private String registerKey(FileType fileType, S3RefType refType) {
        String key = buildKey(fileType, refType);
        s3FilePort.save(S3File.builder()
                .key(key)
                .refType(refType)
                .build());
        return key;
    }

    private String toCdnUrl(String key) {
        return "https://" + cdnUrl + "/" + key;
    }

    /**
     * 파일 내용을 확인하지 않고 isUpdated만 세운다. 업로드 완료 웹훅은 이제 outbox를 거치지 않고 업로드 검증 큐로 바로 가서
     * {@link S3UploadVerificationService}가 검증하므로, 이 메서드는 그 전에 적재돼 아직 소비되지 않은 R2_OBJECT_UPLOAD outbox
     * 메시지와 FAILED로 남은 inbox 행의 관리자 재실행(RabbitMqManager.processByType, case R2_OBJECT_UPLOAD)만 탄다.
     */
    @Transactional
    public void confirmUploads(List<String> keys) {
        int updated = s3FilePort.bulkMarkUpdated(keys);
        log.info("R2 업로드 확인 완료: 요청={}건, 갱신={}건", keys.size(), updated);
    }

    public void deleteS3File(String cdnUrl) {
        String key = extractKeyFromCdnUrl(cdnUrl);
        if (key == null) return;
        Optional<S3File> s3File = s3FilePort.findByKey(key);
        s3File.ifPresent(S3File::markDeleted);
    }

    /**
     * CDN URL 목록으로부터 S3 key를 추출하여 일괄 soft-delete합니다.
     * CDN 도메인이 일치하지 않는 URL(Kopis 포스터 등)은 자동으로 건너뜁니다.
     */
    public void bulkDeleteByCdnUrls(List<String> cdnUrls) {
        List<String> keys = cdnUrls.stream()
                .filter(Objects::nonNull)
                .map(this::extractKeyFromCdnUrl)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        if (keys.isEmpty()) return;
        s3FilePort.bulkS3FIleDeleteByKeys(keys);
    }

    /**
     * CDN URL에서 S3 key를 추출합니다.
     * 예) "https://cdn.example.com/img/crew_profile/uuid.jpg" → "img/crew_profile/uuid.jpg"
     * CDN 도메인이 일치하지 않으면 null을 반환합니다.
     */
    public String extractKeyFromCdnUrl(String url) {
        String prefix = "https://" + cdnUrl + "/";
        if (url != null && url.startsWith(prefix)) {
            return url.substring(prefix.length());
        }
        log.debug("CDN 도메인 불일치, key 추출 생략: {}", url);
        return null;
    }

    private String buildKey(FileType fileType, S3RefType refType) {
        return "%s/%s/%s.%s".formatted(
                fileType.getFolderName(), refType.name().toLowerCase(),
                UUID.randomUUID(), fileType.getExtension()
        );
    }
}
