package com.yeogong.demo.alarm.service;

import com.yeogong.demo.alarm.AlarmHistory;
import com.yeogong.demo.alarm.dto.AlarmReadStatusResponse;
import com.yeogong.demo.alarm.port.AlarmHistoryPort;
import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AlarmHistoryService}의 읽음 여부 조회·읽음 처리 — 본인 알림만 다루고, 남의 알림·없는 알림은 같은 404로 답한다.
 * 조회 조건·UPDATE 조건 자체는 실제 DB 테스트({@code AlarmHistoryRepositoryTest})가 본다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AlarmHistoryService — 읽음 여부 조회·읽음 처리")
class AlarmHistoryReadStatusServiceTest {

    private static final Long LOGIN_MEMBER_ID = 7L;

    @Mock private AlarmHistoryPort alarmHistoryPort;
    @Mock private MemberService memberService;

    @InjectMocks
    private AlarmHistoryService service;

    @BeforeEach
    void setUp() {
        Member member = mock(Member.class);
        // 없는 알림 테스트는 회원 id를 비교하기 전에 404로 끝나므로 lenient로 둔다.
        lenient().when(member.getId()).thenReturn(LOGIN_MEMBER_ID);
        lenient().when(memberService.securityMemberRead()).thenReturn(member);
    }

    private AlarmHistory alarm(Long id, Long ownerId, boolean read) {
        AlarmHistory alarm = new AlarmHistory();
        ReflectionTestUtils.setField(alarm, "id", id);
        ReflectionTestUtils.setField(alarm, "memberId", ownerId);
        ReflectionTestUtils.setField(alarm, "read", read);
        return alarm;
    }

    @Test
    @DisplayName("getReadStatus — 본인 알림이면 id와 읽음 여부를 돌려준다")
    void getReadStatus_own() {
        when(alarmHistoryPort.findById(120L)).thenReturn(Optional.of(alarm(120L, LOGIN_MEMBER_ID, true)));

        assertThat(service.getReadStatus(120L)).isEqualTo(new AlarmReadStatusResponse(120L, true));
    }

    @Test
    @DisplayName("getReadStatus — 남의 알림이면 존재를 드러내지 않고 404")
    void getReadStatus_otherMember_notFound() {
        when(alarmHistoryPort.findById(120L)).thenReturn(Optional.of(alarm(120L, 8L, false)));

        assertThatThrownBy(() -> service.getReadStatus(120L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("getReadStatus — 없는 알림이면 404")
    void getReadStatus_missing_notFound() {
        when(alarmHistoryPort.findById(120L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getReadStatus(120L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("markRead — 로그인 회원 id 조건으로 UPDATE하고, 1행이면 read=true를 돌려준다")
    void markRead_updated() {
        when(alarmHistoryPort.markRead(120L, LOGIN_MEMBER_ID)).thenReturn(1);

        assertThat(service.markRead(120L)).isEqualTo(new AlarmReadStatusResponse(120L, true));
        verify(alarmHistoryPort).markRead(120L, LOGIN_MEMBER_ID);
    }

    @Test
    @DisplayName("markRead — 0행(없거나 남의 알림)이면 404")
    void markRead_zeroRows_notFound() {
        when(alarmHistoryPort.markRead(120L, LOGIN_MEMBER_ID)).thenReturn(0);

        assertThatThrownBy(() -> service.markRead(120L)).isInstanceOf(ResourceNotFoundException.class);
    }
}
