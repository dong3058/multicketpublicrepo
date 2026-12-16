package com.yeogong.demo.payment.dto;

import java.time.LocalDateTime;

/**
 * 취소 예상 금액 조회(GET) 시점에 계산되는 값 — Redis에 캐싱되어 실제 취소 처리 시점에 그대로 소비된다.
 *
 * <p>{@code expectedRefundAmount}는 {@link com.yeogong.demo.payment.entity.Order#calculateRefundAmount}
 * (관람일까지 남은 일수 기준 환불 정책)로 계산한, 조회 시점 기준 예상 환불액이다.
 * {@code currentCancelableAmount}는 취소 전 주문의 전체 결제 잔액({@code order.paidAmount})으로, PortOne
 * 취소 API 호출 시 취소 가능 잔액 일치 검증용으로 그대로 전달된다.</p>
 *
 * <p>취소 진행 플로우가 GET 조회 시점의 값을 "따로 기록"해두고 실제 취소 시점에 재계산 없이 그 값을
 * 그대로 반영하기 위한 캐시 페이로드다(task.md 1~3번) — 결제 확정 시점과 실제 취소 처리 시점 사이에
 * 관람일 기준 환불 비율 구간이 바뀌더라도, 사용자가 조회 화면에서 확인한 금액과 실제 처리되는 금액이
 * 어긋나지 않는다.</p>
 *
 * <p>{@code memberId}는 이 값을 조회(GET)한 회원이다 — 실제 취소 처리(POST) 시점에 그 요청을 보낸
 * 회원(request의 paymentId로 식별되는 "결제 취소선"에 대한 인증된 회원)과 일치하는지 Redis에 저장된
 * 이 값을 근거로 다시 한번 확인한다(task.md 5번) — DB 기반 소유권 검증({@code assertCancellable})과는
 * 별개로, "이 캐시가 지금 요청을 보낸 바로 그 회원의 조회 결과가 맞는지"를 Redis 값 자체로도 검증한다.</p>
 *
 * <p>{@code paymentMethod}/{@code cancelableUntil}은 조회 응답 보강(task.md, "취소 예상 금액
 * 조회/취소 완료 응답에 누락된 값" 항목)을 위해 함께 캐싱해 둔 order 스냅샷 값이다 — 조회 시점의
 * {@code order.paymentMethod}(환불 수단 안내용, {@link com.yeogong.demo.payment.service.RefundPeriodGuideResolver}가
 * 소비)와 {@code order.enableDate}(취소 가능 마감 시각 — {@code assertCancellable}이 이 시각 이후를
 * 취소 불가로 막는 바로 그 값)를 그대로 옮겨, 실제 취소 처리(POST) 시점에 order를 다시 조회하지 않고도
 * 응답에 그대로 실을 수 있게 한다.</p>
 */
public record CancelAmountPreview(Long expectedRefundAmount, Long currentCancelableAmount, Long memberId,
                                   String paymentMethod, LocalDateTime cancelableUntil) {
}
