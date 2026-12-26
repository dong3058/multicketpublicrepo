package com.yeogong.demo.performancenotice.repository;

import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performancenotice.PerformanceNotice;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeCursorResponse;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeItemDto;
import com.yeogong.demo.ticket.entity.TicketDate;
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
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 공연 공지 조회 쿼리({@link PerformanceNoticeAdvanceRepository})와 소유자 조회({@link PerformanceNoticeRepository})를
 * 실제 Postgres로 검증한다.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, PerformanceNoticeAdvanceRepository.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("PerformanceNoticeAdvanceRepository — 공연 공지 조회 쿼리 검증")
class PerformanceNoticeAdvanceRepositoryTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private PerformanceNoticeAdvanceRepository advanceRepository;

    @Autowired
    private PerformanceNoticeRepository noticeRepository;

    private Member creator;
    private Performance performance;
    private Performance otherPerformance;
    private TicketDate ticketDate1;
    private TicketDate ticketDate2;

    @BeforeEach
    void setUp() {
        creator = persistMember("creator-" + UUID.randomUUID() + "@test.com", MemberType.CREATOR);
        performance = persistPerformance(creator);
        otherPerformance = persistPerformance(creator);
        ticketDate1 = persistTicketDate(performance, LocalDateTime.now().plusDays(7));
        ticketDate2 = persistTicketDate(performance, LocalDateTime.now().plusDays(8));
        em.flush();
        em.clear();
    }

    @Nested
    @DisplayName("getList — 커서 페이징")
    class GetList {

        @Test
        @DisplayName("공지가 없으면 빈 목록, hasNext=false")
        void empty() {
            PerformanceNoticeCursorResponse res = advanceRepository.getList(performance.getId(), null);

            assertThat(res.items()).isEmpty();
            assertThat(res.hasNext()).isFalse();
        }

        @Test
        @DisplayName("최근 등록순으로 10건씩, 커서로 다음 페이지를 이어서 읽는다")
        void cursorPaging_latestFirst() {
            List<Long> ids = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                ids.add(persistNotice(performance, null, "공지" + i).getId());
            }
            em.flush();
            em.clear();

            PerformanceNoticeCursorResponse first = advanceRepository.getList(performance.getId(), null);
            assertThat(first.hasNext()).isTrue();
            assertThat(first.items()).hasSize(10);
            assertThat(first.items()).extracting(PerformanceNoticeItemDto::noticeId)
                    .containsExactlyElementsOf(ids.reversed().subList(0, 10));

            Long cursor = first.items().get(9).noticeId();
            PerformanceNoticeCursorResponse second = advanceRepository.getList(performance.getId(), cursor);
            assertThat(second.hasNext()).isFalse();
            assertThat(second.items()).extracting(PerformanceNoticeItemDto::noticeId)
                    .containsExactly(ids.get(1), ids.get(0));
        }

        @Test
        @DisplayName("정확히 10건이면 hasNext=false")
        void exactlyPageSize_noNext() {
            for (int i = 0; i < 10; i++) {
                persistNotice(performance, null, "공지" + i);
            }
            em.flush();
            em.clear();

            PerformanceNoticeCursorResponse res = advanceRepository.getList(performance.getId(), null);

            assertThat(res.items()).hasSize(10);
            assertThat(res.hasNext()).isFalse();
        }

        @Test
        @DisplayName("다른 공연의 공지는 포함되지 않고, 회차 대상 공지도 같은 목록에 나온다")
        void onlyThisPerformance() {
            PerformanceNotice whole = persistNotice(performance, null, "전체");
            PerformanceNotice session = persistNotice(performance, ticketDate1, "회차");
            persistNotice(otherPerformance, null, "다른 공연");
            em.flush();
            em.clear();

            PerformanceNoticeCursorResponse res = advanceRepository.getList(performance.getId(), null);

            assertThat(res.items()).extracting(PerformanceNoticeItemDto::noticeId)
                    .containsExactly(session.getId(), whole.getId());
            PerformanceNoticeItemDto sessionDto = res.items().get(0);
            assertThat(sessionDto.ticketDateId()).isEqualTo(ticketDate1.getId());
            assertThat(sessionDto.ticketDateEnableDate()).isNotNull();
            assertThat(sessionDto.performanceId()).isEqualTo(performance.getId());
            assertThat(sessionDto.createDate()).isNotNull();
        }
    }

    @Nested
    @DisplayName("hasSuccessOrder — 관객 열람 권한")
    class HasSuccessOrder {

        @Test
        @DisplayName("이 공연의 SUCCESS 주문이 있으면 true")
        void success_true() {
            Member audience = persistMember("a-" + UUID.randomUUID() + "@test.com", MemberType.AUDIENCE);
            persistOrder(audience, performance, ticketDate1, TicketOrderStatus.SUCCESS);
            em.flush();

            assertThat(advanceRepository.hasSuccessOrder(audience.getId(), performance.getId())).isTrue();
        }

        @Test
        @DisplayName("PENDING·CANCEL·FAIL 주문만 있으면 false")
        void nonSuccess_false() {
            Member audience = persistMember("a-" + UUID.randomUUID() + "@test.com", MemberType.AUDIENCE);
            persistOrder(audience, performance, ticketDate1, TicketOrderStatus.PENDING);
            persistOrder(audience, performance, ticketDate1, TicketOrderStatus.CANCEL);
            persistOrder(audience, performance, ticketDate1, TicketOrderStatus.FAIL);
            em.flush();

            assertThat(advanceRepository.hasSuccessOrder(audience.getId(), performance.getId())).isFalse();
        }

        @Test
        @DisplayName("다른 공연의 SUCCESS 주문은 권한이 되지 않는다")
        void otherPerformance_false() {
            Member audience = persistMember("a-" + UUID.randomUUID() + "@test.com", MemberType.AUDIENCE);
            TicketDate otherDate = persistTicketDate(otherPerformance, LocalDateTime.now().plusDays(3));
            persistOrder(audience, otherPerformance, otherDate, TicketOrderStatus.SUCCESS);
            em.flush();

            assertThat(advanceRepository.hasSuccessOrder(audience.getId(), performance.getId())).isFalse();
        }

        @Test
        @DisplayName("다른 회원의 SUCCESS 주문은 권한이 되지 않는다")
        void otherMember_false() {
            Member audience = persistMember("a-" + UUID.randomUUID() + "@test.com", MemberType.AUDIENCE);
            Member other = persistMember("o-" + UUID.randomUUID() + "@test.com", MemberType.AUDIENCE);
            persistOrder(other, performance, ticketDate1, TicketOrderStatus.SUCCESS);
            em.flush();

            assertThat(advanceRepository.hasSuccessOrder(audience.getId(), performance.getId())).isFalse();
        }
    }

    @Nested
    @DisplayName("PerformanceNoticeRepository.findOwnerIdByNoticeId")
    class OwnerId {

        @Test
        @DisplayName("공지가 속한 공연의 작성자 id를 반환")
        void owner() {
            PerformanceNotice notice = persistNotice(performance, null, "공지");
            em.flush();
            em.clear();

            assertThat(noticeRepository.findOwnerIdByNoticeId(notice.getId())).contains(creator.getId());
        }

        @Test
        @DisplayName("없는 공지면 빈 값")
        void notFound() {
            assertThat(noticeRepository.findOwnerIdByNoticeId(Long.MAX_VALUE)).isEmpty();
        }
    }

    // ───────── 픽스처 ─────────

    private Member persistMember(String email, MemberType type) {
        return em.persist(Member.builder()
                .email(email)
                .nickName("테스터")
                .loginType(LoginType.LOCAL)
                .memberType(type)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private Performance persistPerformance(Member owner) {
        Performance perf = Performance.builder()
                .kopisId("KOPIS-" + UUID.randomUUID())
                .title("테스트 공연")
                .venue_name("테스트 공연장")
                .posterUrl("https://example.com/poster.jpg")
                .area("서울특별시")
                .member(owner)
                .build();
        return em.persist(perf);
    }

    private TicketDate persistTicketDate(Performance perf, LocalDateTime enableDate) {
        return em.persist(TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), perf))
                .enableDate(enableDate)
                .amountLeft(50L)
                .build());
    }

    private Order persistOrder(Member member, Performance perf, TicketDate ticketDate, TicketOrderStatus status) {
        return em.persist(Order.builder()
                .member(member)
                .paymentKey("pk-" + UUID.randomUUID())
                .ticketDate(ticketDate)
                .performance(perf)
                .ticketOrderStatus(status)
                .build());
    }

    private PerformanceNotice persistNotice(Performance perf, TicketDate ticketDate, String title) {
        return em.persist(PerformanceNotice.builder()
                .performance(em.find(Performance.class, perf.getId()))
                .ticketDateId(ticketDate != null ? ticketDate.getId() : null)
                .ticketDateEnableDate(ticketDate != null ? ticketDate.getEnableDate() : null)
                .title(title)
                .content("본문")
                .build());
    }
}
