package com.yeogong.demo.consent.service;

import com.yeogong.demo.consent.port.ConsentPort;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.consent.ConsentCacheGeneration;
import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.dto.ConsentDocumentCreateRequest;
import com.yeogong.demo.consent.dto.ConsentDocumentListRequest;
import com.yeogong.demo.consent.dto.ConsentDocumentListResponse;
import com.yeogong.demo.consent.dto.ConsentDocumentResponse;
import com.yeogong.demo.event.event.ConsentDocumentCacheEvictEvent;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.consent.port.ConsentDocumentCache;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

// 약관 "본문"(ConsentDocument)의 관리자 CRUD. 등록과 수정을 하나의 프로세스로 합쳤다 — 어차피
// append-only라 "수정"이라는 별도 개념이 필요 없다.
@Service
@RequiredArgsConstructor
public class ConsentDocumentService {

    private static final BigDecimal VERSION_STEP = new BigDecimal("0.1");
    private static final BigDecimal FIRST_VERSION = new BigDecimal("1.0");
    private static final int PAGE_SIZE = 10;

    private final ConsentPort consentPort;
    private final ConsentDocumentCache consentDocumentRedisService;
    private final OutboxEventPublisher outboxEventPublisher;

    /**
     * 약관 본문 등록 — 등록과 수정을 구분하지 않는 단일 프로세스다.
     * <ol>
     *   <li>같은 타입에 현재 버전(deleted=false)이 있으면 version = 그 버전 + 0.1, 없으면
     *       {@link #FIRST_VERSION}(최초 등록)으로 새 {@link ConsentDocument}를 만든다.</li>
     *   <li>기존 현재 버전이 있었다면 deleted=true로 되돌린다 — 그래야 타입별로 deleted=false인
     *       행이 항상 정확히 하나만 존재한다.</li>
     *   <li>그 타입에 대해 "현재 동의(agreed=true)" 상태였던 회원 전원을, 새 문서를 대상으로
     *       agreed=false로 일괄 초기화한다(agreedAt은 보존 — MemberConsent.applyConsent 참고).
     *       최초 등록(기존 버전 없음)이면 초기화 대상 자체가 없어 자연히 no-op이다.</li>
     *   <li>{@link ConsentCacheGeneration} 행을 하나 더 적재해 회원 정보 캐시의 세대를 올린다
     *       (task.md 3차 지시 1·2·4번) — 호출마다 매번 올린다(교체든 최초 등록이든 동일).</li>
     *   <li>공개 "현재 문서 목록" 캐시 + 회원 정보 캐시의 직전 세대 키 무효화를 outbox로 요청한다.</li>
     * </ol>
     */
    @Transactional
    public Long register(ConsentDocumentCreateRequest request) {
        Optional<ConsentDocument> current = consentPort.findByTypeAndDeletedFalse(request.getType());
        BigDecimal nextVersion = current.map(doc -> doc.getVersion().add(VERSION_STEP)).orElse(FIRST_VERSION);

        ConsentDocument replacement = consentPort.save(
                new ConsentDocument(request.getType(), request.getContent(), nextVersion));

        current.ifPresent(old -> {
            old.markDeleted();
            consentPort.resetAgreedByType(old.getType(), replacement);
        });

        ConsentCacheGeneration generation =
                consentPort.save(new ConsentCacheGeneration(replacement));

        outboxEventPublisher.publish(
                OutboxEventType.CONSENT_DOCUMENT_CACHE_EVICT, new ConsentDocumentCacheEvictEvent(generation.getId()));
        return replacement.getId();
    }

    // 관리자단은 폐기된 과거 버전까지 포함한 전체 이력을 커서 기반으로
    // 조회한다(NoticeAdvanceRepository와 동일한 관례 — cursorId=0은 첫 페이지, id 내림차순으로
    // PAGE_SIZE+1건을 가져와 초과 여부로 hasNext를 판단).
    public ConsentDocumentListResponse getAdminList(ConsentDocumentListRequest request) {
        long cursor = request.getCursorId() == null || request.getCursorId() == 0 ? Long.MAX_VALUE : request.getCursorId();
        List<ConsentDocument> page = consentPort.findPageByCursor(cursor, PageRequest.of(0, PAGE_SIZE + 1));

        boolean hasNext = page.size() > PAGE_SIZE;
        List<ConsentDocumentResponse> data = (hasNext ? page.subList(0, PAGE_SIZE) : page).stream()
                .map(ConsentDocumentResponse::from)
                .toList();
        return new ConsentDocumentListResponse(data, hasNext);
    }

    /**
     * 회원 온보딩/앱에서 "현재 동의받아야 할" 약관 본문 목록 — 타입별 deleted=false 버전만
     * 반환한다. Redis 캐시를 우선 조회하고, 미스일 때만 DB를 조회해 캐시를 다시 채운다.
     */
    public ConsentDocumentListResponse getCurrentDocuments() {
        Optional<List<ConsentDocumentResponse>> cached = consentDocumentRedisService.getCurrentDocuments();
        if (cached.isPresent()) {
            return new ConsentDocumentListResponse(cached.get());
        }
        ConsentDocumentListResponse response = toListResponse(consentPort.findAllByDeletedFalse());
        consentDocumentRedisService.saveCurrentDocuments(response.getData());
        return response;
    }

    private ConsentDocumentListResponse toListResponse(List<ConsentDocument> documents) {
        return new ConsentDocumentListResponse(documents.stream().map(ConsentDocumentResponse::from).toList());
    }

    // 폐기된(deleted=true) 과거 버전도 조회 가능하다 — "그때 회원이 실제로 동의한 문구가 무엇이었는지"
    // 감사 목적으로 확인할 수 있어야 하기 때문이다.
    public ConsentDocumentResponse getDetail(Long id) {
        return consentPort.findById(id)
                .map(ConsentDocumentResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 약관 문서입니다: " + id));
    }
}
