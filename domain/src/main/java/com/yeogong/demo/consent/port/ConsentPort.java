package com.yeogong.demo.consent.port;

import com.yeogong.demo.consent.ConsentCacheGeneration;
import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.MemberConsent;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;

/** consent 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.consent.adapter.ConsentPersistenceAdapter}가 맡는다. */
public interface ConsentPort {

    List<ConsentDocument> findAllByDeletedFalse();

    Optional<ConsentDocument> findById(Long id);

    Optional<ConsentDocument> findByTypeAndDeletedFalse(ConsentType type);

    List<ConsentDocument> findPageByCursor(Long cursorId, Pageable pageable);

    ConsentDocument save(ConsentDocument entity);

    int deleteAllByMemberId(Long memberId);

    List<MemberConsent> findByMember_Id(Long memberId);

    Optional<MemberConsent> findByMember_IdAndType(Long memberId, ConsentType type);

    int resetAgreedByType(ConsentType type, ConsentDocument newDocument);

    MemberConsent save(MemberConsent entity);

    ConsentCacheGeneration save(ConsentCacheGeneration entity);
}
