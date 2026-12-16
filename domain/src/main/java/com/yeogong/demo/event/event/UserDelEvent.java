package com.yeogong.demo.event.event;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * 회원 탈퇴 outbox 이벤트({@code MemberService.delete()}가 발행). {@code markPartnerWithdrawn}은
 * {@link com.yeogong.demo.member.event.MemberMqEvent#markPartnerWithdrawn()}로 그대로 전달된다.
 * 예전 이름은 archivePartner(이니시스 파트너 삭제)였다 — 배포 시점에 남아 있는 옛 payload도 같은 값으로
 * 읽도록 {@link JsonAlias}로 받는다.
 * record 전환 이유: outbox 패턴에서는 이 값이 JSON payload로 직렬화/역직렬화되므로(과거의 순수
 * in-process ApplicationEvent와 달리) Jackson이 기본 생성자 없이도 안정적으로 다룰 수 있는
 * record가 더 안전하다.
 */
public record UserDelEvent(Long memberId, @JsonAlias("archivePartner") boolean markPartnerWithdrawn) {
}
