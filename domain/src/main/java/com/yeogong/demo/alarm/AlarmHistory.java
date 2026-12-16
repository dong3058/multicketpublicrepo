package com.yeogong.demo.alarm;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 회원에게 보낸 알림 한 건의 기록 — 제목·본문·출처·읽음 여부. 푸시(FCM)는 받은 기기가 이 기록의 읽음 여부를 서버에 물어,
 * 이미 읽은 알림이면 띄우지 않는다. 그래서 같은 알림을 여러 번 다시 보내도 사용자에게는 한 번만 보인다.
 *
 * <p>id는 자체 채번하지 않고 알림 inbox 이벤트({@code inbox_event.id})의 id를 그대로 쓴다. 알림 outbox 한 건이 수신자 한 명에
 * 대응하고, 소비측이 inbox 행을 처음 만드는 같은 SQL 문장에서 이 행도 만든다({@code InboxEventRepository.tryBeginAlarmProcessing}).
 * 재시도로 같은 inbox를 다시 잡아도 같은 id라 두 번 생기지 않는다. 그래서 JPA로 저장하지 않고 조회·읽음 표시에만 쓴다.</p>
 *
 * <p>sourceId는 출처 종류마다 다른 테이블을 가리키고, member_id도 탈퇴 시 member 행이 하드 삭제되므로 둘 다 FK 없이 값만 둔다.</p>
 */
@Entity
@Getter
@NoArgsConstructor
@Table(name = "alarm_history",
        indexes = @Index(name = "idx_alarm_history_member_id", columnList = "member_id, id"))
public class AlarmHistory extends BaseTime {

    @Id
    private Long id;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(nullable = false, length = 200)
    private String subject;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false, length = 50)
    private AlarmSourceType sourceType;

    @Column(name = "source_id", nullable = false)
    private Long sourceId;

    @Column(name = "is_read", nullable = false)
    private boolean read;

    public boolean isOwnedBy(Long memberId) {
        return this.memberId.equals(memberId);
    }
}
