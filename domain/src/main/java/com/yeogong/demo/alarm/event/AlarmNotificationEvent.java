package com.yeogong.demo.alarm.event;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.yeogong.demo.alarm.AlarmSourceType;

/**
 * 알림 outbox 이벤트(TICKET_NOTIFICATION, PERFORMANCE_NOTICE_NOTIFICATION)의 payload — 수신자 한 명에게 보낼 알림 한 건.
 * 소비측은 이 값으로 알림 기록({@code AlarmHistory})을 만들고 그 회원의 기기에 푸시를 보낸다.
 *
 * <p>수신자를 소비 시점에 다시 추리지 않고 적재 시점에 한 명씩 나눠 담는다 — 한 이벤트가 여러 명에게 보내는 묶음이면
 * 일부만 실패해도 이벤트 전체를 다시 보내야 하기 때문이다.</p>
 */
public record AlarmNotificationEvent(
        Long recipientMemberId,
        String subject,
        String body,
        AlarmSourceType sourceType,
        Long sourceId
) {
    /**
     * 수신자·제목·출처가 모두 있는지. 수신자 단위로 바뀌기 전에 적재된 옛 payload(수신자 없음, 또는 제목 없음)는
     * 같은 이벤트 타입으로 들어와도 false다.
     * 대응 컴포넌트가 없는 파생 값이라 outbox JSON에 "complete"로 끼어들면 소비측 역직렬화가 깨지므로 직렬화에서 뺀다.
     */
    @JsonIgnore
    public boolean isComplete() {
        return recipientMemberId != null && subject != null && body != null && sourceType != null && sourceId != null;
    }
}
