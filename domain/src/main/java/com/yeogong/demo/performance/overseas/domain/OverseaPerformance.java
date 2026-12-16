package com.yeogong.demo.performance.overseas.domain;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;

import java.time.LocalDate;
import java.time.LocalDateTime;

// 묶음 컬럼(group_key·group_id·attraction_id 등)은 수집·백필 배치가 JDBC로 고친다. 상세·원본 메타데이터 배치가 엔티티를
// 저장할 때 바뀐 컬럼만 UPDATE해야 동시에 돌아도 그 값을 읽어 둔 옛 값으로 덮지 않는다.
@DynamicUpdate
@Entity
@Getter
@NoArgsConstructor
public class OverseaPerformance extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String ticketmasterId;

    private String name;
    private String segmentId;
    private String genreId;

    @Column(length = 1000)
    private String url;

    @Column(length = 1000)
    private String imageUrl;

    // detail fields
    @Column(columnDefinition = "TEXT")
    private String pleaseNote;

    private Double priceMin;
    private Double priceMax;
    private String priceCurrency;

    private String city;
    @Enumerated(EnumType.STRING)
    private CountryCode country;
    @Enumerated(EnumType.STRING)
    private CountryTag countryTag;
    private String address;
    // 해외 공연은 상세 화면 없이 목록 카드에서 바로 티켓마스터로 나가야 해서, 카드에
    // 표시할 공연장명을 목록 응답에도 실어줘야 한다. Ticketmaster 이벤트 상세의 venue.name을 그대로 저장.
    private String venueName;

    // Ticketmaster 응답의 dates.start/end.dateTime(UTC instant)을 KST로 환산한 날짜다 — 이
    // 앱의 LocalDateTime.now()가 항상 KST(Dockerfile -Duser.timezone=Asia/Seoul)라 다른 날짜
    // 필드들과 같은 기준으로 비교할 수 있어야 한다. dateTime이 없는(dateTBA 등) 이벤트는 null이다.
    private LocalDate startDate;
    private LocalDate endDate;

    // 공연 자체의 날짜(startDate/endDate)와는 별개인 "예매 가능 기간" — Ticketmaster 상세 API의
    // sales.public.startDateTime/endDateTime을 KST로 환산해 저장한다. 목록 필터에는 쓰지 않고 응답에만
    // 내려준다.
    private LocalDateTime salesStartDate;
    private LocalDateTime salesEndDate;

    // Ticketmaster 원본 메타데이터다. 조회·필터·정렬과 응답에는 쓰지 않는다.
    private String originTimezone;
    private Boolean spanMultipleDays;

    // 원본 값을 채웠는지 표시한다. NULL인 행이 OverseaOriginBackfillTasklet의 대상이다.
    private LocalDateTime originSyncedAt;

    private LocalDateTime detailSyncedAt;

    // 카드 묶음 기준(OverseaGroupKey). Ticketmaster 목록 응답의 첫 attraction/venue id다.
    private String attractionId;
    private String venueId;
    @Column(length = 512)
    private String groupKey;
    // groupKey에 맞는 묶음은 수집 배치의 묶음 재계산 단계가 찾아 채운다(OverseaGroupRefreshProcessor).
    private Long groupId;
    // EVENT 묶음 백필(OverseaGroupKeyBackfillTasklet)이 상세 API로 묶음 기준을 다시 확인한 시각. NULL이면 대상이다.
    private LocalDateTime groupKeySyncedAt;

    @Builder
    public OverseaPerformance(String ticketmasterId, String name, String segmentId,
                               String genreId, String url, String imageUrl,
                               String attractionId, String venueId) {
        this.ticketmasterId = ticketmasterId;
        this.name = name;
        this.segmentId = segmentId;
        this.genreId = genreId;
        this.url = url;
        this.imageUrl = imageUrl;
        this.attractionId = attractionId;
        this.venueId = venueId;
        this.groupKey = OverseaGroupKey.of(attractionId, venueId, name, ticketmasterId);
    }

    public void updateDetail(String pleaseNote, Double priceMin, Double priceMax, String priceCurrency,
                              String city, CountryCode country, String venueName, String address,
                              LocalDate startDate, LocalDate endDate,
                              LocalDateTime salesStartDate, LocalDateTime salesEndDate,
                              LocalDateTime detailSyncedAt) {
        this.pleaseNote = pleaseNote;
        this.priceMin = priceMin;
        this.priceMax = priceMax;
        this.priceCurrency = priceCurrency;
        this.city = city;
        this.country = country;
        this.countryTag = CountryTag.from(country);
        this.venueName = venueName;
        this.address = address;
        this.startDate = startDate;
        this.endDate = endDate;
        this.salesStartDate = salesStartDate;
        this.salesEndDate = salesEndDate;
        this.detailSyncedAt = detailSyncedAt;
    }

    /**
     * 원본 메타데이터를 반영한다. 이전 규칙으로 현지 날짜가 저장된 공연도 KST 기준만 남도록, 응답에 dateTime이
     * 없는 날짜는 비운다. dateTime이 있는 날짜는 건드리지 않는다.
     */
    public void applyOrigin(OverseaOriginDates origin, LocalDateTime syncedAt) {
        if (!origin.hasStartDateTime()) this.startDate = null;
        if (!origin.hasEndDateTime()) this.endDate = null;
        this.originTimezone = origin.timezone();
        this.spanMultipleDays = origin.spanMultipleDays();
        this.originSyncedAt = syncedAt;
    }

    /** 상세 API에 더 이상 없는 공연을 백필 대상에서 빼기 위해 표시만 남긴다. */
    public void markOriginSkipped(LocalDateTime syncedAt) {
        this.originSyncedAt = syncedAt;
    }

    public void assignGroup(Long groupId) {
        this.groupId = groupId;
    }
}
