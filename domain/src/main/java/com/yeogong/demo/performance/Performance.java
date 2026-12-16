package com.yeogong.demo.performance;

import com.yeogong.demo.genre.GenreAssociation;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.KopisPerformanceItem;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.ColumnDefault;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Entity
@Getter
@NoArgsConstructor
public class Performance extends BaseTime {

    public static final int MAX_GENRE_COUNT = 5;
    private static final int MAX_DETAIL_IMAGE_COUNT = 5;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(unique = true)
    private String kopisId;
    private String title;
    private String venue_name;
    private LocalDateTime start_date;
    private LocalDateTime end_date;
    // 예매 가능 일자. "오픈예정" 판별(조회 시각이 이 값 이전인지)의 기준이 된다.
    // start_date/end_date(공연 상영 기간)와는 별개의 값이다.
    private LocalDateTime ticketOpenDate;
    private String runTime;
    private Integer ageLimit;
    private String posterUrl;
    // List<String> + @JdbcTypeCode(SqlTypes.ARRAY)로 매핑하면 Hibernate 6.6.8이 INSERT/UPDATE 바인딩 시
    // jsonb로 값을 보내버려 실제 컬럼(text[])과 타입이 안 맞아 매번 실패한다 — String[](네이티브 Java 배열)로
    // 매핑해야 Hibernate가 기본 배열 매핑(java.sql.Array)을 사용해 text[]로 정상 바인딩된다.
    @Column(name = "detail_image_urls", columnDefinition = "text[]")
    private String[] detailImageUrls = new String[0];
    @Column(columnDefinition = "TEXT")
    private String synopsis;
    @Enumerated(EnumType.STRING)
    private Area area;
    @Enumerated(EnumType.STRING)
    private Region region;
    private Boolean isOpenRun = false;
    private LocalDateTime syncedAt;
    // detailImageUrls와 같은 이유로 String[]로 매핑한다. KOPIS 공연은 예매처 여러 곳을 KopisTicketLinkPolicy
    // 순서대로 담고, 창작자 공연은 비어 있거나 1개다. null은 "KOPIS 공연인데 아직 예매처 백필 전"이라는
    // 표시다(096 changelog, KopisTicketLinkBackfillRunner) — 조회는 getTicketLinks()가 빈 목록으로 바꿔 준다.
    @Column(name = "ticket_links", columnDefinition = "text[]")
    private String[] ticketLinks = new String[0];
    private Long price;
    // 회원 탈퇴 시 member row가 하드 삭제돼도 이 행은 남는다 — FK 없이 member_id 값만 느슨하게 보존한다
    // (089-drop-member-fk-for-withdrawal.sql). 화면 표시는 MemberFallback으로 기본값 처리.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Member member;
    private boolean deleted = false;
    private Integer limitTime;
    @Column(columnDefinition = "TEXT")
    private String inquiryContent;
    private String organizer;
    @Column(columnDefinition = "TEXT")
    private String precautions;
    private Integer maxReservationPerPerson;

    // start_date/ticketOpenDate/end_date/price/ticketAmount는 활성 시즌(currentSeasonId) 값을 비정규화한 것이다 —
    // 목록·검색이 시즌을 조인하지 않게 하려고 둔다. 갱신은 PerformanceSeasonService.syncPerformanceSummary.
    private Long ticketAmount;

    // 활성(대표) 시즌 id. 시즌 경계는 시간이 지나며 저절로 넘어가므로, 공개 상세 조회가 실제 활성 시즌과 이 값이 다르면
    // 비정규화 값을 다시 맞춘다(PerformanceSeasonService.refreshCurrentSeason). FK는 두지 않는다 — 조회용 값이다.
    @Column(name = "current_season_id")
    private Long currentSeasonId;
    // KOPIS(공연예술통합전산망) 결제/집계 데이터 전송 여부 — 창작자가 등록/수정 시 선택한다. true인
    // 공연의 인앱 주문만 kopisrest 배치 대상이다(KopisOrderQueryRepositoryImpl, KopisDailyBatchConfig).
    // 아래 3개는 전송 on일 때만 입력받는 선택 항목이고, 비어 있으면 매퍼가 "극작가 없음" 등 기본값으로
    // 보낸다. 내한공연 여부(visitPrf)는 이 앱 공연에 해당이 없어 항상 N이라 저장하지 않는다.
    @Column(nullable = false)
    private boolean kopisSendEnabled = false;
    @Column(length = 500)
    private String prfOriginator;
    private Boolean singleSale;
    @Column(length = 500)
    private String awards;

    // 연극제·축제 탭 묶음(festival_group.id). 축제 공연에만 채워지고, 값은 KOPIS 수집 배치의 묶음 재계산과
    // 관리자 합치기·소속 변경만 바꾼다(FestivalGroupingService, FestivalGroupService).
    @Column(name = "festival_group_id")
    private Long festivalGroupId;
    // 관리자가 소속을 정한 공연. 매일 묶음 재계산이 공연명으로 다시 묶지 않고 지금 묶음에 둔다.
    // KOPIS 일괄 INSERT(PerformanceJdbcRepository)가 이 컬럼을 넣지 않아 DB 기본값이 필요하다.
    @Column(name = "festival_group_pinned", nullable = false)
    @ColumnDefault("false")
    private boolean festivalGroupPinned = false;

    @OneToMany(mappedBy = "performance", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<CrewInfo> crewInfos = new ArrayList<>();

    @OneToMany(mappedBy = "performance", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 100)
    private List<GenreAssociation> genreAssociations = new ArrayList<>();

    @Builder
    public Performance(String kopisId, String title, String venue_name, LocalDateTime start_date,
                       LocalDateTime end_date, LocalDateTime ticketOpenDate, String area, Boolean isOpenRun, String posterUrl,
                       List<String> detailImageUrls,
                       LocalDateTime syncedAt, List<String> ticketLinks, Long price, Member member,
                       String runTime, Integer ageLimit, String synopsis,
                       Integer limitTime, String inquiryContent, String organizer,
                       String precautions, Integer maxReservationPerPerson) {
        this.kopisId = kopisId;
        this.title = title;
        this.venue_name = venue_name;
        this.start_date = start_date;
        this.end_date = end_date;
        this.ticketOpenDate = ticketOpenDate;
        applyArea(Area.resolveFromKoreanName(area));
        this.isOpenRun = isOpenRun;
        this.posterUrl = posterUrl;
        validateDetailImageCount(detailImageUrls);
        this.detailImageUrls = detailImageUrls != null ? detailImageUrls.toArray(new String[0]) : new String[0];
        this.syncedAt = syncedAt;
        this.ticketLinks = toArray(ticketLinks);
        this.price = price;
        this.member = member;
        this.runTime = runTime;
        this.ageLimit = ageLimit;
        this.synopsis = synopsis;
        this.limitTime = limitTime;
        this.inquiryContent = inquiryContent;
        this.organizer = organizer;
        this.precautions = precautions;
        this.maxReservationPerPerson = maxReservationPerPerson;
    }

    public void updatePerformanceIfExist(KopisPerformanceItem item, LocalDateTime syncedAt) {
        if (item == null) return;
        this.syncedAt = syncedAt;
        // 공연명은 덮어쓰지 않는다 — 관리자가 축제 카드를 옮기며 바꾼 공연명(FestivalGroup.retitle)이 다음 수집에 되돌아간다.
        if (item.getVenueName() != null) this.venue_name = item.getVenueName();
        if (item.getArea() != null) applyArea(Area.resolveFromKoreanName(item.getArea()));
        if (item.getOpenRun() != null) this.isOpenRun = "Y".equalsIgnoreCase(item.getOpenRun());
        if (item.getPosterUrl() != null) this.posterUrl = item.getPosterUrl();
        if (item.getStartDate() != null && !item.getStartDate().isBlank()) {
            // KOPIS는 "예매 가능 일자" 개념을 별도로 내려주지 않으므로, 공연 시작일과 동일하게
            // 취급한다(등록 시 KopisPerformanceItem.toEntity()와 동일한 규칙).
            this.start_date = LocalDate.parse(item.getStartDate(), DateTimeFormatter.ofPattern("yyyy.MM.dd")).atStartOfDay();
            this.ticketOpenDate = this.start_date;
        }
        if (item.getEndDate() != null && !item.getEndDate().isBlank())
            this.end_date = LocalDate.parse(item.getEndDate(), DateTimeFormatter.ofPattern("yyyy.MM.dd")).atStartOfDay();
    }

    /** 축제 목록(/prffest)은 지역을 내려주지 않아 ETC로 저장되므로, 상세 응답의 지역으로 보정한다. */
    public void fillAreaIfUnknown(String koreanName) {
        if (this.area != null && this.area != Area.ETC) return;
        if (koreanName == null || koreanName.isBlank()) return;
        applyArea(Area.resolveFromKoreanName(koreanName));
    }

    private void applyArea(Area area) {
        this.area = area;
        this.region = Region.from(area);
    }

    public void updateGenres(List<GenreEntity> genres) {
        // FREE는 가격에서 서버가 붙이는 장르라 선택 상한에 포함하지 않는다.
        if (genres.stream().filter(g -> g.getGenreType() != GenreType.FREE).count() > MAX_GENRE_COUNT) {
            throw new IllegalArgumentException("장르는 최대 " + MAX_GENRE_COUNT + "개까지 선택할 수 있습니다.");
        }
        this.genreAssociations.clear();
        genres.forEach(g -> this.genreAssociations.add(GenreAssociation.forPerformance(this, g)));
    }

    /** KOPIS 수집 전용 — 메인 장르(필터가 있는 장르)는 창작자 선택 상한(MAX_GENRE_COUNT)과 무관하게 모두 저장한다. */
    public void replaceGenres(List<GenreEntity> genres) {
        this.genreAssociations.clear();
        genres.forEach(g -> this.genreAssociations.add(GenreAssociation.forPerformance(this, g)));
    }

    public void updateRegistered(String title, String venueName, LocalDateTime startDate, LocalDateTime ticketOpenDate,
                                 List<GenreEntity> genres, Area area, Boolean isOpenRun,
                                 String runTime, Integer ageLimit, String synopsis,
                                 List<String> ticketLinks, Long price) {
        this.title = title;
        this.venue_name = venueName;
        this.start_date = startDate;
        this.ticketOpenDate = ticketOpenDate;
        updateGenres(genres);
        applyArea(area);
        this.isOpenRun = isOpenRun;
        this.runTime = runTime;
        this.ageLimit = ageLimit;
        this.synopsis = synopsis;
        this.ticketLinks = toArray(ticketLinks);
        if (price != null) this.price = price;
    }

    public void updateDetail(String runTime, Integer ageLimit,
                             String synopsis, List<String> ticketLinks, Long price) {
        this.runTime = runTime;
        this.ageLimit = ageLimit;
        this.synopsis = synopsis;
        this.ticketLinks = toArray(ticketLinks);
        this.price = price;
    }

    /** 대학로 여부는 별도로 저장하지 않고, 차단되지 않은 장르 연결에 DAEHAKRO가 있는지로 계산한다. */
    public boolean isDaeHakRo() {
        return genreAssociations.stream()
                .anyMatch(ga -> !ga.isBlocked() && ga.getGenre().getGenreType() == GenreType.DAEHAKRO);
    }

    public void updateCrewInfos(List<CrewInfo> newCrewInfos) {
        this.crewInfos.clear();
        this.crewInfos.addAll(newCrewInfos);
    }

    public void updateEndDate(LocalDateTime endDate) {
        this.end_date = endDate;
    }

    public void updateStartDate(LocalDateTime startDate) {
        this.start_date = startDate;
    }

    // 이하 수정용 setter는 null이면 기존값을 유지한다(공연 수정 요청의 "보내지 않은 필드 = 변경 없음" 규칙).
    // 값을 비우는 방법은 필드마다 다르다 — 각 메서드 주석 참고.

    /** null이면 유지. 0이면 회차 시작 시각까지 예매 가능(사실상 마감 제한 없음). */
    public void updateLimitTime(Integer limitTime) {
        if (limitTime != null) this.limitTime = limitTime;
    }

    /**
     * 문의 안내: null·공백이면 유지(등록 시 필수 항목이라 비울 수 없다).
     * 인당 최대 예매 수: null이면 유지. 1 미만은 요청 검증(@Min(1))에서 이미 400으로 막힌다.
     */
    public void updateInquiryInfo(String inquiryContent, Integer maxReservationPerPerson) {
        if (inquiryContent != null && !inquiryContent.isBlank()) this.inquiryContent = inquiryContent;
        if (maxReservationPerPerson != null) this.maxReservationPerPerson = maxReservationPerPerson;
    }

    /** null이면 유지, 빈 문자열("")이면 비움. */
    public void updateOrganizer(String organizer) {
        if (organizer != null) this.organizer = blankToNull(organizer);
    }

    /** null이면 유지, 빈 문자열("")이면 비움. */
    public void updatePrecautions(String precautions) {
        if (precautions != null) this.precautions = blankToNull(precautions);
    }

    public void updatePosterUrl(String posterUrl) {
        this.posterUrl = posterUrl;
    }

    public void updateDetailImageUrls(List<String> detailImageUrls) {
        validateDetailImageCount(detailImageUrls);
        this.detailImageUrls = detailImageUrls != null ? detailImageUrls.toArray(new String[0]) : new String[0];
    }

    /** KOPIS 수집 전용 — 창작자 등록 상한(MAX_DETAIL_IMAGE_COUNT)과 무관하게 넘어온 소개이미지를 순서대로 전부 저장한다. */
    public void replaceDetailImageUrls(List<String> detailImageUrls) {
        this.detailImageUrls = detailImageUrls != null ? detailImageUrls.toArray(new String[0]) : new String[0];
    }

    public List<String> getTicketLinks() {
        return ticketLinks == null ? List.of() : List.of(ticketLinks);
    }

    private static String[] toArray(List<String> values) {
        return values != null ? values.toArray(new String[0]) : new String[0];
    }

    private static void validateDetailImageCount(List<String> detailImageUrls) {
        if (detailImageUrls != null && detailImageUrls.size() > MAX_DETAIL_IMAGE_COUNT) {
            throw new IllegalArgumentException(
                    "상세페이지 이미지는 최대 " + MAX_DETAIL_IMAGE_COUNT + "장까지 등록할 수 있습니다.");
        }
    }

    public void updateDeleted() {
        this.deleted = !this.deleted;
    }

    // 공연 삭제 시 함께 정리 — cascade=ALL+orphanRemoval을 이용해 실제로 제거(hard-delete)한다.
    public void clearGenreAssociations() {
        this.genreAssociations.clear();
    }

    public void clearCrewInfos() {
        this.crewInfos.clear();
    }

    /**
     * KOPIS 전송 여부와 전송용 추가 정보를 함께 바꾼다. 전송 off면 추가 정보는 의미가 없어 비운다 —
     * 다시 on으로 바꿀 때 예전 값이 조용히 되살아나지 않게 하기 위해서다. 공백 문자열은 미입력(null)으로
     * 저장해 매퍼의 기본값("극작가 없음" 등) 분기를 그대로 타게 한다. 단독판매 여부는 KOPIS 필수 항목(Y/N)이라
     * 전송 on인데 값이 없으면 기본값 N(false)으로 저장한다 — 등록은 기본값, 수정은 보낸 값으로 들어간다.
     */
    public void updateKopisSendInfo(boolean kopisSendEnabled, String prfOriginator, Boolean singleSale, String awards) {
        this.kopisSendEnabled = kopisSendEnabled;
        this.prfOriginator = kopisSendEnabled ? blankToNull(prfOriginator) : null;
        this.singleSale = kopisSendEnabled ? Boolean.TRUE.equals(singleSale) : null;
        this.awards = kopisSendEnabled ? blankToNull(awards) : null;
    }

    /** KOPIS에서 수집한 공연인지 — 창작자가 직접 등록한 공연은 kopisId가 없다. */
    public boolean isKopisLinked() {
        return this.kopisId != null;
    }

    /** 예매 오픈 일시가 지났는지(그 시각 포함) — 예매 오픈 일시가 없는 옛 데이터는 항상 열린 것으로 본다. */
    public boolean isTicketOpenAt(LocalDateTime now) {
        return this.ticketOpenDate == null || !now.isBefore(this.ticketOpenDate);
    }

    /**
     * 전송 여부는 그대로 두고 추가 정보(극작가/단독판매/수상실적)만 달라지는지 — 일반 공연의 예매 오픈 이후
     * 수정 제한 판정용(PerformanceUpdateService.validateUpdateTiming). 단독판매 미입력(null)은 저장 규칙과
     * 같이 N(false)으로 보고 비교한다.
     */
    public boolean isKopisExtraInfoChanged(boolean kopisSendEnabled, String prfOriginator, Boolean singleSale, String awards) {
        if (this.kopisSendEnabled != kopisSendEnabled || !kopisSendEnabled) return false;
        return !Objects.equals(this.prfOriginator, blankToNull(prfOriginator))
                || !Objects.equals(this.singleSale, Boolean.TRUE.equals(singleSale))
                || !Objects.equals(this.awards, blankToNull(awards));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public void updateTicketAmount(Long amount) {
        this.ticketAmount = amount;
    }

    public void updatePrice(Long price) {
        this.price = price;
    }

    // 시작일·예매 가능 일자가 비어 있는 시즌(예외적인 데이터)이면 기존 값을 유지한다 — ticket_open_date는 NOT NULL 컬럼이다.
    public void updateSeasonSchedule(LocalDateTime startDate, LocalDateTime ticketOpenDate, LocalDateTime endDate) {
        if (startDate != null) this.start_date = startDate;
        if (ticketOpenDate != null) this.ticketOpenDate = ticketOpenDate;
        this.end_date = endDate;
    }

    public void updateCurrentSeasonId(Long currentSeasonId) {
        this.currentSeasonId = currentSeasonId;
    }

    public boolean isWriter(Member member) {
        return this.member != null && this.member.getId().equals(member.getId());
    }
}
