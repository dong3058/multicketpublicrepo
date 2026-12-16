package com.yeogong.demo.block;

import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 회원이 {@link BlockController}를 통해 직접 차단한 공연 — 해당 공연이 그 회원의 목록/추천 조회에
 * 더 이상 노출되지 않도록 한다. 신고(Report)와는 무관한 독립 기능이다 — 신고한다고
 * 자동으로 차단되지 않고, 차단도 신고 여부와 무관하게 언제든 가능하다. 구조는
 * {@link com.yeogong.demo.favorite.Favorite}를 그대로 본떴다 — 다만 차단 대상은 국내 {@link Performance}만
 * 지원하므로, Favorite처럼 폴리모픽 refId/performanceType을 쓰지 않고 FK를 직접 참조한다. 그중에서도
 * 창작자가 직접 등록한 공연(KOPIS 연동이 아닌 공연)만 차단 대상으로 허용한다 — 검증은
 * {@link #validateTarget}이 맡는다.
 *
 * <p>기존 {@code Favorite}에 구분 컬럼(예: {@code type=BLOCK})을 추가해 재사용하는 방법도 가능했지만,
 * {@code Favorite}는 이미 "즐겨찾기"라는 정반대 의미로 여러 곳(공연 상세의 isFavorite, 목록의 즐겨찾기
 * 배지)에서 읽히고 있어 같은 테이블에 정반대 의미의 행을 섞으면 그 읽는 쪽 전부가 필터를 신경 써야
 * 하는 위험이 생긴다. 별도 테이블로 분리해 그 위험을 애초에 없앴다.</p>
 */
@Entity
@Table(name = "block",
        uniqueConstraints = @UniqueConstraint(name = "uq_block_member_performance",
                columnNames = {"member_id", "performance_id"}))
@Getter
@NoArgsConstructor
public class Block extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private Member member;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "performance_id", nullable = false)
    private Performance performance;

    private boolean deleted = false;

    @Builder
    public Block(Member member, Performance performance) {
        this.member = member;
        this.performance = performance;
    }

    /**
     * 차단 대상 검증 — 창작자가 직접 등록한 공연만 차단할 수 있다({@code Report}와 같은 제약).
     * 새로 만들 때뿐 아니라 soft-delete된 차단을 복원할 때도 같은 규칙이 적용돼야 해서, 기존 행 조회
     * 전에 호출한다.
     */
    public static void validateTarget(Performance performance) {
        if (performance.isKopisLinked()) {
            throw new IllegalArgumentException(
                    "KOPIS 연동 공연은 차단할 수 없습니다. 창작자가 직접 등록한 공연만 차단 대상입니다. performanceId=" + performance.getId());
        }
    }

    public void restore() {
        this.deleted = false;
    }

    public void softDelete() {
        this.deleted = true;
    }
}
