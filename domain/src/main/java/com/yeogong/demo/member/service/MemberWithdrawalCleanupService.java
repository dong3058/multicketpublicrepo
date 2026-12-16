package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.business.port.BusinessAuthPort;
import com.yeogong.demo.report.port.ReportPort;
import com.yeogong.demo.inquiry.port.InquiryPort;
import com.yeogong.demo.creator.draft.port.PerformanceDraftPort;
import com.yeogong.demo.consent.port.ConsentPort;
import com.yeogong.demo.favorite.port.FavoritePort;
import com.yeogong.demo.block.port.BlockPort;
import com.yeogong.demo.member.domain.entity.Member;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 회원 탈퇴 데이터 정리. 정리 기준(docs/MEMBER_LINKED_TABLES.md):
 * <ul>
 *     <li>회원 개인에게만 의미가 있는 데이터(찜/차단/약관 동의/공연 등록 임시저장/계좌 인증)와 회원 본인이 쓴
 *     문의·신고는 행째 지운다.</li>
 *     <li>공연/주문/정산과 관리자가 작성·처리한 기록은 지우지 않는다 — FK를 없애고 member_id 값만 남겨 두며,
 *     조회 시 회원이 없으면 {@link com.yeogong.demo.member.domain.MemberFallback}이 기본값을 채운다.</li>
 * </ul>
 *
 * <p>정리는 두 번에 나눠 한다. member row와 계좌 인증은 MQ 후처리의 이니시스 파트너 탈퇴 표시
 * ({@code PlatformPartnerClientService.markPartnerWithdrawn})이 다시 읽어야 해서, 탈퇴 요청 트랜잭션에서는
 * 회원을 DELETED로만 바꿔두고 후처리의 맨 마지막({@link #purgeMember})에 지운다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemberWithdrawalCleanupService {

    private final FavoritePort favoritePort;
    private final BlockPort blockPort;
    private final ConsentPort consentPort;
    private final PerformanceDraftPort performanceDraftPort;
    private final InquiryPort inquiryPort;
    private final ReportPort reportPort;
    private final BusinessAuthPort businessAuthPort;
    private final MemberPort memberPort;

    /** 탈퇴 요청 트랜잭션 안에서 호출 — 후처리를 기다리지 않고 바로 지워도 되는 개인 데이터를 지운다. */
    @Transactional
    public void deletePersonalData(Long memberId) {
        favoritePort.deleteAllByMemberId(memberId);
        blockPort.deleteAllByMemberId(memberId);
        consentPort.deleteAllByMemberId(memberId);
        performanceDraftPort.deleteByMemberId(memberId);
        inquiryPort.deleteAllByWriterId(memberId);
        reportPort.deleteAllByReporterId(memberId);
    }

    /**
     * MQ 탈퇴 후처리의 마지막 단계 — 계좌 인증과 member row를 지운다. 재시도로 다시 불려도 안전하다
     * (이미 지워졌으면 그대로 끝). DELETED가 아닌 회원은 탈퇴 흐름을 거치지 않은 것이므로 지우지 않는다.
     */
    @Transactional
    public void purgeMember(Long memberId) {
        Optional<Member> member = memberPort.findById(memberId);
        if (member.isEmpty()) {
            return;
        }
        if (!member.get().isDeleted()) {
            log.warn("탈퇴 상태가 아닌 회원은 삭제하지 않음 - memberId: {}, status: {}",
                    memberId, member.get().getMemberStatus());
            return;
        }
        // 탈퇴 요청 이후 남은 개인 데이터가 있으면 member FK 때문에 삭제가 막히므로 한 번 더 지운다.
        deletePersonalData(memberId);
        businessAuthPort.deleteAllByMemberId(memberId);
        memberPort.delete(member.get());
    }
}
