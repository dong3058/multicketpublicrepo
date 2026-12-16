package com.yeogong.demo.favorite;

import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "favorite",
        uniqueConstraints = @UniqueConstraint(name = "uq_favorite_member_ref",
                columnNames = {"member_id", "ref_id", "performance_type"}))
@Getter
@NoArgsConstructor
public class Favorite extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private Member member;

    /** 국내 Performance 또는 해외 OverseaPerformanceGroup(공연 묶음)의 PK — FK 없는 폴리모픽 참조. 대상 종류는 {@link #performanceType}로 구분한다. */
    @Column(name = "ref_id", nullable = false)
    private Long refId;

    @Enumerated(EnumType.STRING)
    @Column(name = "performance_type", nullable = false)
    private PerformanceType performanceType;

    private boolean deleted = false;

    @Builder
    public Favorite(Member member, Long refId, PerformanceType performanceType) {
        this.member = member;
        this.refId = refId;
        this.performanceType = performanceType;
    }

    public void restore() {
        this.deleted = false;
    }

    public void softDelete() {
        this.deleted = true;
    }

    /** 해외 공연 묶음이 합쳐질 때 찜을 옮겨간 묶음으로 넘긴다. */
    public void moveTo(Long refId) {
        this.refId = refId;
    }
}
