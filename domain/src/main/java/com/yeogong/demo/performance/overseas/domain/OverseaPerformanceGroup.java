package com.yeogong.demo.performance.overseas.domain;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 해외 공연 카드 한 장 — 같은 공연·같은 공연장 회차({@link OverseaPerformance})의 묶음이다. 목록·즐겨찾기·자동완성이
 * 이 id를 쓴다. 카드에 보일 값은 Ticketmaster 수집 배치의 묶음 재계산 단계가 회차들로 계산한
 * {@link OverseaGroupSnapshot}을 JDBC로 일괄 UPDATE해 채우며, 이 엔티티는 조회 전용으로 쓴다.
 */
@Entity
@Table(name = "oversea_performance_group")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OverseaPerformanceGroup extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 512)
    private String groupKey;

    // groupKey 접두어에서 정해지는 값이라 묶음이 생길 때 한 번만 채운다.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OverseaGroupKeyType keyType;

    private String ticketmasterId;
    private String name;
    private String genreId;

    @Column(length = 1000)
    private String url;

    @Column(length = 1000)
    private String imageUrl;

    private String venueName;
    private String city;

    @Enumerated(EnumType.STRING)
    private CountryCode country;

    @Enumerated(EnumType.STRING)
    private CountryTag countryTag;

    private LocalDate startDate;
    // 회차가 하나뿐이면 그 회차의 종료일(대부분 null)이고, 여러 날에 걸치면 마지막 회차 날짜다.
    private LocalDate endDate;

    private LocalDateTime salesStartDate;
    private LocalDateTime salesEndDate;

    private int eventCount;

    // 회차가 다른 묶음으로 옮겨갈 때 옮겨간 묶음 id를 남긴다. 이 묶음이 비면 정리 단계(OverseaGroupCleanupTasklet)가
    // 즐겨찾기를 그 묶음으로 넘기고 지운다 — 재계산은 파티션별로 돌아, 묶음이 비었는지는 모든 파티션이 끝나야 안다.
    private Long mergedIntoGroupId;

    @Builder
    private OverseaPerformanceGroup(String groupKey, String ticketmasterId, String name, String genreId, String url,
                                    String imageUrl, String venueName, String city, CountryCode country,
                                    CountryTag countryTag, LocalDate startDate, LocalDate endDate,
                                    LocalDateTime salesStartDate, LocalDateTime salesEndDate, int eventCount) {
        this.groupKey = groupKey;
        this.keyType = OverseaGroupKeyType.of(groupKey);
        this.ticketmasterId = ticketmasterId;
        this.name = name;
        this.genreId = genreId;
        this.url = url;
        this.imageUrl = imageUrl;
        this.venueName = venueName;
        this.city = city;
        this.country = country;
        this.countryTag = countryTag;
        this.startDate = startDate;
        this.endDate = endDate;
        this.salesStartDate = salesStartDate;
        this.salesEndDate = salesEndDate;
        this.eventCount = eventCount;
    }

    public static OverseaPerformanceGroup create(String groupKey) {
        return OverseaPerformanceGroup.builder().groupKey(groupKey).build();
    }
}
