package com.yeogong.demo.member;

import org.springframework.test.context.ActiveProfiles;
import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.block.Block;
import com.yeogong.demo.consent.adapter.ConsentPersistenceAdapter;
import com.yeogong.demo.creator.draft.adapter.PerformanceDraftPersistenceAdapter;
import com.yeogong.demo.inquiry.adapter.InquiryPersistenceAdapter;
import com.yeogong.demo.inquiry.repository.InquiryAdvanceRepository;
import com.yeogong.demo.member.adapter.MemberPersistenceAdapter;
import com.yeogong.demo.member.business.adapter.BusinessAuthPersistenceAdapter;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.report.adapter.ReportPersistenceAdapter;
import com.yeogong.demo.report.repository.ReportAdvanceRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.yeogong.demo.block.adapter.BlockPersistenceAdapter;
import com.yeogong.demo.favorite.adapter.FavoritePersistenceAdapter;
import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.MemberConsent;
import com.yeogong.demo.creator.dto.CreatorReservationRowDto;
import com.yeogong.demo.creator.draft.PerformanceDraft;
import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.repository.FavoriteRepositoryAdvance;
import com.yeogong.demo.inquiry.Inquiry;
import com.yeogong.demo.inquiry.InquiryType;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberWithdrawalCleanupService;
import com.yeogong.demo.payment.BankCode;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.repository.OrderAdvanceRepositoryImpl;
import com.yeogong.demo.payment.repository.OrderRepository;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.report.Report;
import com.yeogong.demo.report.ReportReason;
import com.yeogong.demo.report.ReportStatus;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.dto.SettlementListDto;
import com.yeogong.demo.settlement.dto.SettlementListRequest;
import com.yeogong.demo.settlement.repository.SettlementAdminRepository;
import com.yeogong.demo.settlement.repository.SettlementRepository;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.util.crypto.AccountNumberEncryptor;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 회원 탈퇴 하드 삭제 실제 DB 검증 — member row가 사라진 뒤에도 보존 데이터가 남고, 조회 쿼리가 기본값으로
 * 동작하는지 로컬 Postgres로 확인한다.
 *
 * <ul>
 *   <li>실 PostgreSQL 사용 (Replace.NONE) — application-test.yaml 기반</li>
 *   <li>스키마는 Hibernate가 만들므로(liquibase 꺼짐) 보존 테이블의 member FK가 없는 것은
 *   엔티티의 {@code @ForeignKey(NO_CONSTRAINT)}로 재현된다 — 이 테스트가 그 매핑도 함께 검증한다.</li>
 *   <li>각 테스트는 기본 @Transactional 롤백으로 격리</li>
 * </ul>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, MemberWithdrawalCleanupService.class, FavoriteRepositoryAdvance.class, FavoritePersistenceAdapter.class,
        BlockRepositoryAdvance.class, BlockPersistenceAdapter.class, OrderAdvanceRepositoryImpl.class, SettlementAdminRepository.class,
        PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class, AccountNumberEncryptor.class,
        ConsentPersistenceAdapter.class, PerformanceDraftPersistenceAdapter.class,
        InquiryPersistenceAdapter.class, InquiryAdvanceRepository.class,
        ReportPersistenceAdapter.class, ReportAdvanceRepository.class,
        BusinessAuthPersistenceAdapter.class, MemberPersistenceAdapter.class})
// 프로파일을 지정하지 않으면 기본값 dev로 떠 application-dev.yaml의 LIQUIBASE_DATABASE_URL 등을 못 찾아 컨텍스트가 안 뜬다.
@ActiveProfiles("test")
@DisplayName("회원 탈퇴 하드 삭제 — 실제 DB 검증")
class MemberWithdrawalIntegrationTest {

    // MemberPersistenceAdapter의 의존성 — 이 테스트가 쓰는 memberPort.findById/delete는 MemberRepository로만
    // 가므로, 상태 머신·Redis까지 끌고 오는 MemberAdvanceRepository는 mock으로 채운다.
    @MockitoBean private MemberAdvanceRepository memberAdvanceRepository;

    @Autowired private TestEntityManager em;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private DataSource dataSource;
    @Autowired private MemberWithdrawalCleanupService cleanupService;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderAdvanceRepositoryImpl orderAdvanceRepository;
    @Autowired private SettlementAdminRepository settlementAdminRepository;
    @Autowired private SettlementRepository settlementRepository;

    private Member withdrawn;
    private Member creator;
    private Performance performance;
    private TicketDate ticketDate;

    @BeforeEach
    void setUp() {
        withdrawn = persistMember("withdrawn@test.com", "탈퇴예정", MemberStatus.DELETED);
        creator = persistMember("creator@test.com", "창작자", MemberStatus.COMPLETE);
        performance = persistPerformance(creator);
        ticketDate = em.persist(TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), performance))
                .enableDate(LocalDateTime.now().plusDays(7))
                .amountLeft(50L)
                .build());
        flushAndClear();
    }

    // ════════════════════════════════════════════════════════════════════
    //  MemberWithdrawalCleanupService — 실제 삭제/보존 범위
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("purgeMember — 실제 삭제/보존 범위")
    class Purge {

        @Test
        @DisplayName("개인 데이터·본인 문의/신고·계좌 인증·member row는 지워지고, 주문·공연·정산·관리자 처리 기록은 member_id와 함께 남는다")
        void purge_deletesPersonalDataAndKeepsImportantData() {
            Member admin = persistMember("admin@test.com", "관리자", MemberStatus.COMPLETE);
            Long withdrawnId = withdrawn.getId();
            Member w = em.find(Member.class, withdrawnId);
            Performance perf = em.find(Performance.class, performance.getId());

            // 지워져야 하는 개인 데이터
            em.persist(Favorite.builder().member(w).refId(perf.getId()).performanceType(PerformanceType.PERFORMANCE).build());
            em.persist(Block.builder().member(w).performance(perf).build());
            ConsentDocument document = em.persist(new ConsentDocument(ConsentType.SERVICE_TERMS, "약관", BigDecimal.ONE));
            em.persist(new MemberConsent(w, ConsentType.SERVICE_TERMS, true, document));
            em.persist(PerformanceDraft.builder().memberId(withdrawnId).content("{}").build());
            em.persist(new Inquiry(w, "문의", "내용", InquiryType.GENERAL, null));
            em.persist(new Report(w, perf, ReportReason.ETC));
            em.persist(BusinessAuth.builder().memberId(withdrawnId).accountNumber("1234567890")
                    .bankCode(BankCode.KOOKMIN).partnerName("파트너").build());

            // 보존돼야 하는 데이터 — 탈퇴 회원의 주문, 관리자 기록(처리자가 탈퇴 회원인 신고)
            Order order = persistOrder(w, TicketOrderStatus.SUCCESS);
            Report handledByWithdrawn = em.persist(new Report(admin, perf, ReportReason.ETC));
            handledByWithdrawn.markHandled(w, "처리함", ReportStatus.COMPLETED);
            Inquiry respondedByWithdrawn = em.persist(new Inquiry(admin, "관리자 문의", "내용", InquiryType.GENERAL, null));
            respondedByWithdrawn.recordResponse(w, "답변");
            flushAndClear();

            cleanupService.purgeMember(withdrawnId);
            flushAndClear();

            assertThat(em.find(Member.class, withdrawnId)).isNull();
            assertThat(count("favorite", "member_id", withdrawnId)).isZero();
            assertThat(count("block", "member_id", withdrawnId)).isZero();
            assertThat(count("member_consent", "member_id", withdrawnId)).isZero();
            assertThat(count("performance_draft", "member_id", withdrawnId)).isZero();
            assertThat(count("inquiry", "member_id", withdrawnId)).isZero();
            assertThat(count("report", "member_id", withdrawnId)).isZero();
            assertThat(count("business_auth", "member_id", withdrawnId)).isZero();

            assertThat(count("orders", "member_id", withdrawnId)).isEqualTo(1);
            assertThat(count("report", "handled_by_id", withdrawnId)).isEqualTo(1);
            assertThat(count("inquiry", "responder_id", withdrawnId)).isEqualTo(1);
            assertThat(em.find(Order.class, order.getOrderId())).isNotNull();
        }

        @Test
        @DisplayName("탈퇴 회원이 창작자였어도 공연·정산 행은 남는다")
        void purge_keepsPerformanceAndSettlementOfWithdrawnCreator() {
            Member withdrawnCreator = persistMember("withdrawn-creator@test.com", "탈퇴창작자", MemberStatus.DELETED);
            Performance perf = persistPerformance(withdrawnCreator);
            Settlement settlement = persistSettlement(perf, withdrawnCreator);
            flushAndClear();

            cleanupService.purgeMember(withdrawnCreator.getId());
            flushAndClear();

            assertThat(em.find(Member.class, withdrawnCreator.getId())).isNull();
            assertThat(count("performance", "member_id", withdrawnCreator.getId())).isEqualTo(1);
            assertThat(count("settlement", "member_id", withdrawnCreator.getId())).isEqualTo(1);
            assertThat(em.find(Settlement.class, settlement.getId())).isNotNull();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  member row가 사라진 참조 조회 — 기본값 처리
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("member row가 사라진 참조 조회")
    class DanglingReference {

        @Test
        @DisplayName("MemberFallback — 사라진 회원을 가리키는 LAZY 프록시도 예외 없이 기본값을 돌려주고, id는 그대로 읽힌다")
        void memberFallback_danglingProxy_returnsDefault() {
            Order order = persistOrder(em.find(Member.class, withdrawn.getId()), TicketOrderStatus.SUCCESS);
            flushAndClear();
            cleanupService.purgeMember(withdrawn.getId());
            flushAndClear();

            Member proxy = em.find(Order.class, order.getOrderId()).getMember();

            assertThat(proxy).isNotNull();
            assertThat(proxy.getId()).isEqualTo(withdrawn.getId());
            assertThat(MemberFallback.resolve(proxy)).isEmpty();
            assertThat(MemberFallback.nickName(proxy)).isEqualTo(MemberFallback.WITHDRAWN_NICKNAME);
            assertThat(MemberFallback.email(proxy)).isNull();
        }

        @Test
        @DisplayName("SettlementAdminRepository.getList — 창작자 row가 없어도 정산이 목록에 남고 닉네임은 기본값이다")
        void settlementList_withdrawnCreator_usesDefaultNickName() {
            Member withdrawnCreator = persistMember("withdrawn-creator@test.com", "탈퇴창작자", MemberStatus.DELETED);
            Performance perf = persistPerformance(withdrawnCreator);
            Settlement settlement = persistSettlement(perf, withdrawnCreator);
            flushAndClear();
            cleanupService.purgeMember(withdrawnCreator.getId());
            flushAndClear();

            List<SettlementListDto> data = settlementAdminRepository.getList(new SettlementListRequest()).getData();

            SettlementListDto dto = data.stream().filter(d -> d.getId().equals(settlement.getId())).findFirst().orElseThrow();
            assertThat(dto.getCreatorId()).isEqualTo(withdrawnCreator.getId());
            assertThat(dto.getCreatorNickName()).isEqualTo(MemberFallback.WITHDRAWN_NICKNAME);
        }

        @Test
        @DisplayName("SettlementRepository.findByIdForTransfer — 창작자 row가 없어도 지급요청용 조회가 되고 creator id가 남는다")
        void findByIdForTransfer_withdrawnCreator_found() {
            Member withdrawnCreator = persistMember("withdrawn-creator@test.com", "탈퇴창작자", MemberStatus.DELETED);
            Settlement settlement = persistSettlement(persistPerformance(withdrawnCreator), withdrawnCreator);
            flushAndClear();
            cleanupService.purgeMember(withdrawnCreator.getId());
            flushAndClear();

            Settlement found = settlementRepository.findByIdForTransfer(settlement.getId()).orElseThrow();

            assertThat(found.getCreator().getId()).isEqualTo(withdrawnCreator.getId());
        }

        @Test
        @DisplayName("getReservationRows — 탈퇴 예매자도 명단에 남고, 예매자명은 주문 buyerName만 쓴다(없으면 null)")
        void reservationRows_withdrawnBuyer_fallsBack() {
            Member w = em.find(Member.class, withdrawn.getId());
            Order withBuyerName = persistOrder(w, TicketOrderStatus.SUCCESS);
            withBuyerName.recordBuyerInfo("주문예매자", null, null, null);
            Member w2 = persistMember("withdrawn2@test.com", "탈퇴예정2", MemberStatus.DELETED);
            Order withoutBuyerName = persistOrder(w2, TicketOrderStatus.SUCCESS);
            persistLog(withBuyerName);
            persistLog(withoutBuyerName);
            flushAndClear();
            cleanupService.purgeMember(withdrawn.getId());
            cleanupService.purgeMember(w2.getId());
            flushAndClear();

            List<CreatorReservationRowDto> rows = orderAdvanceRepository
                    .getReservationRows(performance.getId(), null, 0L, null).reservations;

            assertThat(rows).extracting(CreatorReservationRowDto::getReserverName)
                    .containsExactly("주문예매자", null);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  OrderRepository.existsByOrderIdAndMemberWithdrawn
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("existsByOrderIdAndMemberWithdrawn — 결제 확정 직전 탈퇴 체크")
    class WithdrawnCheck {

        @Test
        @DisplayName("정상 회원의 주문이면 false")
        void activeMember_false() {
            Order order = persistOrder(em.find(Member.class, creator.getId()), TicketOrderStatus.PENDING);
            flushAndClear();

            assertThat(orderRepository.existsByOrderIdAndMemberWithdrawn(order.getOrderId(), MemberStatus.DELETED)).isFalse();
        }

        @Test
        @DisplayName("DELETED(하드 삭제 전) 회원의 주문이면 true")
        void deletedMember_true() {
            Order order = persistOrder(em.find(Member.class, withdrawn.getId()), TicketOrderStatus.PENDING);
            flushAndClear();

            assertThat(orderRepository.existsByOrderIdAndMemberWithdrawn(order.getOrderId(), MemberStatus.DELETED)).isTrue();
        }

        @Test
        @DisplayName("member row까지 지워진 회원의 주문이면 true — 예전 파생 쿼리는 이 경우 false였다")
        void purgedMember_true() {
            Order order = persistOrder(em.find(Member.class, withdrawn.getId()), TicketOrderStatus.PENDING);
            flushAndClear();
            cleanupService.purgeMember(withdrawn.getId());
            flushAndClear();

            assertThat(orderRepository.existsByOrderIdAndMemberWithdrawn(order.getOrderId(), MemberStatus.DELETED)).isTrue();
        }

        @Test
        @DisplayName("없는 주문이면 false")
        void unknownOrder_false() {
            assertThat(orderRepository.existsByOrderIdAndMemberWithdrawn(-1L, MemberStatus.DELETED)).isFalse();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  090-purge-legacy-deleted-members.sql
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("090-purge-legacy-deleted-members.sql — 기존 DELETED 회원 일괄 정리")
    class LegacyPurgeMigration {

        @Test
        @DisplayName("DELETED 회원의 개인 데이터와 member row만 지우고, 정상 회원과 DELETED 회원의 주문은 그대로 둔다")
        void migration_purgesOnlyDeletedMembers() throws Exception {
            Member w = em.find(Member.class, withdrawn.getId());
            Member c = em.find(Member.class, creator.getId());
            Performance perf = em.find(Performance.class, performance.getId());
            em.persist(Favorite.builder().member(w).refId(perf.getId()).performanceType(PerformanceType.PERFORMANCE).build());
            em.persist(Favorite.builder().member(c).refId(perf.getId()).performanceType(PerformanceType.PERFORMANCE).build());
            em.persist(new Inquiry(w, "문의", "내용", InquiryType.GENERAL, null));
            em.persist(BusinessAuth.builder().memberId(w.getId()).accountNumber("1234567890")
                    .bankCode(BankCode.KOOKMIN).partnerName("파트너").build());
            persistOrder(w, TicketOrderStatus.SUCCESS);
            flushAndClear();

            runMigration("db/changelog/changes/090-purge-legacy-deleted-members.sql");

            assertThat(count("member", "id", withdrawn.getId())).isZero();
            assertThat(count("favorite", "member_id", withdrawn.getId())).isZero();
            assertThat(count("inquiry", "member_id", withdrawn.getId())).isZero();
            assertThat(count("business_auth", "member_id", withdrawn.getId())).isZero();
            assertThat(count("orders", "member_id", withdrawn.getId())).isEqualTo(1);

            assertThat(count("member", "id", creator.getId())).isEqualTo(1);
            assertThat(count("favorite", "member_id", creator.getId())).isEqualTo(1);
        }
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────

    private Member persistMember(String email, String nickName, MemberStatus status) {
        return em.persist(Member.builder()
                .email(email)
                .nickName(nickName)
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(status)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private Performance persistPerformance(Member owner) {
        Performance perf = Performance.builder()
                .title("테스트 공연")
                .venue_name("테스트 공연장")
                .area("서울특별시")
                .member(owner)
                .build();
        return em.persist(perf);
    }

    private Order persistOrder(Member buyer, TicketOrderStatus status) {
        return em.persist(Order.builder()
                .member(buyer)
                .paymentKey("pk-" + UUID.randomUUID())
                .ticketDate(em.find(TicketDate.class, ticketDate.getId()))
                .performance(em.find(Performance.class, performance.getId()))
                .ticketOrderStatus(status)
                .build());
    }

    private void persistLog(Order order) {
        em.persist(TicketPurChaseLog.builder()
                .order(order)
                .unitPrice(10_000L)
                .ticketType(TicketType.NORMAL)
                .count(1L)
                .build());
    }

    private Settlement persistSettlement(Performance perf, Member owner) {
        return em.persist(new Settlement(perf, 1L, LocalDateTime.now().minusDays(1), owner,
                10_000L, LocalDate.now(), null));
    }

    private long count(String table, String column, Long value) {
        Long result = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE " + column + " = ?", Long.class, value);
        return result == null ? 0 : result;
    }

    private void runMigration(String path) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(connection, new ClassPathResource(path));
    }

    private void flushAndClear() {
        em.flush();
        em.clear();
    }
}
