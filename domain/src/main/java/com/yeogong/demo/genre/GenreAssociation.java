package com.yeogong.demo.genre;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Performance와 Member 모두 Genre와의 ManyToMany를 담당하는 단일 조인 엔티티.
 * performance 또는 member 중 하나만 설정된다.
 */
@Entity
@Table(name = "genre_association",
        indexes = {
                @Index(name = "idx_ga_performance", columnList = "performance_id"),
                @Index(name = "idx_ga_member", columnList = "member_id")
        })
@Getter
@NoArgsConstructor
public class GenreAssociation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "genre_id", nullable = false)
    private GenreEntity genre;

    // 자식(GenreAssociation) → 부모(Performance/Member) 역참조 — 부모 쪽이 이 리스트를 들고 있어서
    // JSON 직렬화 시 그대로 두면 부모→리스트→자식→부모로 순환참조가 생겨 StackOverflowError가 난다
    // (예: Member를 Redis에 캐싱할 때 관심 장르가 설정된 회원이면 실제로 걸림). 캐시에 이 역참조가
    // 필요하지 않으므로 직렬화 대상에서 제외한다.
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "performance_id")
    private Performance performance;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id")
    private Member member;

    /**
     * 조회에서 가리는 연결인지 — KOPIS 수집을 중단한 비수집 장르 연결이 true로 저장된다
     * ({@link CollectedGenrePolicy}). 데이터는 지우지 않고, 조회 쪽이 이 값만 보고 거른다.
     */
    @Column(nullable = false)
    private boolean blocked = false;

    public static GenreAssociation forPerformance(Performance performance, GenreEntity genre) {
        GenreAssociation ga = new GenreAssociation();
        ga.performance = performance;
        ga.genre = genre;
        ga.blocked = CollectedGenrePolicy.isNonCollected(genre.getGenreType());
        return ga;
    }

    public void block() {
        this.blocked = true;
    }

    public static GenreAssociation forMember(Member member, GenreEntity genre) {
        GenreAssociation ga = new GenreAssociation();
        ga.member = member;
        ga.genre = genre;
        return ga;
    }
}
