package com.yeogong.demo.settlement.repository;

import com.yeogong.demo.payment.IniRequestId;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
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
 * {@link SettlementRepository}의 지급요청 조건부 UPDATE — 기대 상태·X-Request-ID일 때만 바뀌고, 아니면 0건인지 실제
 * Postgres로 검증한다. 같은 전이를 두 번 보내면 두 번째는 0건이어야 동시 요청·중복 메시지 중 한 쪽만 반영된다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("SettlementRepository — 지급요청 조건부 UPDATE")
class SettlementTransferUpdateTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private SettlementRepository settlementRepository;

    private static final LocalDate PAY_DATE = LocalDate.of(2026, 3, 2);

    private Long settlementId;
    private String firstRequestId;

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
        firstRequestId = IniRequestId.generate();
    }

    private Settlement reload() {
        em.clear();
        return em.find(Settlement.class, settlementId);
    }

    private int start(SettlementStatus from, int attempt, String requestId, LocalDate payDate) {
        return settlementRepository.startTransfer(settlementId, from, attempt, attempt + 1, requestId, UUID.randomUUID(), payDate);
    }

    @Test
    @DisplayName("startTransfer — PENDING·같은 차수일 때 한 번만 바뀌고, 두 번째 요청은 0건이다")
    void startTransfer_onlyOnce() {
        assertThat(start(SettlementStatus.PENDING, 0, firstRequestId, PAY_DATE)).isEqualTo(1);
        assertThat(start(SettlementStatus.PENDING, 0, firstRequestId, PAY_DATE)).isZero();

        Settlement s = reload();
        assertThat(s.getStatus()).isEqualTo(SettlementStatus.PROCESSING);
        assertThat(s.getTransferId()).isEqualTo(firstRequestId);
        assertThat(s.getPayDate()).isEqualTo(PAY_DATE);
        assertThat(s.getVersion()).isEqualTo(1L);
    }

    @Test
    @DisplayName("startTransfer — 조회 이후 차수가 바뀌었으면 0건")
    void startTransfer_attemptChanged_zero() {
        assertThat(start(SettlementStatus.PENDING, 1, firstRequestId + "-1", PAY_DATE)).isZero();
    }

    @Test
    @DisplayName("다른 X-Request-ID(이전 차수 메시지)로는 바뀌지 않는다")
    void otherRequestId_zero() {
        start(SettlementStatus.PENDING, 0, firstRequestId, PAY_DATE);

        assertThat(settlementRepository.markRequested(settlementId, firstRequestId + "-9")).isZero();
        assertThat(settlementRepository.markTransferFailed(settlementId, firstRequestId + "-9", "x")).isZero();
        assertThat(reload().getStatus()).isEqualTo(SettlementStatus.PROCESSING);
    }

    @Test
    @DisplayName("PROCESSING → REQUESTED는 한 번만, 같은 전이 반복은 0건")
    void markRequested_onlyOnce() {
        start(SettlementStatus.PENDING, 0, firstRequestId, PAY_DATE);

        assertThat(settlementRepository.markRequested(settlementId, firstRequestId)).isEqualTo(1);
        assertThat(settlementRepository.markRequested(settlementId, firstRequestId)).isZero();
        assertThat(reload().getStatus()).isEqualTo(SettlementStatus.REQUESTED);
    }

    @Test
    @DisplayName("markTransferFailed — PROCESSING일 때만 FAILED·X-Request-ID 유지, 이미 REQUESTED면 0건")
    void markTransferFailed() {
        start(SettlementStatus.PENDING, 0, firstRequestId, PAY_DATE);

        assertThat(settlementRepository.markTransferFailed(settlementId, firstRequestId, "지급요청 거절")).isEqualTo(1);
        assertThat(settlementRepository.markRequested(settlementId, firstRequestId)).isZero();

        Settlement s = reload();
        assertThat(s.getStatus()).isEqualTo(SettlementStatus.FAILED);
        assertThat(s.getTransferId()).isEqualTo(firstRequestId);
        assertThat(s.getLastTransferError()).isEqualTo("지급요청 거절");

        // 관리자 재시도 — FAILED에서 새 차수·새 X-Request-ID로 다시 시작할 수 있고, 접수된 뒤에는 실패로 바뀌지 않는다.
        String secondRequestId = IniRequestId.generate();
        assertThat(start(SettlementStatus.FAILED, 1, secondRequestId, PAY_DATE.plusDays(1))).isEqualTo(1);
        settlementRepository.markRequested(settlementId, secondRequestId);
        assertThat(settlementRepository.markTransferFailed(settlementId, secondRequestId, "x")).isZero();
    }

}
