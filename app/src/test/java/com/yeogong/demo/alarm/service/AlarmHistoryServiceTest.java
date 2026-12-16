package com.yeogong.demo.alarm.service;

import com.yeogong.demo.alarm.dto.AlarmHistoryCursorResponse;
import com.yeogong.demo.alarm.port.AlarmHistoryPort;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@link AlarmHistoryService} — 로그인한 회원 본인의 id로만 이력을 조회하는 단순 위임. */
@ExtendWith(MockitoExtension.class)
class AlarmHistoryServiceTest {

    @Mock private AlarmHistoryPort alarmHistoryPort;
    @Mock private MemberService memberService;

    @InjectMocks
    private AlarmHistoryService service;

    @Test
    @DisplayName("로그인 회원의 id와 커서를 그대로 넘겨 조회 결과를 돌려준다")
    void getMyList_delegatesWithLoginMemberId() {
        Member member = mock(Member.class);
        when(member.getId()).thenReturn(7L);
        when(memberService.securityMemberRead()).thenReturn(member);
        AlarmHistoryCursorResponse page = new AlarmHistoryCursorResponse(List.of(), false);
        when(alarmHistoryPort.getList(7L, 120L)).thenReturn(page);

        assertThat(service.getMyList(120L)).isSameAs(page);
        verify(alarmHistoryPort).getList(7L, 120L);
    }
}
