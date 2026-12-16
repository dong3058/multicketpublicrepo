package com.yeogong.demo.member.event;

/**
 * markPartnerWithdrawn — DELETE 타입 전용. 이니시스 파트너 탈퇴 표시 여부를 발행 시점({@link
 * com.yeogong.demo.member.service.MemberService#delete}, 아직 member/businessAuth를 들고 있는 트랜잭션 안)에
 * 미리 계산해 실어 보낸다. 소비 측(RabbitMqManager)이 이 값만 보고 분기하면 되므로, MQ 컨슈머 스레드에서
 * 회원/사업자인증 여부를 다시 조회하는 DB 접근이 없다. UPDATE 타입에는 의미가 없어 항상 false.
 *
 * <p>RabbitMqManager.processByType이 outbox 이벤트(UserDelEvent/MemberUpdateEvent)를 이 타입으로
 * 변환해 processMemberEvent에 넘기는 순수 in-process 파라미터 객체다 — MQ로 직접 발행되지 않는다.</p>
 */
public record MemberMqEvent(Long memberId, Type type, boolean markPartnerWithdrawn) {

    public MemberMqEvent(Long memberId, Type type) {
        this(memberId, type, false);
    }

    public enum Type { UPDATE, DELETE }
}
