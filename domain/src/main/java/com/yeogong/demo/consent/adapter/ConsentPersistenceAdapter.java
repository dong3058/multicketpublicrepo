package com.yeogong.demo.consent.adapter;

import com.yeogong.demo.consent.ConsentCacheGeneration;
import com.yeogong.demo.consent.ConsentCacheGenerationRepository;
import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.MemberConsent;
import com.yeogong.demo.consent.port.ConsentPort;
import com.yeogong.demo.consent.repository.ConsentDocumentRepository;
import com.yeogong.demo.consent.repository.MemberConsentRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

/** {@link ConsentPort}의 JPA/QueryDSL 구현 — {@link ConsentDocumentRepository}, {@link MemberConsentRepository}, {@link ConsentCacheGenerationRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class ConsentPersistenceAdapter implements ConsentPort {

    private final ConsentDocumentRepository consentDocumentRepository;
    private final MemberConsentRepository memberConsentRepository;
    private final ConsentCacheGenerationRepository consentCacheGenerationRepository;

    @Override
    public List<ConsentDocument> findAllByDeletedFalse() {
        return consentDocumentRepository.findAllByDeletedFalse();
    }

    @Override
    public Optional<ConsentDocument> findById(Long id) {
        return consentDocumentRepository.findById(id);
    }

    @Override
    public Optional<ConsentDocument> findByTypeAndDeletedFalse(ConsentType type) {
        return consentDocumentRepository.findByTypeAndDeletedFalse(type);
    }

    @Override
    public List<ConsentDocument> findPageByCursor(Long cursorId, Pageable pageable) {
        return consentDocumentRepository.findPageByCursor(cursorId, pageable);
    }

    @Override
    public ConsentDocument save(ConsentDocument entity) {
        return consentDocumentRepository.save(entity);
    }

    @Override
    public int deleteAllByMemberId(Long memberId) {
        return memberConsentRepository.deleteAllByMemberId(memberId);
    }

    @Override
    public List<MemberConsent> findByMember_Id(Long memberId) {
        return memberConsentRepository.findByMember_Id(memberId);
    }

    @Override
    public Optional<MemberConsent> findByMember_IdAndType(Long memberId, ConsentType type) {
        return memberConsentRepository.findByMember_IdAndType(memberId, type);
    }

    @Override
    public int resetAgreedByType(ConsentType type, ConsentDocument newDocument) {
        return memberConsentRepository.resetAgreedByType(type, newDocument);
    }

    @Override
    public MemberConsent save(MemberConsent entity) {
        return memberConsentRepository.save(entity);
    }

    @Override
    public ConsentCacheGeneration save(ConsentCacheGeneration entity) {
        return consentCacheGenerationRepository.save(entity);
    }
}
