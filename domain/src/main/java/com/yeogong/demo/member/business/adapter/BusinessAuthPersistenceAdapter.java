package com.yeogong.demo.member.business.adapter;

import com.yeogong.demo.member.business.port.BusinessAuthPort;
import com.yeogong.demo.member.business.repository.BusinessAuthRepository;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link BusinessAuthPort}의 JPA/QueryDSL 구현 — {@link BusinessAuthRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class BusinessAuthPersistenceAdapter implements BusinessAuthPort {

    private final BusinessAuthRepository businessAuthRepository;

    @Override
    public int deleteAllByMemberId(Long memberId) {
        return businessAuthRepository.deleteAllByMemberId(memberId);
    }

    @Override
    public boolean existsByMemberId(Long memberId) {
        return businessAuthRepository.existsByMemberId(memberId);
    }

    @Override
    public List<BusinessAuth> findAllByMemberId(Long memberId) {
        return businessAuthRepository.findAllByMemberId(memberId);
    }

    @Override
    public Optional<BusinessAuth> findById(Long id) {
        return businessAuthRepository.findById(id);
    }

    @Override
    public Optional<BusinessAuth> findByMemberIdAndDeletedFalse(Long memberId) {
        return businessAuthRepository.findByMemberIdAndDeletedFalse(memberId);
    }

    @Override
    public BusinessAuth save(BusinessAuth entity) {
        return businessAuthRepository.save(entity);
    }
}
