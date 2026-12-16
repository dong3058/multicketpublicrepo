package com.yeogong.demo.settlement.repository;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.IniRequestId;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementMemo;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SettlementRepository}의 관리자 재시도·결과 정정 UPDATE — 시도 차수·이벤트 id 기록과 "조회 시점 상태일 때만" 조건을
 * 실제 Postgres로 본다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("SettlementRepository — 재시도·결과 정정 조건부 UPDATE")
class SettlementTransferOverrideUpdateTest {

    @Autowired private TestEntityManager em;
    @Autowired private SettlementRepository settlementRepository;

    private static final LocalDate PAY_DATE = LocalDate.of(2026, 3, 2);
    private Long settlementId;

    @BeforeEach
    void setUp() {
        Member creator = em.persist(Member.builder()
                .email("creator-" + UUID.randomUUID() + "@test.com")
                .nickName("창작자")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.CREATOR)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
        Performance performance = Performance.builder()
                .kopisId("KOPIS-" + UUID.randomUUID())
                .title("공연")
                .venue_name("테스트 공연장")
                .posterUrl("https://example.com/poster.jpg")
                .area("서울특별시")
                .member(creator)
                .isOpenRun(false)
                .build();
        performance.updateTicketAmount(100L);
        em.persist(performance);
        Settlement settlement = em.persist(new Settlement(performance, 1L, LocalDateTime.now(), creator, 9_350L,
                PAY_DATE, new SettlementMemo(10_000L, 0L, new BigDecimal("6.5"), 9_350L)));
        em.flush();
        em.clear();
        settlementId = settlement.getId();
    }

    private Settlement reload() {
        em.clear();
        return em.find(Settlement.class, settlementId);
    }

    @Test
    @DisplayName("첫 요청은 차수를 그대로 두고 이벤트 id를 기록, 실패 뒤 재시도는 차수+1·새 X-Request-ID·새 이벤트 id로 바뀐다")
    void retry_incrementsAttemptAndRecordsEventId() {
        String firstRequest = IniRequestId.generate();
        UUID firstEvent = UUID.randomUUID();
        assertThat(settlementRepository.startTransfer(settlementId, SettlementStatus.PENDING, 0, 0,
                firstRequest, firstEvent, PAY_DATE)).isEqualTo(1);
        Settlement afterFirst = reload();
        assertThat(afterFirst.getTransferAttempt()).isZero();
        assertThat(afterFirst.findTransferEventId()).contains(firstEvent);

        settlementRepository.markTransferFailed(settlementId, firstRequest, "통신 오류");

        String secondRequest = IniRequestId.generate();
        UUID secondEvent = UUID.randomUUID();
        // 차수가 이미 바뀐 뒤의 늦은 재시도(조회 시점 차수 0이 아님)는 0건
        assertThat(settlementRepository.startTransfer(settlementId, SettlementStatus.FAILED, 1, 2,
                secondRequest, secondEvent, PAY_DATE)).isZero();
        assertThat(settlementRepository.startTransfer(settlementId, SettlementStatus.FAILED, 0, 1,
                secondRequest, secondEvent, PAY_DATE)).isEqualTo(1);

        Settlement afterRetry = reload();
        assertThat(afterRetry.getStatus()).isEqualTo(SettlementStatus.PROCESSING);
        assertThat(afterRetry.getTransferAttempt()).isEqualTo(1);
        assertThat(afterRetry.getTransferId()).isEqualTo(secondRequest);
        assertThat(afterRetry.findTransferEventId()).contains(secondEvent);
        // 재시도 뒤에는 이전 시도의 X-Request-ID로 상태가 바뀌지 않는다
        assertThat(settlementRepository.markRequested(settlementId, firstRequest)).isZero();
    }

    @Test
    @DisplayName("overrideTransferResult — 조회 시점 상태일 때만 바꾸고 사유를 남기며, 같은 상태 조건 반복은 0건")
    void override_onlyFromExpectedStatus() {
        String request = IniRequestId.generate();
        settlementRepository.startTransfer(settlementId, SettlementStatus.PENDING, 0, 0, request, UUID.randomUUID(), PAY_DATE);
        settlementRepository.markTransferFailed(settlementId, request, "통신 오류");

        assertThat(settlementRepository.overrideTransferResult(settlementId, SettlementStatus.FAILED,
                SettlementStatus.REQUESTED, "[관리자 정정 → REQUESTED] 지급 확인")).isEqualTo(1);
        assertThat(settlementRepository.overrideTransferResult(settlementId, SettlementStatus.FAILED,
                SettlementStatus.REQUESTED, "다시")).isZero();

        Settlement s = reload();
        assertThat(s.getStatus()).isEqualTo(SettlementStatus.REQUESTED);
        assertThat(s.getLastTransferError()).isEqualTo("[관리자 정정 → REQUESTED] 지급 확인");
        assertThat(s.getTransferId()).isEqualTo(request);
    }

    @Test
    @DisplayName("overrideTransferResult — 사유가 null이면 기존 실패 사유를 유지한다")
    void override_nullReason_keepsError() {
        String request = IniRequestId.generate();
        settlementRepository.startTransfer(settlementId, SettlementStatus.PENDING, 0, 0, request, UUID.randomUUID(), PAY_DATE);
        settlementRepository.markTransferFailed(settlementId, request, "통신 오류");

        settlementRepository.overrideTransferResult(settlementId, SettlementStatus.FAILED, SettlementStatus.REQUESTED, null);

        assertThat(reload().getLastTransferError()).isEqualTo("통신 오류");
    }
}
