package com.yeogong.demo.block;

import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.block.Block;
import com.yeogong.demo.block.dto.BlockCursorResponse;
import com.yeogong.demo.block.dto.BlockItemDto;
import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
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

import java.util.List;

import static com.yeogong.demo.performance.QPerformance.performance;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link BlockRepositoryAdvance} 실제 쿼리 검증 — task.md 3번.
 *
 * <ul>
 *   <li>실 PostgreSQL 사용 (Replace.NONE), Postgres만 켜져 있으면 실행 가능하다 —
 *       {@code @DataJpaTest}는 Redis/RabbitMQ를 포함한 나머지 애플리케이션 컨텍스트를 띄우지
 *       않는다({@link ReportAdvanceRepositoryTest}와 동일한 최소 슬라이스).</li>
 *   <li>각 테스트는 기본 @Transactional 롤백으로 격리된다.</li>
 * </ul>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, BlockRepositoryAdvance.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("BlockRepositoryAdvance — 실제 쿼리 검증")
class BlockRepositoryAdvanceTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private BlockRepositoryAdvance blockRepositoryAdvance;

    @Autowired
    private JPAQueryFactory queryFactory;

    private Member member;
    private Member otherMember;

    @BeforeEach
    void setUpBaseFixture() {
        member = persistMember("audience@test.com", "관객");
        otherMember = persistMember("other@test.com", "다른관객");

        em.flush();
        em.clear();
    }

    // ════════════════════════════════════════════════════════════════════
    //  getMyBlocks
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getMyBlocks — 내 차단 목록 조회")
    class GetMyBlocks {

        @Test
        @DisplayName("차단 1건 → BlockItemDto의 공연 필드(제목/포스터/공연장)가 정확하다")
        void singleBlock_returnsCorrectDto() {
            Performance perf = persistPerformance("차단당한 공연", "포스터URL", "테스트 공연장");
            persistBlock(member, perf);
            em.flush();
            em.clear();

            BlockCursorResponse response = blockRepositoryAdvance.getMyBlocks(member.getId(), null);

            assertThat(response.getItems()).hasSize(1);
            BlockItemDto dto = response.getItems().get(0);
            assertThat(dto.getPerformanceId()).isEqualTo(perf.getId());
            assertThat(dto.getTitle()).isEqualTo("차단당한 공연");
            assertThat(dto.getPosterUrl()).isEqualTo("포스터URL");
            assertThat(dto.getVenueName()).isEqualTo("테스트 공연장");
        }

        @Test
        @DisplayName("다른 회원이 차단한 공연은 내 목록에 보이지 않는다")
        void otherMembersBlock_notIncluded() {
            Performance perf = persistPerformance("공연", null, "공연장");
            persistBlock(otherMember, perf);
            em.flush();
            em.clear();

            BlockCursorResponse response = blockRepositoryAdvance.getMyBlocks(member.getId(), null);

            assertThat(response.getItems()).isEmpty();
        }

        @Test
        @DisplayName("softDelete()된 차단은 목록에서 제외된다")
        void softDeletedBlock_excluded() {
            Performance perf = persistPerformance("공연", null, "공연장");
            Block block = persistBlock(member, perf);
            block.softDelete();
            em.flush();
            em.clear();

            BlockCursorResponse response = blockRepositoryAdvance.getMyBlocks(member.getId(), null);

            assertThat(response.getItems()).isEmpty();
        }

        @Test
        @DisplayName("차단한 공연 자체가 삭제(soft-delete)되면 목록에서 제외된다")
        void deletedPerformance_excluded() {
            Performance perf = persistPerformance("삭제될 공연", null, "공연장");
            persistBlock(member, perf);
            perf.updateDeleted(); // false → true (토글)
            em.flush();
            em.clear();

            BlockCursorResponse response = blockRepositoryAdvance.getMyBlocks(member.getId(), null);

            assertThat(response.getItems()).isEmpty();
        }

        @Test
        @DisplayName("결과는 blockId 내림차순(최신 차단이 먼저)으로 정렬된다")
        void results_areOrderedByBlockIdDesc() {
            Block first = persistBlock(member, persistPerformance("공연1", null, "공연장"));
            Block second = persistBlock(member, persistPerformance("공연2", null, "공연장"));
            Block third = persistBlock(member, persistPerformance("공연3", null, "공연장"));
            em.flush();
            em.clear();

            List<Long> blockIds = blockRepositoryAdvance.getMyBlocks(member.getId(), null)
                    .getItems().stream().map(BlockItemDto::getBlockId).toList();

            assertThat(blockIds).containsExactly(third.getId(), second.getId(), first.getId());
        }

        @Test
        @DisplayName("cursorId가 중간 id면 그보다 작은(더 이전에 차단한) id만 반환된다")
        void cursorId_excludesLaterBlocks() {
            Block first = persistBlock(member, persistPerformance("공연1", null, "공연장"));
            Block second = persistBlock(member, persistPerformance("공연2", null, "공연장"));
            Block third = persistBlock(member, persistPerformance("공연3", null, "공연장"));
            em.flush();
            em.clear();

            List<Long> blockIds = blockRepositoryAdvance.getMyBlocks(member.getId(), third.getId())
                    .getItems().stream().map(BlockItemDto::getBlockId).toList();

            assertThat(blockIds).containsExactly(second.getId(), first.getId());
        }

        @Test
        @DisplayName("결과 11건 이상 → 10건만 반환하고 hasNext=true")
        void elevenResults_hasNextTrue() {
            for (int i = 0; i < 11; i++) {
                persistBlock(member, persistPerformance("공연" + i, null, "공연장"));
            }
            em.flush();
            em.clear();

            BlockCursorResponse response = blockRepositoryAdvance.getMyBlocks(member.getId(), null);

            assertThat(response.getItems()).hasSize(10);
            assertThat(response.getHasNext()).isTrue();
        }

        @Test
        @DisplayName("결과 10건 이하 → 전체 반환하고 hasNext=false")
        void fewResults_hasNextFalse() {
            for (int i = 0; i < 3; i++) {
                persistBlock(member, persistPerformance("공연" + i, null, "공연장"));
            }
            em.flush();
            em.clear();

            BlockCursorResponse response = blockRepositoryAdvance.getMyBlocks(member.getId(), null);

            assertThat(response.getItems()).hasSize(3);
            assertThat(response.getHasNext()).isFalse();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  notBlockedByMember — AdvancePerformanceRepository가 재사용하는 상관 서브쿼리
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("notBlockedByMember — 공연 목록 제외 필터")
    class NotBlockedByMember {

        @Test
        @DisplayName("memberId가 null이면 null을 반환한다(BooleanBuilder.and(null) 무시 대상)")
        void nullMemberId_returnsNull() {
            assertThat(blockRepositoryAdvance.notBlockedByMember(null)).isNull();
        }

        @Test
        @DisplayName("내가 차단한 공연은 이 조건을 건 조회 결과에서 빠진다")
        void blockedPerformance_excludedFromQuery() {
            Performance blocked = persistPerformance("차단한 공연", null, "공연장");
            Performance notBlocked = persistPerformance("차단 안 한 공연", null, "공연장");
            persistBlock(member, blocked);
            em.flush();
            em.clear();

            List<Long> ids = queryFactory.select(performance.id)
                    .from(performance)
                    .where(blockRepositoryAdvance.notBlockedByMember(member.getId()))
                    .fetch();

            assertThat(ids).contains(notBlocked.getId());
            assertThat(ids).doesNotContain(blocked.getId());
        }

        @Test
        @DisplayName("차단을 unblock(softDelete)하면 다시 조회 결과에 포함된다")
        void unblockedPerformance_includedAgain() {
            Performance perf = persistPerformance("공연", null, "공연장");
            Block block = persistBlock(member, perf);
            block.softDelete();
            em.flush();
            em.clear();

            List<Long> ids = queryFactory.select(performance.id)
                    .from(performance)
                    .where(blockRepositoryAdvance.notBlockedByMember(member.getId()))
                    .fetch();

            assertThat(ids).contains(perf.getId());
        }

        @Test
        @DisplayName("다른 회원이 차단한 공연은 내 조회에서는 제외되지 않는다")
        void otherMembersBlock_doesNotAffectMe() {
            Performance perf = persistPerformance("공연", null, "공연장");
            persistBlock(otherMember, perf);
            em.flush();
            em.clear();

            List<Long> ids = queryFactory.select(performance.id)
                    .from(performance)
                    .where(blockRepositoryAdvance.notBlockedByMember(member.getId()))
                    .fetch();

            assertThat(ids).contains(perf.getId());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  deleteAllByMemberId / softDeleteAllByPerformanceId — 좀비 레코드 정리
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("deleteAllByMemberId / softDeleteAllByPerformanceId — 삭제 시 일괄 정리")
    class BulkSoftDelete {

        @Test
        @DisplayName("deleteAllByMemberId — 회원 탈퇴 시 그 회원의 차단은 soft-delete된 행까지 행째 지워지고 다른 회원 차단은 그대로다")
        void deleteAllByMemberId_onlyAffectsGivenMember() {
            Block mine1 = persistBlock(member, persistPerformance("공연1", null, "공연장"));
            Block mine2 = persistBlock(member, persistPerformance("공연2", null, "공연장"));
            Block others = persistBlock(otherMember, persistPerformance("공연3", null, "공연장"));
            em.flush();
            em.clear();

            blockRepositoryAdvance.deleteAllByMemberId(member.getId());
            em.clear();

            assertThat(em.find(Block.class, mine1.getId())).isNull();
            assertThat(em.find(Block.class, mine2.getId())).isNull();
            assertThat(em.find(Block.class, others.getId()).isDeleted()).isFalse();
        }

        @Test
        @DisplayName("softDeleteAllByPerformanceId — 해당 공연에 대한 차단만 전부 deleted=true가 된다")
        void softDeleteAllByPerformanceId_onlyAffectsGivenPerformance() {
            Performance target = persistPerformance("삭제되는 공연", null, "공연장");
            Performance other = persistPerformance("다른 공연", null, "공연장");
            Block onTarget1 = persistBlock(member, target);
            Block onTarget2 = persistBlock(otherMember, target);
            Block onOther = persistBlock(member, other);
            em.flush();
            em.clear();

            blockRepositoryAdvance.softDeleteAllByPerformanceId(target.getId());
            em.clear();

            assertThat(em.find(Block.class, onTarget1.getId()).isDeleted()).isTrue();
            assertThat(em.find(Block.class, onTarget2.getId()).isDeleted()).isTrue();
            assertThat(em.find(Block.class, onOther.getId()).isDeleted()).isFalse();
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  헬퍼 — 엔티티 생성·영속화
    // ══════════════════════════════════════════════════════════════════

    private Member persistMember(String email, String nickName) {
        return em.persist(Member.builder()
                .email(email)
                .nickName(nickName)
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private Performance persistPerformance(String title, String posterUrl, String venueName) {
        Performance perf = Performance.builder()
                .title(title)
                .venue_name(venueName)
                .posterUrl(posterUrl)
                .area("서울특별시")
                .build();
        return em.persist(perf);
    }

    private Block persistBlock(Member member, Performance performance) {
        return em.persist(Block.builder().member(member).performance(performance).build());
    }
}
