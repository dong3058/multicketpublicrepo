package com.yeogong.demo.payment.service;

import com.yeogong.demo.exception.IniServiceTemporarilyDisabledException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 계좌 인증(business auth) 엔드포인트를 즉시 막는 임시 조치(task.md, "KG이니시스 API 임시 비활성화" 항목) —
 * 계약/심사 사정으로 KG이니시스 계좌인증(acctchk)을 당분간 실제로 쓸 수 없어졌다. AML "정보등록"/"지급요청"/
 * "송금결과"를 호출하는 서비스(PlatformPartnerClientService/PlatformTransferClientService)는
 * 2026-11-27(feat/settlement)에 가드를 걷어 이 가드 대상이 아니다.
 *
 * <p>{@code PortOneAvailabilityGuard}(서킷브레이커 상태에 따라 동적으로 열고 닫힘)와 달리, 이 가드는
 * 항상 막는다 — KG이니시스 쪽 사정이 풀려 다시 열어야 할 때는 이 클래스를 호출하는 지점에서
 * {@link #assertAvailable()} 호출만 제거하면 된다 — 그 아래 서비스/도메인 로직은 전혀 건드리지
 * 않았다.</p>
 *
 * <p><b>호출 지점(컨트롤러 + 백그라운드 둘 다):</b> 사용자/관리자가 직접 트리거하는
 * {@code BusinessAuthController#submit}/{@code #update}/{@code #confirmVerification} 3곳 — 계좌인증을 거쳐야만
 * 정보등록으로 이어지는 진입점이라, 여기만 막으면 신규 계좌 인증 제출이 막힌다. 회원 탈퇴 시 파트너 탈퇴 표시
 * ({@code PlatformPartnerClientService#markPartnerWithdrawn})처럼 이미 등록된 파트너를 다루는 백그라운드 경로는
 * 막지 않는다.</p>
 *
 * <p><b>막힌 범위:</b> 위 지점들만 막는다. 정산 row 생성 배치({@code SettlementCreationService}),
 * 기존 주문/결제 프로세스처럼 KG이니시스를 직접 호출하지 않는 조회·생성 로직은 이 가드와 무관하게
 * 그대로 동작한다(task.md 2번). creator의 계좌 인증 완료 여부 게이트({@code @RequireBusinessAuth},
 * 공연 등록 등에 사용)는 신규 <b>creator</b> 회원에 한해 {@code Member.businessAuthCompleted}
 * 기본값을 {@code true}로 세팅하고(AUDIENCE/MASTER는 해당 없음 — 이 플래그 자체를 쓰지 않음) 기존
 * creator도 마이그레이션으로 일괄 채워서, 계좌 인증 프로세스 자체는 막혀 있어도 이 게이트에 걸리지
 * 않도록 했다(task.md 3번, {@code 076-business-auth-completed-temp-true.sql} changelog 참고).</p>
 */
@Component
@Slf4j
public class IniServiceAvailabilityGuard {

    /**
     * 항상 {@link IniServiceTemporarilyDisabledException}을 던진다 — 호출부(컨트롤러)가 KG이니시스
     * API 호출·그 앞뒤의 DB 조회/저장까지 전부 생략하도록 메서드 맨 위에서 막는다.
     */
    public void assertAvailable() {
        log.warn("[IniServiceAvailabilityGuard] KG이니시스 API 임시 비활성화 상태라 요청을 막습니다.");
        throw new IniServiceTemporarilyDisabledException(
                "현재 해당 기능은 일시적으로 이용할 수 없습니다. 잠시 후 다시 시도해주세요.");
    }
}
