package com.yeogong.demo.admin.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.admin.port.SearchKeywordPort;
import com.yeogong.demo.admin.port.AdminPort;
import com.yeogong.demo.member.service.MemberCacheRefresher;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.admin.SearchKeyword;
import com.yeogong.demo.admin.dto.*;
import com.yeogong.demo.notice.service.NoticeService;
import com.yeogong.demo.notice.dto.NoticeCreateRequest;
import com.yeogong.demo.member.domain.FreezeReason;
import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberStatusTransitionService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.service.PerformanceSeasonService;
import com.yeogong.demo.ticket.dto.SeasonTabDto;
import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.keyword.SearchKeywordChangedEvent;
import com.yeogong.demo.ticket.dto.TicketAccountResponse;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import com.yeogong.demo.ticket.service.TicketAccountService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import com.yeogong.demo.admin.dto.AdminMonthlyCreatorRevenueDto;
import com.yeogong.demo.admin.dto.AdminMonthlyPerformanceDto;
import com.yeogong.demo.admin.dto.AdminMonthlyRawDto;

@Service
@RequiredArgsConstructor
public class AdminService {

    private final AdminPort adminPort;
    private final PerformancePort performancePort;
    private final MemberPort memberPort;
    private final MemberStatusTransitionService memberStatusTransitionService;
    private final TicketAccountService ticketAccountService;
    private final MemberCacheRefresher memberCacheRefresher;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final SearchKeywordPort searchKeywordPort;
    private final PerformanceUpdateService performanceUpdateService;
    private final NoticeService noticeService;
    private final OrderPort orderPort;

    @Transactional(readOnly = true)
    public AdminDashboardResponse getDashboard() {
        return adminPort.getDashboard();
    }

    @Transactional(readOnly = true)
    public AdminPerformanceListResponse searchPerformanceList(AdminPerformanceListRequest request) {
        return adminPort.getPerformanceList(request);
    }

    @Transactional(readOnly = true)
    public AdminPerformanceDetailResponse getPerformanceDetail(Long performanceId) {
        return getPerformanceDetail(performanceId, null);
    }

    /** 좌석 수·티켓·할인·회차는 seasonId로 고른 시즌(생략 시 대표 시즌) 기준, ticketAccount.seasons에 전체 시즌. */
    @Transactional(readOnly = true)
    public AdminPerformanceDetailResponse getPerformanceDetail(Long performanceId, Long seasonId) {
        Performance performance = performancePort.findPerformanceById(performanceId);
        TicketAccountResponse ticketAccount = ticketAccountService.getTicketAccount(performance, seasonId);
        List<TicketDateDto> ticketDates = ticketAccountService.getTicketDatesByPerformanceId(performanceId, null, seasonId);
        return AdminPerformanceDetailResponse.of(performance, ticketAccount, ticketDates,
                ticketAccountService.findCurrentSeasonAmount(performance));
    }

    // v2(지역이 region) — #138, api-versioning 스킬 참고. v1 getPerformanceDetail은 1.0.0
    // 베이스라인(지역이 area)을 그대로 유지한다.
    @Transactional(readOnly = true)
    public AdminPerformanceDetailResponseV2 getPerformanceDetailV2(Long performanceId) {
        Performance performance = performancePort.findPerformanceById(performanceId);
        TicketAccountResponse ticketAccount = ticketAccountService.getTicketAccountByPerformanceId(performanceId);
        List<TicketDateDto> ticketDates = ticketAccountService.getTicketDatesByPerformanceId(performanceId);
        return AdminPerformanceDetailResponseV2.of(performance, ticketAccount, ticketDates,
                ticketAccountService.findCurrentSeasonAmount(performance));
    }

    /**
     * 관리자 공연 통계 — 창작자 전용 통계({@code CreatorService.getDashboard})와 달리 {@code @IsWriter}
     * 소유권 검증을 거치지 않는다. 창작자용 서비스 메서드를 호출하는 대신 처음부터 별도 쿼리
     * ({@code OrderAdvanceRepositoryImpl#getSessionStatistics}/{@code #getSessionSeatStatistics})로
     * 집계하기 때문에 어떤 공연이든 관리자가 제한 없이 조회할 수 있다.
     *
     * <p>건수·매출 쿼리와 매수 쿼리를 각각 따로 조회한 뒤 ticketDateId 기준으로 병합한다(두 쿼리로 나뉜
     * 이유는 {@link AdminSessionSeatStatsDto} 참고). 회차별 판매 상태({@link AdminSaleStatus})는 DB
     * 쿼리가 아니라 여기서 조회 시각(now) 기준으로 Java에서 계산한다.</p>
     */
    @Transactional(readOnly = true)
    public AdminPerformanceStatisticsResponse getPerformanceStatistics(Long performanceId, Long seasonId) {
        Performance performance = performancePort.findPerformanceById(performanceId);

        // 고른 시즌(seasonId 없으면 대표 시즌)의 회차만 집계한다. 시즌이 없는 공연은 공연 전체.
        LocalDateTime now = LocalDateTime.now();
        List<PerformanceSeason> seasons = ticketAccountService.findSeasons(performanceId);
        PerformanceSeason current = PerformanceSeasonService.resolveCurrent(seasons, now);
        PerformanceSeason selected = PerformanceSeasonService.select(seasons, seasonId, now);
        Long selectedSeasonId = selected == null ? null : selected.getId();

        List<AdminSessionOrderStatsDto> orderStats = orderPort.getSessionStatistics(performanceId, selectedSeasonId);
        Map<Long, AdminSessionSeatStatsDto> seatStatsByTicketDateId = orderPort
                .getSessionSeatStatistics(performanceId, selectedSeasonId).stream()
                .collect(Collectors.toMap(AdminSessionSeatStatsDto::getTicketDateId, s -> s));

        List<AdminSessionStatisticsDto> sessions = orderStats.stream()
                .map(order -> AdminSessionStatisticsDto.of(
                        order, seatStatsByTicketDateId.get(order.getTicketDateId()),
                        selected != null ? selected.getStartDate() : performance.getStart_date(), now))
                .toList();

        return AdminPerformanceStatisticsResponse.of(performance, sessions,
                selectedSeasonId, SeasonTabDto.listOf(seasons, current, now));
    }

    @Transactional(readOnly = true)
    public AdminMemberListResponse getMemberList(AdminMemberListRequest request) {
        return adminPort.getMemberList(request);
    }

    @Transactional(readOnly = true)
    public AdminMemberResponse getMemberDetail(Long memberId) {
        Member member = memberPort.findById(memberId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원"));
        return new AdminMemberResponse(member);
    }

    @Transactional(readOnly = true)
    public List<AdminMonthlyCreatorRevenueDto> getMonthlyRevenue(int year, int month) {
        List<AdminMonthlyRawDto> rawList = adminPort.getMonthlyRevenue(year, month);

        return rawList.stream()
                .collect(Collectors.groupingBy(AdminMonthlyRawDto::getCreatorId))
                .entrySet().stream()
                .map(entry -> {
                    List<AdminMonthlyRawDto> rows = entry.getValue();
                    AdminMonthlyRawDto first = rows.getFirst();

                    List<AdminMonthlyPerformanceDto> performances = rows.stream()
                            .map(r -> new AdminMonthlyPerformanceDto(
                                    r.getPerformanceId(),
                                    r.getPerformanceTitle(),
                                    r.getPaymentAmount(),
                                    r.getCancelAmount()
                            ))
                            .toList();

                    long totalPayment = performances.stream()
                            .mapToLong(AdminMonthlyPerformanceDto::getPaymentAmount).sum();
                    long totalCancel = performances.stream()
                            .mapToLong(AdminMonthlyPerformanceDto::getCancelAmount).sum();

                    return new AdminMonthlyCreatorRevenueDto(
                            first.getCreatorId(),
                            first.getCreatorEmail(),
                            first.getCreatorPhone(),
                            first.getCreatorNickName(),
                            totalPayment,
                            totalCancel,
                            performances
                    );
                })
                .toList();
    }

    @Transactional
    public void saveNotice(NoticeCreateRequest request) {
        noticeService.saveNotice(request);
    }

    @Transactional
    public void deletePerformance(Long performanceId) {
        performanceUpdateService.deletePerformance(performanceId);
    }

    @Transactional
    public void changeMemberStatus(AdminMemberChangeRequest request) {
        Member member = memberPort.findById(request.getMemberId())
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원"));
        memberStatusTransitionService.transition(member, request.getEvent());
        if (request.getEvent() == MemberEvent.FREEZE) {
            member.recordFreeze(FreezeReason.ADMIN);
        }
        // 회원 캐시는 커밋 직후 MemberCacheRefresher가 커밋된 상태로 바로 갱신한다 —
        // 트랜잭션 안에서 직접 지우면, 커밋 전 사이에 JwtAuthFilter가 옛 상태를 다시 캐싱할 수 있었다.
        memberCacheRefresher.refreshAfterCommit(member.getId());
    }

    @Transactional
    public Map<KeywordType, List<String>> updateSearchKeyword(AdminUpdateSearchKeyword adminUpdateSearchKeyword) {
        Map<KeywordType, List<String>> keywords = adminUpdateSearchKeyword.getKeywords();

        // ── 1. 유효성 검사 ──────────────────────────────────────────────────
        // HashMap이면 여러 KeywordType에서 동시에 오류가 나도 어느 타입이 먼저 보고될지 비결정적이다.
        // EnumMap은 항상 enum 선언 순서로 순회하므로 findFirst()가 결정적으로 같은 결과를 낸다.
        Map<KeywordType, String> data = new EnumMap<>(KeywordType.class);
        boolean val = keywords.keySet().stream().anyMatch(x -> {
            switch (x) {
                case KeywordType.GENRE -> {
                    return keywords.get(x).stream().anyMatch(y -> {
                        try {
                            // 비수집 장르(CollectedGenrePolicy)는 검색어로 둘 수 없다.
                            if (CollectedGenrePolicy.isNonCollected(GenreType.valueOf(y))) {
                                data.put(x, y);
                                return true;
                            }
                            return false;
                        } catch (IllegalArgumentException e) {
                            data.put(x, y);
                            return true;
                        }
                    });
                }
                case KeywordType.OVERSEA -> {
                    return keywords.get(x).stream().anyMatch(y -> {
                        try {
                            CountryTag.valueOf(y);
                            return false;
                        } catch (IllegalArgumentException e) {
                            data.put(x, y);
                            return true;
                        }
                    });
                }
                case KeywordType.FREE -> {
                    return keywords.get(x).stream().anyMatch(y -> {
                        if (KeywordType.FREE_LABEL.equals(y)) return false;
                        data.put(x, y);
                        return true;
                    });
                }
                default -> { return false; }
            }
        });
        if (val) {
            KeywordType keywordType = data.keySet().stream().findFirst().get();
            throw new IllegalArgumentException(String.format("올바르지 못한 데이터가 존재합니다 %s-%s",
                    keywordType.name(), data.get(keywordType)));
        }

        // ── 2. DB diff 업데이트 ───────────────────────────────────────────────
        keywords.forEach((keywordType, desiredList) -> {
            Set<String> desiredSet = new HashSet<>(desiredList);

            List<SearchKeyword> activeEntities =
                    searchKeywordPort.findByKeywordTypeAndDeletedFalse(keywordType);
            Set<String> activeValues = activeEntities.stream()
                    .map(SearchKeyword::getKeyword)
                    .collect(Collectors.toSet());

            activeEntities.stream()
                    .filter(k -> !desiredSet.contains(k.getKeyword()))
                    .forEach(SearchKeyword::softDelete);

            desiredList.stream()
                    .filter(k -> !activeValues.contains(k))
                    .forEach(k ->
                            searchKeywordPort.findByKeywordTypeAndKeyword(keywordType, k)
                                    .ifPresentOrElse(
                                            SearchKeyword::restore,
                                            () -> searchKeywordPort.save(
                                                    new SearchKeyword(keywordType, k))
                                    )
                    );
        });

        // ── 3. Redis bulk 동기화 (DB 저장 이후) ─────────────────────────────
        // desiredList 가 곧 DB 저장 후 활성 목록 → pipeline으로 한 번에 반영
        // 공개 검색어 L1 캐시는 커밋 이후(AFTER_COMMIT) SearchKeywordCacheService가 비운다 — 커밋 전에 비우면
        // 그 사이 다른 요청이 커밋 전 DB 값으로 다시 채울 수 있다.
        applicationEventPublisher.publishEvent(new SearchKeywordChangedEvent());

        return keywords;
    }

    @Transactional(readOnly = true)
    public Map<KeywordType, KeywordStatusDto> getKeyword() {
        return Arrays.stream(KeywordType.values())
                .collect(Collectors.toMap(
                        keywordType -> keywordType,
                        keywordType -> {
                            Map<Boolean, List<String>> partitioned =
                                    searchKeywordPort.findAllByKeywordType(keywordType)
                                            .stream()
                                            // 비수집 장르 검색어는 관리자 화면에서도 가린다(CollectedGenrePolicy).
                                            .filter(k -> !(keywordType == KeywordType.GENRE
                                                    && isNonCollectedGenre(k.getKeyword())))
                                            .collect(Collectors.partitioningBy(
                                                    k -> !k.isDeleted(),
                                                    Collectors.mapping(SearchKeyword::getKeyword, Collectors.toList())
                                            ));
                            return new KeywordStatusDto(
                                    partitioned.get(true),   // active
                                    partitioned.get(false)   // inactive
                            );
                        }
                ));
    }

    private static boolean isNonCollectedGenre(String keyword) {
        try {
            return CollectedGenrePolicy.isNonCollected(GenreType.valueOf(keyword));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
