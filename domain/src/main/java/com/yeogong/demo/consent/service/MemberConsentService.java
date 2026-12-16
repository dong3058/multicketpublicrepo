package com.yeogong.demo.consent.service;

import com.yeogong.demo.consent.port.ConsentPort;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.MemberConsent;
import com.yeogong.demo.consent.dto.ConsentHistoryItem;
import com.yeogong.demo.consent.dto.ConsentHistoryResponse;
import com.yeogong.demo.consent.dto.ConsentItemRequest;
import com.yeogong.demo.member.domain.entity.Member;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class MemberConsentService {

    // 개인정보보호법 제22조/정보통신망법 제50조상 가입 시점에 필수로 동의를 받아야 하는
    // 항목. 가입 요청에 동의 목록이 실려 왔는데 이 셋이 전부 agreed=true로 제출되지 않으면(거부했거나
    // 목록에서 빠졌거나) 가입을 막는다.
    private static final Set<ConsentType> REQUIRED_AT_SIGNUP =
            EnumSet.of(ConsentType.SERVICE_TERMS, ConsentType.PRIVACY_POLICY, ConsentType.AGE_OVER_14);

    private final ConsentPort consentPort;

    /**
     * 로컬(이메일) 회원가입 전용 — {@code MemberService.create()}의 기존 트랜잭션 안에서 회원 저장
     * 직후 호출된다. 동의 목록이 없으면(null/빈 배열) 아무것도 하지 않는다 — 가입 후
     * {@code POST /api/member/consent}로 남기는 OAuth2 회원과 같은 흐름이다. 목록이 있으면 필수
     * 3종({@link #REQUIRED_AT_SIGNUP})이 모두 agreed=true로 제출됐는지 검증한 뒤 회원·타입별
     * 현재 상태로 저장한다. 일부만 보내는 것은 동의 화면을 거친 요청으로 보아, 필수 항목이 거부(false)된
     * 경우뿐 아니라 목록에서 빠진 경우도 막는다.
     */
    @Transactional
    public void saveSignupConsents(Member member, List<ConsentItemRequest> consents) {
        if (consents == null || consents.isEmpty()) {
            return;
        }
        Set<ConsentType> agreedTypes = consents.stream()
                .filter(ConsentItemRequest::getAgreed)
                .map(c -> resolveDocument(c.getDocumentId()).getType())
                .collect(java.util.stream.Collectors.toSet());
        if (!agreedTypes.containsAll(REQUIRED_AT_SIGNUP)) {
            throw new IllegalArgumentException("필수 약관에 동의해야 회원가입할 수 있습니다");
        }
        upsertAll(member, consents);
    }

    /**
     * 로그인 이후 사후 기록 — OAuth2 회원(가입 시점에 별도 동의 단계가 없어 첫 로그인 시
     * {@code SocialAuthService.login}이 곧바로 회원을 생성한다)이 로그인 후 동의를 제출하거나,
     * 이미 가입된 회원이 마케팅 수신 동의를 재동의/철회할 때 공용으로 쓴다. 가입 시와 달리 필수 항목
     * 검증을 하지 않는다 — 이미 존재하는 계정이므로 이 API를 호출하지 않았다고 계정 자체가 막히지 않는다.
     */
    @Transactional
    public void recordConsents(Member member, List<ConsentItemRequest> consents) {
        upsertAll(member, consents);
    }

    // "동의 시에만 동의 일자를 업데이트"하는 회원·타입별 단일 행
    // upsert. 기존 행이 있으면 그 자리에서 갱신하고(MemberConsent.applyConsent), 없으면 새로
    // 만든다 — 더 이상 append-only 이력이 아니다(그 역할은 ConsentDocument가 대신한다).
    private void upsertAll(Member member, List<ConsentItemRequest> consents) {
        consents.forEach(c -> {
            ConsentDocument document = resolveDocument(c.getDocumentId());
            consentPort.findByMember_IdAndType(member.getId(), document.getType())
                    .ifPresentOrElse(
                            existing -> existing.applyConsent(c.getAgreed(), document),
                            () -> consentPort.save(
                                    new MemberConsent(member, document.getType(), c.getAgreed(), document))
                    );
        });
    }

    private ConsentDocument resolveDocument(Long documentId) {
        return consentPort.findById(documentId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 약관 문서입니다: " + documentId));
    }

    /** 회원 본인의 타입별 현재 동의 상태 조회 — 타입 하나당 최대 1건(더 이상 이력 전체가 아님). */
    public ConsentHistoryResponse getHistory(Long memberId) {
        List<ConsentHistoryItem> items = consentPort.findByMember_Id(memberId).stream()
                .map(ConsentHistoryItem::from)
                .toList();
        return new ConsentHistoryResponse(items);
    }
}
