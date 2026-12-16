package com.yeogong.demo.block;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.block.Block;
import com.yeogong.demo.block.dto.BlockCursorResponse;
import com.yeogong.demo.block.port.BlockPort;
import com.yeogong.demo.block.service.BlockService;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * {@link BlockService} — task.md 3번(공연 차단) 로직 검증. 실제 쿼리 없이 협력 객체 3개
 * ({@link BlockPort}/{@link AdvancePerformanceRepository}/{@link MemberService})를 전부 mock으로 두고
 * 분기·위임만 확인한다 — 실제 쿼리 검증은
 * {@link BlockRepositoryAdvanceTest}(실 DB) 쪽 책임이다.
 */
@ExtendWith(MockitoExtension.class)
class BlockServiceTest {

    private static final Long MEMBER_ID = 1L;
    private static final Long PERFORMANCE_ID = 10L;

    @Mock private BlockPort blockPort;
    @Mock private PerformancePort performancePort;
    @Mock private MemberService memberService;

    @InjectMocks private BlockService blockService;

    private Member member;
    private Performance performance;

    @BeforeEach
    void setUp() {
        member = Member.builder()
                .email("audience@test.com")
                .nickName("관객")
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .loginType(LoginType.LOCAL)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);

        performance = mock(Performance.class);
    }

    @Nested
    @DisplayName("block — 차단 추가")
    class BlockTests {

        @Test
        @DisplayName("처음 차단하는 공연이면 새 Block을 save한다")
        void firstTimeBlock_savesNewBlock() {
            when(memberService.securityMemberRead()).thenReturn(member);
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(performance);
            when(performance.isKopisLinked()).thenReturn(false);
            when(blockPort.findByMemberIdAndPerformanceId(MEMBER_ID, PERFORMANCE_ID))
                    .thenReturn(Optional.empty());

            blockService.block(PERFORMANCE_ID);

            verify(blockPort).save(argThat(saved ->
                    saved.getMember() == member && saved.getPerformance() == performance));
        }

        @Test
        @DisplayName("이전에 soft-delete된 차단이 있으면 restore()로 복원하고 save는 호출하지 않는다")
        void previouslyUnblocked_restoresExistingRow() {
            Block existing = Block.builder().member(member).performance(performance).build();
            existing.softDelete();
            when(memberService.securityMemberRead()).thenReturn(member);
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(performance);
            when(performance.isKopisLinked()).thenReturn(false);
            when(blockPort.findByMemberIdAndPerformanceId(MEMBER_ID, PERFORMANCE_ID))
                    .thenReturn(Optional.of(existing));

            blockService.block(PERFORMANCE_ID);

            assertThat(existing.isDeleted()).isFalse();
            verify(blockPort, never()).save(any());
        }

        @Test
        @DisplayName("이미 차단(soft-delete 아님) 중인 공연을 다시 차단해도 멱등하게 아무 것도 바뀌지 않는다")
        void alreadyBlocked_staysBlockedWithoutSideEffect() {
            Block existing = Block.builder().member(member).performance(performance).build();
            when(memberService.securityMemberRead()).thenReturn(member);
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(performance);
            when(performance.isKopisLinked()).thenReturn(false);
            when(blockPort.findByMemberIdAndPerformanceId(MEMBER_ID, PERFORMANCE_ID))
                    .thenReturn(Optional.of(existing));

            blockService.block(PERFORMANCE_ID);

            assertThat(existing.isDeleted()).isFalse();
            verify(blockPort, never()).save(any());
        }

        @Test
        @DisplayName("KOPIS 연동 공연(kopisId 있음)을 차단하면 IllegalArgumentException이 발생하고 저장되지 않는다")
        void kopisPerformance_throwsAndDoesNotSave() {
            when(memberService.securityMemberRead()).thenReturn(member);
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(performance);
            when(performance.isKopisLinked()).thenReturn(true);

            assertThatThrownBy(() -> blockService.block(PERFORMANCE_ID))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("KOPIS");

            verify(blockPort, never()).save(any());
            verify(blockPort, never()).findByMemberIdAndPerformanceId(any(), any());
        }
    }

    @Nested
    @DisplayName("unblock — 차단 해제")
    class UnblockTests {

        @Test
        @DisplayName("차단 기록이 있으면 softDelete()로 해제한다")
        void existingBlock_softDeletes() {
            Block existing = Block.builder().member(member).performance(performance).build();
            when(memberService.securityMemberRead()).thenReturn(member);
            when(blockPort.findByMemberIdAndPerformanceId(MEMBER_ID, PERFORMANCE_ID))
                    .thenReturn(Optional.of(existing));

            blockService.unblock(PERFORMANCE_ID);

            assertThat(existing.isDeleted()).isTrue();
        }

        @Test
        @DisplayName("차단한 적이 없으면 예외 없이 조용히 무시한다")
        void noExistingBlock_doesNothing() {
            when(memberService.securityMemberRead()).thenReturn(member);
            when(blockPort.findByMemberIdAndPerformanceId(MEMBER_ID, PERFORMANCE_ID))
                    .thenReturn(Optional.empty());

            blockService.unblock(PERFORMANCE_ID);

            verify(blockPort, never()).save(any());
        }
    }

    @Nested
    @DisplayName("getMyBlocks — 조회 위임")
    class GetMyBlocksTests {

        @Test
        @DisplayName("로그인 회원 id와 cursorId를 그대로 blockPort에 위임한다")
        void delegatesToRepositoryAdvanceWithLoginMemberId() {
            Long cursorId = 42L;
            BlockCursorResponse expected = new BlockCursorResponse(java.util.List.of(), false);
            when(memberService.securityMemberRead()).thenReturn(member);
            when(blockPort.findMyBlocks(MEMBER_ID, cursorId)).thenReturn(expected);

            BlockCursorResponse result = blockService.getMyBlocks(cursorId);

            assertThat(result).isSameAs(expected);
            verify(blockPort).findMyBlocks(MEMBER_ID, cursorId);
        }
    }
}
