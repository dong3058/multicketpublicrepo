package com.yeogong.demo.alarm.service;

import com.yeogong.demo.alarm.AlarmHistory;
import com.yeogong.demo.alarm.dto.AlarmHistoryCursorResponse;
import com.yeogong.demo.alarm.dto.AlarmReadStatusResponse;
import com.yeogong.demo.alarm.port.AlarmHistoryPort;
import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 로그인한 회원 본인의 알림 조회·읽음 처리. 알림 기록은 알림 inbox 소비측이 만든다.
 *
 * <p>푸시를 받은 기기는 띄우기 전에 {@link #getReadStatus}로 읽음 여부를 묻고, 이미 읽었으면 띄우지 않는다. 띄웠으면
 * {@link #markRead}로 읽음 표시를 남긴다 — 서버가 같은 알림을 재시도로 여러 번 보내도 사용자에게는 한 번만 보이게 하는 장치다.
 * 남의 알림 id는 존재 여부를 드러내지 않도록 없는 알림과 같은 404로 답한다.</p>
 */
@Service
@RequiredArgsConstructor
public class AlarmHistoryService {

    private final AlarmHistoryPort alarmHistoryPort;
    private final MemberService memberService;

    @Transactional(readOnly = true)
    public AlarmHistoryCursorResponse getMyList(Long cursorId) {
        Member member = memberService.securityMemberRead();
        return alarmHistoryPort.getList(member.getId(), cursorId);
    }

    @Transactional(readOnly = true)
    public AlarmReadStatusResponse getReadStatus(Long alarmId) {
        Member member = memberService.securityMemberRead();
        AlarmHistory alarm = alarmHistoryPort.findById(alarmId)
                .filter(a -> a.isOwnedBy(member.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("없는 알림입니다"));
        return new AlarmReadStatusResponse(alarm.getId(), alarm.isRead());
    }

    @Transactional
    public AlarmReadStatusResponse markRead(Long alarmId) {
        Member member = memberService.securityMemberRead();
        if (alarmHistoryPort.markRead(alarmId, member.getId()) == 0) {
            throw new ResourceNotFoundException("없는 알림입니다");
        }
        return new AlarmReadStatusResponse(alarmId, true);
    }
}
