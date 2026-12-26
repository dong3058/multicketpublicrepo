package com.yeogong.demo.ticket.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.ticket.port.TicketInfoPort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.payment.dto.OrderListDto;
import com.yeogong.demo.payment.dto.OrderListFilter;
import com.yeogong.demo.payment.dto.ResponseOrderDto;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.port.PerformanceSeasonPort;
import com.yeogong.demo.performance.service.PerformanceSeasonService;
import com.yeogong.demo.ticket.dto.DiscountDto;
import com.yeogong.demo.ticket.dto.SeasonDto;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import com.yeogong.demo.ticket.dto.TicketInfoDto;
import com.yeogong.demo.ticket.dto.TicketAccountResponse;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.ticket.exception.TicketException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TicketAccountService {

    private final PerformancePort performancePort;
    private final TicketInfoPort ticketInfoPort;
    private final TicketDatePort ticketDatePort;
    private final DiscountPort discountPort;
    private final PerformanceSeasonPort seasonPort;
    private final MemberService memberService;
    private final OrderPort orderPort;

    @Transactional(readOnly = true)
    public List<TicketDateDto> getTicketDatesByPerformanceId(Long performanceId) {
        return getTicketDatesByPerformanceId(performanceId, null, null);
    }

    /** 선택한 시즌(seasonId 없으면 대표 시즌)의 회차만 내려준다. 시즌이 없는 공연(KOPIS 등)은 공연 전체 회차. */
    @Transactional(readOnly = true)
    public List<TicketDateDto> getTicketDatesByPerformanceId(Long performanceId, Integer limitTime, Long seasonId) {
        PerformanceSeason season = PerformanceSeasonService.select(findSeasons(performanceId), seasonId, LocalDateTime.now());
        List<TicketDate> ticketDates = season == null
                ? ticketDatePort.findByPerformanceIdAndDeletedFalseOrderByEnableDateDesc(performanceId)
                : ticketDatePort.findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(season.getId());
        return ticketDates.stream()
                .map(td -> TicketDateDto.from(td, limitTime))
                .toList();
    }

    /** 시즌을 구분하지 않는 v2 상세용 — 공연의 모든 시즌 회차를 내려준다. */
    @Transactional(readOnly = true)
    public List<TicketDateDto> getTicketDatesByPerformanceId(Long performanceId, Integer limitTime) {
        return ticketDatePort.findByPerformanceIdAndDeletedFalseOrderByEnableDateDesc(performanceId)
                .stream()
                .map(td -> TicketDateDto.from(td, limitTime))
                .toList();
    }

    @Transactional(readOnly = true)
    public TicketAccountResponse getTicketAccountByPerformanceId(Long performanceId) {
        return getTicketAccountByPerformanceId(performanceId, null);
    }

    @Transactional(readOnly = true)
    public TicketAccountResponse getTicketAccountByPerformanceId(Long performanceId, Long seasonId) {
        Performance performance = performancePort.findById(performanceId).orElse(null);
        if (performance == null) {
            return TicketAccountResponse.of(performanceId);
        }
        return getTicketAccount(performance, seasonId);
    }

    /**
     * 이미 조회한 공연으로 티켓 정보를 만든다 — 호출부가 같은 트랜잭션에서 공연을 읽어 둔 경우(창작자 공연 상세 등)
     * {@link #getTicketAccountByPerformanceId}로 다시 넘기면 공연 조회 SQL(fetch join 쿼리라 1차 캐시를 타지 않음)이
     * 한 번 더 나간다.
     */
    @Transactional(readOnly = true)
    public TicketAccountResponse getTicketAccount(Performance performance) {
        return getTicketAccount(performance, null);
    }

    /**
     * 좌석 수·티켓 종류·할인은 선택한 시즌(seasonId 없으면 대표 시즌) 값으로 채우고, 지난 시즌까지 포함한 전체
     * 시즌은 최근 시즌부터 {@code seasons}에 담는다 — 기존 필드 의미를 유지해 클라이언트가 바뀌지 않게 하기 위해서다.
     */
    @Transactional(readOnly = true)
    public TicketAccountResponse getTicketAccount(Performance performance, Long seasonId) {
        Long performanceId = performance.getId();
        List<PerformanceSeason> seasons = findSeasons(performanceId);
        // 활성 시즌에 티켓이 없어도 다른 시즌에는 있을 수 있으므로, 활성 시즌의 좌석 수가 아니라 시즌 전체로 판단한다.
        if (seasons.stream().allMatch(s -> s.getAmount() == null)) {
            return TicketAccountResponse.of(performanceId);
        }

        LocalDateTime now = LocalDateTime.now();
        PerformanceSeason current = PerformanceSeasonService.resolveCurrent(seasons, now);
        PerformanceSeason selected = PerformanceSeasonService.select(seasons, seasonId, now);
        Map<Long, List<TicketInfoDto>> ticketInfosBySeason = ticketInfoPort
                .findByPerformanceIdAndDeletedFalse(performanceId).stream()
                .filter(ti -> ti.getSeason() != null)
                .collect(Collectors.groupingBy(ti -> ti.getSeason().getId(),
                        Collectors.mapping(TicketInfoDto::from, Collectors.toList())));
        Map<Long, List<DiscountDto>> discountsBySeason = discountPort
                .findByPerformanceIdAndDeletedFalse(performanceId).stream()
                .filter(d -> d.getSeason() != null)
                .collect(Collectors.groupingBy(d -> d.getSeason().getId(),
                        Collectors.mapping(DiscountDto::from, Collectors.toList())));

        List<SeasonDto> seasonDtos = seasons.stream()
                .sorted(Comparator.comparingInt(PerformanceSeason::getSeasonNo).reversed())
                .map(season -> SeasonDto.of(season,
                        ticketInfosBySeason.getOrDefault(season.getId(), List.of()),
                        discountsBySeason.getOrDefault(season.getId(), List.of()),
                        season.getId().equals(current.getId()), now))
                .toList();
        return TicketAccountResponse.of(performance, selected.getId(), selected.getAmount(),
                ticketInfosBySeason.getOrDefault(selected.getId(), List.of()),
                discountsBySeason.getOrDefault(selected.getId(), List.of()),
                seasonDtos);
    }

    /** 공개 상세 조회의 할인 목록 — 대표 시즌의 할인만 내려준다(L1 캐시에 들어가는 기본값). */
    @Transactional(readOnly = true)
    public List<DiscountDto> getActiveDiscountsByPerformanceId(Long performanceId) {
        PerformanceSeason current = PerformanceSeasonService.resolveCurrent(findSeasons(performanceId), LocalDateTime.now());
        if (current == null) return List.of();
        return getDiscountsBySeasonId(current.getId());
    }

    @Transactional(readOnly = true)
    public List<DiscountDto> getDiscountsBySeasonId(Long seasonId) {
        return discountPort.findBySeasonIdAndDeletedFalse(seasonId)
                .stream()
                .map(DiscountDto::from)
                .toList();
    }

    /**
     * 공연마다 대표 시즌 id 하나씩 — 대시보드 벤치마크의 비교군 평균을 각 공연의 대표 시즌 기준으로 맞출 때 쓴다.
     * 시즌이 없는 공연(KOPIS 등)은 결과에서 빠진다.
     */
    @Transactional(readOnly = true)
    public List<Long> findCurrentSeasonIds(List<Long> performanceIds) {
        if (performanceIds.isEmpty()) return List.of();
        LocalDateTime now = LocalDateTime.now();
        return seasonPort.findByPerformanceIdInAndDeletedFalseOrderBySeasonNoAsc(performanceIds).stream()
                .collect(Collectors.groupingBy(s -> s.getPerformance().getId()))
                .values().stream()
                .map(seasons -> PerformanceSeasonService.resolveCurrent(seasons, now).getId())
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PerformanceSeason> findSeasons(Long performanceId) {
        return seasonPort.findByPerformanceIdAndDeletedFalseOrderBySeasonNoAsc(performanceId);
    }

    /**
     * 공연에 저장된 활성 시즌(currentSeasonId)의 총 좌석 수. 시즌이 없는 공연(KOPIS 등)이나 티켓 정보가 없는 시즌은 null.
     * 삭제된 공연은 시즌도 함께 삭제 표시되지만, 관리자 상세·KOPIS 전송은 그 공연의 좌석 수도 보여야 해 삭제 여부를 거르지 않는다.
     */
    @Transactional(readOnly = true)
    public Long findCurrentSeasonAmount(Performance performance) {
        return Optional.ofNullable(performance)
                .map(Performance::getCurrentSeasonId)
                .flatMap(seasonPort::findById)
                .map(PerformanceSeason::getAmount)
                .orElse(null);
    }

    /**
     * 공연의 시즌별 최저가를 한 번에 읽는다(시즌 id → 최저가). 티켓 종류가 없는 시즌은 맵에 없다. 공개 상세 L1 캐시
     * ({@code PerformanceDetailCacheService})가 채울 때 써서, 상세 조회마다 시즌 최저가를 다시 읽지 않게 한다.
     */
    @Transactional(readOnly = true)
    public Map<Long, Long> getMinPricesBySeason(Long performanceId) {
        return ticketInfoPort.findByPerformanceIdAndDeletedFalse(performanceId).stream()
                .filter(ti -> ti.getSeason() != null && ti.getPrice() != null)
                .collect(Collectors.toMap(ti -> ti.getSeason().getId(), TicketInfo::getPrice, Math::min));
    }

    /** 시즌 최저가 — 공개 상세에서 선택한 시즌 기준 가격을 보여줄 때 쓴다. 티켓 종류가 없으면 null. */
    @Transactional(readOnly = true)
    public Long getMinPriceBySeasonId(Long seasonId) {
        return ticketInfoPort.findBySeasonIdAndDeletedFalse(seasonId).stream()
                .map(TicketInfo::getPrice)
                .min(Comparator.naturalOrder())
                .orElse(null);
    }

    public ResponseOrderDto getOrderList(Long cursorId, OrderListFilter filter) {
        Member member = memberService.securityMemberRead();
        return orderPort.getOrderList(member, cursorId, filter);
    }

    @Transactional(readOnly = true)
    public OrderListDto getOrderByPaymentId(String paymentId) {
        Member member = memberService.securityMemberRead();
        return orderPort.getOrderByPaymentId(member, paymentId)
                .orElseThrow(() -> new TicketException("본인 주문만 조회할 수 있습니다. paymentId=" + paymentId));
    }
}
