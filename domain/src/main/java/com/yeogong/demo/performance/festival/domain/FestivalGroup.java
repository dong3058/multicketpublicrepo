package com.yeogong.demo.performance.festival.domain;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 연극제·축제 탭의 카드 한 장 — 같은 축제·같은 연도의 축제 공연 묶음이다. 공연은 {@code performance.festival_group_id}로
 * 연결되고, 카드 값은 KOPIS 수집 배치의 묶음 재계산 단계({@code FestivalGroupingService})가 매일 다시 채운다.
 *
 * <p>관리자 합치기·소속 변경은 묶음이 아니라 공연 쪽({@code performance.festival_group_pinned})에 남는다 — 합친 뒤에도
 * 이 묶음 키로 새로 들어오는 공연은 이 묶음에 붙는다. 숨김({@link #hidden})은 재계산 뒤에도 유지되도록 묶음 행에 남긴다.</p>
 */
@Entity
@Table(name = "festival_group")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FestivalGroup extends BaseTime {

    // performance.title 컬럼 길이(VARCHAR(255)) — 넘기면 DB가 거부하므로 바꾸기 전에 막는다.
    private static final int MAX_TITLE_LENGTH = 255;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 512)
    private String groupKey;

    private String name;
    private Integer roundNo;

    @Column(nullable = false)
    private int festivalYear;

    private LocalDateTime startDate;
    private LocalDateTime endDate;

    @Column(length = 1000)
    private String posterUrl;

    private Long representativePerformanceId;

    @Column(nullable = false)
    private int performanceCount;

    @Column(nullable = false)
    private boolean hidden;

    public static FestivalGroup create(String groupKey, int festivalYear) {
        FestivalGroup group = new FestivalGroup();
        group.groupKey = groupKey;
        group.festivalYear = festivalYear;
        return group;
    }

    public void applySnapshot(FestivalGroupSnapshot snapshot) {
        this.name = snapshot.name();
        this.roundNo = snapshot.roundNo();
        this.startDate = snapshot.startDate();
        this.endDate = snapshot.endDate();
        this.posterUrl = snapshot.posterUrl();
        this.representativePerformanceId = snapshot.representativePerformanceId();
        this.performanceCount = snapshot.performanceCount();
    }

    /** 연결된 공연이 없어진 묶음 — 목록에서 빠진다. 행은 합치기·숨김 기록을 위해 남긴다. */
    public void clearPerformances() {
        this.performanceCount = 0;
        this.representativePerformanceId = null;
    }

    public void updateHidden(boolean hidden) {
        this.hidden = hidden;
    }

    /** 이 묶음의 공연을 {@code target}으로 옮기기 전 검사 — 공연 연결 이동과 재계산은 서비스가 한다. */
    public void assertMergeableInto(FestivalGroup target) {
        if (target.getId().equals(this.id)) {
            throw new IllegalArgumentException("같은 카드끼리는 합칠 수 없습니다.");
        }
    }

    /**
     * 이 카드로 옮겨 오는 공연의 새 공연명 — 공연명의 축제명 부분을 이 카드의 축제명·회차로 바꾼다. 카드 이름이 묶음 키의
     * 축제명과 같을 때만 바꾸고, 아니면(혼자 묶인 "P:공연id" 카드, 관리자가 다른 축제 공연을 모아 이름이 키와 달라진 카드,
     * 아직 공연이 없는 카드) 공연명을 그대로 둔다 — 키와 다른 이름으로 바꾸면 공연명이 다른 축제를 가리키게 된다.
     */
    public String retitle(String title) {
        boolean nameMatchesKey = name != null && FestivalName.from(name)
                .map(parsed -> FestivalGroupKey.of(parsed, festivalYear).equals(groupKey))
                .orElse(false);
        if (!nameMatchesKey) {
            return title;
        }
        String retitled = FestivalName.replaceName(title, name, roundNo);
        if (retitled.length() > MAX_TITLE_LENGTH) {
            throw new IllegalArgumentException("바꾼 공연명이 " + MAX_TITLE_LENGTH + "자를 넘습니다. title=" + retitled);
        }
        return retitled;
    }

    /** 카드 표시 이름 — 회차가 있으면 회차, 없으면 연도를 축제명 앞에 붙인다. */
    public String label() {
        return FestivalName.label(name, roundNo, festivalYear);
    }
}
