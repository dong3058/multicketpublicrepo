package com.yeogong.demo.consent.port;

import com.yeogong.demo.consent.dto.ConsentDocumentResponse;
import java.util.List;
import java.util.Optional;

/**
 * 현재 유효한 약관 문서 목록 캐시(Redis).
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code ConsentDocumentRedisService}이다.</p>
 */
public interface ConsentDocumentCache {

    void saveCurrentDocuments(List<ConsentDocumentResponse> responses);

    void evictCurrentDocuments(Long generation);

    Optional<List<ConsentDocumentResponse>> getCurrentDocuments();
}
