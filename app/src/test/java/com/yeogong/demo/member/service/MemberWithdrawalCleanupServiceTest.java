package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.business.port.BusinessAuthPort;
import com.yeogong.demo.report.port.ReportPort;
import com.yeogong.demo.inquiry.port.InquiryPort;
import com.yeogong.demo.creator.draft.port.PerformanceDraftPort;
import com.yeogong.demo.consent.port.ConsentPort;
import com.yeogong.demo.favorite.port.FavoritePort;
import com.yeogong.demo.block.port.BlockPort;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemberWithdrawalCleanupServiceTest {

    private static final Long MEMBER_ID = 7L;

    @Mock private FavoritePort favoritePort;
    @Mock private BlockPort blockPort;
    @Mock private ConsentPort consentPort;
    @Mock private PerformanceDraftPort performanceDraftPort;
    @Mock private InquiryPort inquiryPort;
    @Mock private ReportPort reportPort;
    @Mock private BusinessAuthPort businessAuthPort;
    @Mock private MemberPort memberPort;

    @InjectMocks private MemberWithdrawalCleanupService cleanupService;

    @Test
    @DisplayName("deletePersonalData — 찜/차단/약관 동의/공연 임시저장/본인이 쓴 문의·신고를 지운다")
    void deletePersonalData_deletesAllPersonalTables() {
        cleanupService.deletePersonalData(MEMBER_ID);

        verify(favoritePort).deleteAllByMemberId(MEMBER_ID);
        verify(blockPort).deleteAllByMemberId(MEMBER_ID);
        verify(consentPort).deleteAllByMemberId(MEMBER_ID);
        verify(performanceDraftPort).deleteByMemberId(MEMBER_ID);
        verify(inquiryPort).deleteAllByWriterId(MEMBER_ID);
        verify(reportPort).deleteAllByReporterId(MEMBER_ID);
    }

    @Test
    @DisplayName("deletePersonalData — 계좌 인증과 member row는 건드리지 않는다(MQ 후처리의 파트너 탈퇴 표시가 다시 읽어야 함)")
    void deletePersonalData_keepsBusinessAuthAndMember() {
        cleanupService.deletePersonalData(MEMBER_ID);

        verify(businessAuthPort, never()).deleteAllByMemberId(anyLong());
        verify(memberPort, never()).delete(any());
    }

    @Test
    @DisplayName("purgeMember — DELETED 회원이면 남은 개인 데이터 → 계좌 인증 → member row 순으로 지운다")
    void purgeMember_deletedMember_deletesInOrder() {
        Member member = buildMember(MemberStatus.DELETED);
        when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(member));

        cleanupService.purgeMember(MEMBER_ID);

        InOrder inOrder = inOrder(favoritePort, businessAuthPort, memberPort);
        inOrder.verify(favoritePort).deleteAllByMemberId(MEMBER_ID);
        inOrder.verify(businessAuthPort).deleteAllByMemberId(MEMBER_ID);
        inOrder.verify(memberPort).delete(member);
    }

    @Test
    @DisplayName("purgeMember — 이미 지워진 회원이면(재시도) 아무것도 하지 않는다")
    void purgeMember_alreadyPurged_noop() {
        when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.empty());

        cleanupService.purgeMember(MEMBER_ID);

        verify(businessAuthPort, never()).deleteAllByMemberId(anyLong());
        verify(memberPort, never()).delete(any());
    }

    @Test
    @DisplayName("purgeMember — DELETED가 아닌 회원은 탈퇴 흐름을 거치지 않은 것이므로 지우지 않는다")
    void purgeMember_notDeletedMember_skips() {
        Member member = buildMember(MemberStatus.COMPLETE);
        when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(member));

        cleanupService.purgeMember(MEMBER_ID);

        verify(favoritePort, never()).deleteAllByMemberId(anyLong());
        verify(businessAuthPort, never()).deleteAllByMemberId(anyLong());
        verify(memberPort, never()).delete(any());
    }

    private Member buildMember(MemberStatus status) {
        return Member.builder()
                .email("member@test.com")
                .nickName("테스트회원")
                .memberType(MemberType.AUDIENCE)
                .memberStatus(status)
                .loginType(LoginType.LOCAL)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
    }
}
