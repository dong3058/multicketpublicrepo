package com.yeogong.demo.member.business.port;

import com.yeogong.demo.member.domain.entity.BusinessAuth;
import java.util.List;
import java.util.Optional;

/** business 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.member.business.adapter.BusinessAuthPersistenceAdapter}가 맡는다. */
public interface BusinessAuthPort {

    int deleteAllByMemberId(Long memberId);

    boolean existsByMemberId(Long memberId);

    List<BusinessAuth> findAllByMemberId(Long memberId);

    Optional<BusinessAuth> findById(Long id);

    Optional<BusinessAuth> findByMemberIdAndDeletedFalse(Long memberId);

    BusinessAuth save(BusinessAuth entity);
}
