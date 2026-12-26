package com.yeogong.demo.admin.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.admin.port.SearchKeywordPort;
import com.yeogong.demo.admin.port.AdminPort;
import com.yeogong.demo.member.service.MemberCacheRefresher;
import com.yeogong.demo.admin.dto.*;
import com.yeogong.demo.notice.service.NoticeService;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.dto.NoticeCreateRequest;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.event.event.MemberUpdateEvent;
import org.junit.jupiter.api.Nested;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberStatusTransitionService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.ticket.dto.TicketAccountResponse;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import com.yeogong.demo.ticket.service.TicketAccountService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminServiceTest {

    @Mock private AdminPort adminPort;
    @Mock private PerformancePort performancePort;
    @Mock private MemberPort memberPort;
    @Mock private MemberStatusTransitionService memberStatusTransitionService;
    @Mock private TicketAccountService ticketAccountService;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private MemberCacheRefresher memberCacheRefresher;
    @Mock private SearchKeywordPort searchKeywordPort;
    @Mock private PerformanceUpdateService performanceUpdateService;
    @Mock private NoticeService noticeService;

    @InjectMocks private AdminService adminService;

    @Test
    @DisplayName("getDashboard: adminRepository에 위임하고 결과를 그대로 반환한다")
    void getDashboard_delegatesToRepository() {
        AdminDashboardResponse expected = new AdminDashboardResponse(3L, 45_000L, 120L, 8L, 1L, 7L);
        when(adminPort.getDashboard()).thenReturn(expected);

        AdminDashboardResponse result = adminService.getDashboard();

        assertThat(result).isSameAs(expected);
        verify(adminPort).getDashboard();
    }

    @Test
    @DisplayName("searchPerformanceList: adminRepository에 요청을 위임하고 결과를 반환한다")
    void searchPerformanceList_delegatesToRepository() {
        AdminPerformanceListRequest request = new AdminPerformanceListRequest();
        AdminPerformanceListResponse expected = new AdminPerformanceListResponse(List.of(), false);
        when(adminPort.getPerformanceList(request)).thenReturn(expected);

        AdminPerformanceListResponse result = adminService.searchPerformanceList(request);

        assertThat(result).isSameAs(expected);
        verify(adminPort).getPerformanceList(request);
    }

    @Test
    @DisplayName("searchPerformanceList: 결과에 hasNext가 false이면 그대로 반환한다")
    void searchPerformanceList_noNextPage_returnsHasNextFalse() {
        AdminPerformanceListRequest request = new AdminPerformanceListRequest();
        when(adminPort.getPerformanceList(request))
                .thenReturn(new AdminPerformanceListResponse(List.of(), false));

        AdminPerformanceListResponse result = adminService.searchPerformanceList(request);

        assertThat(result.getHasNext()).isFalse();
        assertThat(result.getData()).isEmpty();
    }

    @Test
    @DisplayName("getPerformanceDetail: 공연·티켓계정·티켓날짜를 조합하여 응답을 반환한다")
    void getPerformanceDetail_assemblesFromAllSources() {
        Long id = 1L;
        Performance performance = stubPerformance(null);

        when(performancePort.findPerformanceById(id)).thenReturn(performance);
        when(ticketAccountService.getTicketAccount(performance, null)).thenReturn(TicketAccountResponse.of(id));
        when(ticketAccountService.getTicketDatesByPerformanceId(id, null, null)).thenReturn(List.of());

        AdminPerformanceDetailResponse result = adminService.getPerformanceDetail(id);

        assertThat(result).isNotNull();
        verify(performancePort).findPerformanceById(id);
    }

    @Test
    @DisplayName("getPerformanceDetail: 크리에이터가 있는 공연이면 회원 정보를 함께 반환한다")
    void getPerformanceDetail_withCreator_includesMemberInfo() {
        Long id = 1L;
        Member creator = buildMember(100L, "작가", "creator@test.com", MemberType.CREATOR);
        Performance performance = stubPerformance(creator);

        when(performancePort.findPerformanceById(id)).thenReturn(performance);
        when(ticketAccountService.getTicketAccount(performance, null)).thenReturn(TicketAccountResponse.of(id));
        when(ticketAccountService.getTicketDatesByPerformanceId(id, null, null)).thenReturn(List.of());

        AdminPerformanceDetailResponse result = adminService.getPerformanceDetail(id);

        assertThat(result.getMemberId()).isEqualTo(100L);
        assertThat(result.getMemberNickname()).isEqualTo("작가");
        assertThat(result.getMemberEmail()).isEqualTo("creator@test.com");
        assertThat(result.getMemberType()).isEqualTo(MemberType.CREATOR);
    }

    @Test
    @DisplayName("getPerformanceDetail: 총 좌석 수(amount)는 활성 시즌 좌석 수로 채운다")
    void getPerformanceDetail_amountFromCurrentSeason() {
        Long id = 1L;
        Performance performance = stubPerformance(null);
        when(performancePort.findPerformanceById(id)).thenReturn(performance);
        when(ticketAccountService.getTicketAccount(performance, null)).thenReturn(TicketAccountResponse.of(id));
        when(ticketAccountService.getTicketDatesByPerformanceId(id, null, null)).thenReturn(List.of());
        when(ticketAccountService.findCurrentSeasonAmount(performance)).thenReturn(120L);

        assertThat(adminService.getPerformanceDetail(id).getAmount()).isEqualTo(120L);
    }

    @Test
    @DisplayName("getPerformanceDetailV2: 총 좌석 수(amount)는 활성 시즌 좌석 수로 채운다")
    void getPerformanceDetailV2_amountFromCurrentSeason() {
        Long id = 1L;
        Performance performance = stubPerformance(null);
        when(performancePort.findPerformanceById(id)).thenReturn(performance);
        when(ticketAccountService.getTicketAccountByPerformanceId(id)).thenReturn(TicketAccountResponse.of(id));
        when(ticketAccountService.getTicketDatesByPerformanceId(id)).thenReturn(List.of());
        when(ticketAccountService.findCurrentSeasonAmount(performance)).thenReturn(120L);

        assertThat(adminService.getPerformanceDetailV2(id).getAmount()).isEqualTo(120L);
    }

    @Test
    @DisplayName("getMemberList: adminRepository에 요청을 위임하고 결과를 반환한다")
    void getMemberList_delegatesToRepository() {
        AdminMemberListRequest request = new AdminMemberListRequest();
        AdminMemberListResponse expected = new AdminMemberListResponse(List.of(), false);
        when(adminPort.getMemberList(request)).thenReturn(expected);

        AdminMemberListResponse result = adminService.getMemberList(request);

        assertThat(result).isSameAs(expected);
        verify(adminPort).getMemberList(request);
    }

    @Test
    @DisplayName("getMemberDetail: 존재하는 회원이면 AdminMemberResponse를 반환한다")
    void getMemberDetail_found_returnsAdminMemberResponse() {
        Member member = buildMember(10L, "홍길동", "hong@test.com", MemberType.AUDIENCE);
        when(memberPort.findById(10L)).thenReturn(Optional.of(member));

        AdminMemberResponse result = adminService.getMemberDetail(10L);

        assertThat(result.getId()).isEqualTo(10L);
        assertThat(result.getNickName()).isEqualTo("홍길동");
    }

    @Test
    @DisplayName("getMemberDetail: genre·area가 설정된 회원이면 응답에 한글 genre 값과 area가 포함된다")
    void getMemberDetail_withGenreAndArea_includesInResponse() {
        Member member = buildMember(10L, "홍길동", "hong@test.com", MemberType.AUDIENCE);
        member.updateGenreAndRegion(List.of(GenreEntity.of(GenreType.MUSICAL)), Region.SEOUL);
        when(memberPort.findById(10L)).thenReturn(Optional.of(member));

        AdminMemberResponse result = adminService.getMemberDetail(10L);

        assertThat(result.getGenres()).containsExactly(GenreType.MUSICAL);
        assertThat(result.getRegion()).isEqualTo(Region.SEOUL);
    }

    @Test
    @DisplayName("getMemberDetail: genre·area가 null이면 응답에도 빈 리스트와 null로 반환된다")
    void getMemberDetail_withNullGenreArea_returnsNull() {
        Member member = buildMember(20L, "사용자", "user@test.com", MemberType.AUDIENCE);
        when(memberPort.findById(20L)).thenReturn(Optional.of(member));

        AdminMemberResponse result = adminService.getMemberDetail(20L);

        assertThat(result.getGenres()).isEmpty();
        assertThat(result.getRegion()).isNull();
    }

    @Test
    @DisplayName("getMemberDetail: genre=MUSICAL(뮤지컬)이면 응답에 '뮤지컬'이 반환된다")
    void getMemberDetail_genreMUSICAL_returnsKoreanValue() {
        Member member = buildMember(30L, "뮤지컬팬", "theater@test.com", MemberType.AUDIENCE);
        member.updateGenreAndRegion(List.of(GenreEntity.of(GenreType.MUSICAL)), Region.BUSAN);
        when(memberPort.findById(30L)).thenReturn(Optional.of(member));

        AdminMemberResponse result = adminService.getMemberDetail(30L);

        assertThat(result.getGenres()).containsExactly(GenreType.MUSICAL);
        assertThat(result.getRegion()).isEqualTo(Region.BUSAN);
    }

    @Test
    @DisplayName("changeMemberStatus: 회원을 찾아 MemberStatusTransitionService로 이벤트를 위임하고, 회원 캐시는 커밋 직후 MemberCacheRefresher로 바로 갱신한다")
    void changeMemberStatus_delegatesToTransitionService() {
        Member member = buildMember(1L, "크리에이터", "creator@test.com", MemberType.CREATOR);
        when(memberPort.findById(1L)).thenReturn(Optional.of(member));

        AdminMemberChangeRequest request = buildChangeRequest(1L, MemberEvent.FREEZE);
        adminService.changeMemberStatus(request);

        verify(memberStatusTransitionService).transition(member, MemberEvent.FREEZE);
        verify(memberCacheRefresher).refreshAfterCommit(1L);
    }

    @Test
    @DisplayName("changeMemberStatus: 존재하지 않는 회원 ID이면 RuntimeException이 발생한다")
    void changeMemberStatus_notFound_throwsRuntimeException() {
        when(memberPort.findById(888L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> adminService.changeMemberStatus(buildChangeRequest(888L, MemberEvent.FREEZE)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("존재하지 않는 회원");
    }

    // ════════════════════════════════════════════════════════════════════
    //  getMonthlyRevenue 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getMonthlyRevenue — 월별 크리에이터 결제·취소 통계")
    class GetMonthlyRevenueTests {

        @Test
        @DisplayName("repository가 빈 목록을 반환하면 빈 리스트를 반환한다")
        void getMonthlyRevenue_emptyRawList_returnsEmptyList() {
            when(adminPort.getMonthlyRevenue(2025, 6)).thenReturn(List.of());

            List<AdminMonthlyCreatorRevenueDto> result = adminService.getMonthlyRevenue(2025, 6);

            assertThat(result).isEmpty();
            verify(adminPort).getMonthlyRevenue(2025, 6);
        }

        @Test
        @DisplayName("크리에이터 1명, 공연 1개 — 결제·취소 금액이 그대로 반환된다")
        void getMonthlyRevenue_singleCreatorSinglePerformance_returnsCorrectAmounts() {
            AdminMonthlyRawDto raw = rawDto(1L, "c@test.com", "010-1111-2222", "크리에이터",
                    10L, "공연A", 300_000L, 30_000L);
            when(adminPort.getMonthlyRevenue(2025, 6)).thenReturn(List.of(raw));

            List<AdminMonthlyCreatorRevenueDto> result = adminService.getMonthlyRevenue(2025, 6);

            assertThat(result).hasSize(1);
            AdminMonthlyCreatorRevenueDto dto = result.get(0);
            assertThat(dto.getCreatorId()).isEqualTo(1L);
            assertThat(dto.getTotalPaymentAmount()).isEqualTo(300_000L);
            assertThat(dto.getTotalCancelAmount()).isEqualTo(30_000L);
            assertThat(dto.getPerformances()).hasSize(1);
            assertThat(dto.getPerformances().get(0).getPerformanceId()).isEqualTo(10L);
            assertThat(dto.getPerformances().get(0).getPaymentAmount()).isEqualTo(300_000L);
            assertThat(dto.getPerformances().get(0).getCancelAmount()).isEqualTo(30_000L);
        }

        @Test
        @DisplayName("크리에이터 1명, 공연 2개 — 공연별로 묶이고 totalPayment/totalCancel은 합산된다")
        void getMonthlyRevenue_singleCreatorMultiPerformance_groupsAndSumsTotals() {
            List<AdminMonthlyRawDto> raws = List.of(
                    rawDto(1L, "c@test.com", "010-0000-0000", "크리에이터", 10L, "공연A", 200_000L, 20_000L),
                    rawDto(1L, "c@test.com", "010-0000-0000", "크리에이터", 11L, "공연B", 100_000L, 10_000L)
            );
            when(adminPort.getMonthlyRevenue(2025, 6)).thenReturn(raws);

            List<AdminMonthlyCreatorRevenueDto> result = adminService.getMonthlyRevenue(2025, 6);

            assertThat(result).hasSize(1);
            AdminMonthlyCreatorRevenueDto dto = result.get(0);
            assertThat(dto.getTotalPaymentAmount()).isEqualTo(300_000L);
            assertThat(dto.getTotalCancelAmount()).isEqualTo(30_000L);
            assertThat(dto.getPerformances()).hasSize(2);
        }

        @Test
        @DisplayName("크리에이터 2명 — 각각 별도 dto로 분리된다")
        void getMonthlyRevenue_twoCreators_splitIntoSeparateDtos() {
            List<AdminMonthlyRawDto> raws = List.of(
                    rawDto(1L, "a@test.com", "010-1111-0000", "크리에이터A", 10L, "공연A", 100_000L, 0L),
                    rawDto(2L, "b@test.com", "010-2222-0000", "크리에이터B", 20L, "공연B", 200_000L, 50_000L)
            );
            when(adminPort.getMonthlyRevenue(2025, 6)).thenReturn(raws);

            List<AdminMonthlyCreatorRevenueDto> result = adminService.getMonthlyRevenue(2025, 6);

            assertThat(result).hasSize(2);
            assertThat(result).extracting(AdminMonthlyCreatorRevenueDto::getCreatorId)
                    .containsExactlyInAnyOrder(1L, 2L);
        }

        @Test
        @DisplayName("크리에이터 정보(email, phone, nickName)가 응답에 정확히 포함된다")
        void getMonthlyRevenue_creatorInfoPropagated() {
            AdminMonthlyRawDto raw = rawDto(5L, "creator@ex.com", "010-9999-8888", "닉네임",
                    99L, "공연Z", 50_000L, 5_000L);
            when(adminPort.getMonthlyRevenue(2025, 1)).thenReturn(List.of(raw));

            AdminMonthlyCreatorRevenueDto dto = adminService.getMonthlyRevenue(2025, 1).get(0);

            assertThat(dto.getCreatorEmail()).isEqualTo("creator@ex.com");
            assertThat(dto.getCreatorPhone()).isEqualTo("010-9999-8888");
            assertThat(dto.getCreatorNickName()).isEqualTo("닉네임");
        }

        @Test
        @DisplayName("취소 금액이 0인 공연도 cancelAmount 0으로 포함된다")
        void getMonthlyRevenue_zeroCancelAmount_includedAsZero() {
            AdminMonthlyRawDto raw = rawDto(1L, "c@test.com", "010-0000-0000", "크리에이터",
                    10L, "공연A", 500_000L, 0L);
            when(adminPort.getMonthlyRevenue(2025, 3)).thenReturn(List.of(raw));

            AdminMonthlyCreatorRevenueDto dto = adminService.getMonthlyRevenue(2025, 3).get(0);

            assertThat(dto.getTotalCancelAmount()).isZero();
            assertThat(dto.getPerformances().get(0).getCancelAmount()).isZero();
        }

        @Test
        @DisplayName("결제 없이 취소만 있는 공연도 paymentAmount 0으로 포함된다")
        void getMonthlyRevenue_zeroPaymentAmount_includedAsZero() {
            AdminMonthlyRawDto raw = rawDto(1L, "c@test.com", "010-0000-0000", "크리에이터",
                    10L, "공연A", 0L, 100_000L);
            when(adminPort.getMonthlyRevenue(2025, 3)).thenReturn(List.of(raw));

            AdminMonthlyCreatorRevenueDto dto = adminService.getMonthlyRevenue(2025, 3).get(0);

            assertThat(dto.getTotalPaymentAmount()).isZero();
            assertThat(dto.getTotalCancelAmount()).isEqualTo(100_000L);
        }

        @Test
        @DisplayName("크리에이터 1명, 공연 3개 — totalPayment/totalCancel 각각 3개 합산이 정확하다")
        void getMonthlyRevenue_threePerformances_sumsAllCorrectly() {
            List<AdminMonthlyRawDto> raws = List.of(
                    rawDto(1L, "c@test.com", "010-0000-0000", "크리에이터", 10L, "공연A", 100_000L, 10_000L),
                    rawDto(1L, "c@test.com", "010-0000-0000", "크리에이터", 11L, "공연B", 200_000L, 20_000L),
                    rawDto(1L, "c@test.com", "010-0000-0000", "크리에이터", 12L, "공연C", 300_000L, 30_000L)
            );
            when(adminPort.getMonthlyRevenue(2025, 12)).thenReturn(raws);

            AdminMonthlyCreatorRevenueDto dto = adminService.getMonthlyRevenue(2025, 12).get(0);

            assertThat(dto.getTotalPaymentAmount()).isEqualTo(600_000L);
            assertThat(dto.getTotalCancelAmount()).isEqualTo(60_000L);
            assertThat(dto.getPerformances()).hasSize(3);
        }

        @Test
        @DisplayName("공연 제목이 정확히 매핑된다")
        void getMonthlyRevenue_performanceTitleMappedCorrectly() {
            AdminMonthlyRawDto raw = rawDto(1L, "c@test.com", "010-0000-0000", "크리에이터",
                    10L, "햄릿 2025", 100_000L, 0L);
            when(adminPort.getMonthlyRevenue(2025, 6)).thenReturn(List.of(raw));

            AdminMonthlyPerformanceDto perf = adminService.getMonthlyRevenue(2025, 6)
                    .get(0).getPerformances().get(0);

            assertThat(perf.getPerformanceTitle()).isEqualTo("햄릿 2025");
            assertThat(perf.getPerformanceId()).isEqualTo(10L);
        }

        @Test
        @DisplayName("repository 호출 시 year/month를 그대로 전달한다")
        void getMonthlyRevenue_delegatesYearMonthToRepository() {
            when(adminPort.getMonthlyRevenue(2024, 11)).thenReturn(List.of());

            adminService.getMonthlyRevenue(2024, 11);

            verify(adminPort).getMonthlyRevenue(2024, 11);
            verify(adminPort, never()).getMonthlyRevenue(anyInt(), eq(12));
        }
    }

    private AdminMonthlyRawDto rawDto(Long creatorId, String email, String phone, String nickName,
                                      Long perfId, String perfTitle,
                                      Long paymentAmount, Long cancelAmount) {
        return new AdminMonthlyRawDto(creatorId, email, phone, nickName,
                perfId, perfTitle, paymentAmount, cancelAmount);
    }

    private Member buildMember(Long id, String nickName, String email, MemberType memberType) {
        Member member = Member.builder()
                .email(email)
                .nickName(nickName)
                .memberType(memberType)
                .memberStatus(MemberStatus.COMPLETE)
                .loginType(LoginType.LOCAL)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(member, "id", id);
        return member;
    }

    private Performance stubPerformance(Member member) {
        Performance performance = mock(Performance.class);
        when(performance.getCrewInfos()).thenReturn(List.of());
        when(performance.getGenreAssociations()).thenReturn(List.of());
        when(performance.getMember()).thenReturn(member);
        return performance;
    }

    private AdminMemberChangeRequest buildChangeRequest(Long memberId, MemberEvent event) {
        AdminMemberChangeRequest request = new AdminMemberChangeRequest();
        ReflectionTestUtils.setField(request, "memberId", memberId);
        ReflectionTestUtils.setField(request, "event", event);
        return request;
    }

    // ════════════════════════════════════════════════════════════════════
    //  deletePerformance 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("deletePerformance — 공연 삭제 위임")
    class DeletePerformanceTests {

        @Test
        @DisplayName("performanceUpdateService.deletePerformance를 위임 호출한다")
        void deletePerformance_delegatesToPerformanceUpdateService() {
            adminService.deletePerformance(1L);

            verify(performanceUpdateService).deletePerformance(1L);
        }

        @Test
        @DisplayName("performanceUpdateService가 RuntimeException을 던지면 그대로 전파된다")
        void deletePerformance_propagatesRuntimeException() {
            doThrow(new RuntimeException("없는 공연")).when(performanceUpdateService).deletePerformance(999L);

            assertThatThrownBy(() -> adminService.deletePerformance(999L))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("없는 공연");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  saveNotice 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("saveNotice — 공고 저장 위임")
    class SaveNoticeTests {

        @Test
        @DisplayName("noticeService.saveNotice를 위임 호출한다")
        void saveNotice_delegatesToNoticeService() {
            NoticeCreateRequest request = buildNoticeRequest(NoticeType.CANCEL_REFUND_FREE, "취소 환불 규정");

            adminService.saveNotice(request);

            verify(noticeService).saveNotice(request);
        }

        @Test
        @DisplayName("noticeService가 RuntimeException을 던지면 그대로 전파된다")
        void saveNotice_propagatesRuntimeException() {
            NoticeCreateRequest request = buildNoticeRequest(NoticeType.SETTLEMENT_GUIDE, "정산 안내");
            doThrow(new RuntimeException("저장 실패")).when(noticeService).saveNotice(request);

            assertThatThrownBy(() -> adminService.saveNotice(request))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("저장 실패");
        }
    }

    private NoticeCreateRequest buildNoticeRequest(NoticeType type, String content) {
        NoticeCreateRequest request = new NoticeCreateRequest();
        ReflectionTestUtils.setField(request, "type", type);
        ReflectionTestUtils.setField(request, "content", content);
        return request;
    }
}
