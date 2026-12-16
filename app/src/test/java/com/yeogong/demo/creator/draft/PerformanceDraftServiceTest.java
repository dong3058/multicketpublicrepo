package com.yeogong.demo.creator.draft;

import com.yeogong.demo.creator.draft.port.PerformanceDraftPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * task.md 6-7 — 공연 등록 임시저장(draft). 창작자 1명당 draft 1개(upsert)만 유지하며,
 * content는 자유 형식 JSON을 문자열로 저장했다가 조회 시 그대로 복원해야 한다.
 */
@ExtendWith(MockitoExtension.class)
class PerformanceDraftServiceTest {

    @Mock private PerformanceDraftPort performanceDraftPort;
    @Mock private MemberService memberService;

    private PerformanceDraftService performanceDraftService;

    private static final Long MEMBER_ID = 1L;

    @BeforeEach
    void setUp() {
        performanceDraftService = new PerformanceDraftService(
                performanceDraftPort, memberService, new ObjectMapper());
        when(memberService.securityMemberRead()).thenReturn(buildMember());
    }

    @Test
    @DisplayName("저장된 draft가 없으면 신규 생성한다")
    void save_noExisting_creates() {
        when(performanceDraftPort.findByMemberId(MEMBER_ID)).thenReturn(Optional.empty());
        when(performanceDraftPort.save(any())).thenAnswer(invocation -> {
            PerformanceDraft saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 10L);
            return saved;
        });

        PerformanceDraftResponse response = performanceDraftService.save(
                new PerformanceDraftRequest(Map.of("title", "레미제라블")));

        ArgumentCaptor<PerformanceDraft> captor = ArgumentCaptor.forClass(PerformanceDraft.class);
        verify(performanceDraftPort).save(captor.capture());
        assertThat(captor.getValue().getMemberId()).isEqualTo(MEMBER_ID);
        assertThat(response.getContent()).containsEntry("title", "레미제라블");
    }

    @Test
    @DisplayName("이미 draft가 있으면 upsert — 새로 저장하지 않고 기존 내용을 갈아끼운다")
    void save_existing_updatesInPlace() {
        PerformanceDraft existing = PerformanceDraft.builder()
                .memberId(MEMBER_ID)
                .content("{\"title\":\"기존\"}")
                .build();
        when(performanceDraftPort.findByMemberId(MEMBER_ID)).thenReturn(Optional.of(existing));

        PerformanceDraftResponse response = performanceDraftService.save(
                new PerformanceDraftRequest(Map.of("title", "레미제라블")));

        verify(performanceDraftPort, never()).save(any());
        assertThat(existing.getContent()).contains("레미제라블");
        assertThat(response.getContent()).containsEntry("title", "레미제라블");
    }

    @Test
    @DisplayName("저장된 draft가 없으면 조회 결과는 null이다(오류 아님)")
    void get_noExisting_returnsNull() {
        when(performanceDraftPort.findByMemberId(MEMBER_ID)).thenReturn(Optional.empty());

        assertThat(performanceDraftService.get()).isNull();
    }

    @Test
    @DisplayName("저장한 내용을 그대로 복원한다")
    void get_existing_roundTripsContent() {
        PerformanceDraft existing = PerformanceDraft.builder()
                .memberId(MEMBER_ID)
                .content("{\"title\":\"레미제라블\",\"amount\":300}")
                .build();
        when(performanceDraftPort.findByMemberId(MEMBER_ID)).thenReturn(Optional.of(existing));

        PerformanceDraftResponse response = performanceDraftService.get();

        assertThat(response.getContent()).containsEntry("title", "레미제라블");
        assertThat(response.getContent()).containsEntry("amount", 300);
    }

    @Test
    @DisplayName("삭제는 본인 memberId 기준으로 위임한다")
    void delete_delegatesByMemberId() {
        performanceDraftService.delete();

        verify(performanceDraftPort, times(1)).deleteByMemberId(MEMBER_ID);
    }

    private Member buildMember() {
        Member member = Member.builder()
                .email("test@test.com")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.CREATOR)
                .memberStatus(MemberStatus.COMPLETE)
                .build();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        return member;
    }
}
