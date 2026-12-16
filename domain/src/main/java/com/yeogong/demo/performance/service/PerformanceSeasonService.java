package com.yeogong.demo.performance.service;

import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.request.DiscountRequest;
import com.yeogong.demo.performance.dto.request.DiscountUpdateRequest;
import com.yeogong.demo.performance.dto.request.TicketDateUpdateRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoUpdateRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoRequest;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.performance.port.PerformanceSeasonPort;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.ticket.port.TicketInfoPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 시즌({@link PerformanceSeason}) 생성·수정과, 시즌 값을 {@link Performance}에 비정규화하는 일을 맡는다.
 * 회차·티켓 종류·할인은 이 서비스를 거쳐서만 만들고 고친다 — 비정규화 값(기간·최저가·좌석 수)이 시즌과
 * 어긋나지 않게 하기 위해서다.
 */
@Service
@RequiredArgsConstructor
public class PerformanceSeasonService {

    private final PerformanceSeasonPort seasonPort;
    private final PerformancePort performancePort;
    private final TicketInfoPort ticketInfoPort;
    private final TicketDatePort ticketDatePort;
    private final DiscountPort discountPort;

    @Transactional(readOnly = true)
    public List<PerformanceSeason> getSeasons(Long performanceId) {
        return seasonPort.findByPerformanceIdAndDeletedFalseOrderBySeasonNoAsc(performanceId);
    }

    /**
     * 화면에 대표로 보여줄 시즌 — 아직 끝나지 않은 시즌 중 가장 앞선 것, 모두 끝났으면 마지막 시즌.
     * 시즌이 없으면(KOPIS 공연 등) null.
     */
    public static PerformanceSeason resolveCurrent(List<PerformanceSeason> seasons, LocalDateTime now) {
        if (seasons.isEmpty()) return null;
        return seasons.stream()
                .filter(s -> !s.isEnded(now))
                .findFirst()
                .orElse(seasons.get(seasons.size() - 1));
    }

    /**
     * 조회할 시즌을 고른다 — seasonId가 없으면 대표 시즌({@link #resolveCurrent}), 있으면 그 공연의 시즌인지
     * 확인한다. 다른 공연의 시즌 id로 남의 회차·통계를 보는 일을 막기 위해 공연 소속을 반드시 검사한다.
     * 시즌이 없는 공연(KOPIS 등)은 null.
     */
    public static PerformanceSeason select(List<PerformanceSeason> seasons, Long seasonId, LocalDateTime now) {
        if (seasonId == null) return resolveCurrent(seasons, now);
        return seasons.stream()
                .filter(s -> s.getId().equals(seasonId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("해당 공연의 시즌이 아닙니다: seasonId=" + seasonId));
    }

    /**
     * 시즌을 새로 만든다. 시즌 시작일·종료일은 회차(enableDates)의 가장 이른·늦은 날짜다. 티켓 종류나 회차가 비어 있으면
     * 시즌 행만 만들고(좌석 수도 비움) 회차·티켓·할인은 만들지 않는다 — "티켓 정보 없는 공연"을 좌석 수 null로 구분하던
     * 기존 규칙을 그대로 따른다.
     */
    @Transactional
    public PerformanceSeason createSeason(Performance performance, int seasonNo, LocalDateTime ticketOpenDate,
                                          Long amount, List<LocalDateTime> enableDates,
                                          List<TicketInfoRequest> ticketInfos, List<DiscountRequest> discounts) {
        if (ticketOpenDate != null && ticketOpenDate.isBefore(LocalDateTime.now())) {
            throw new IllegalArgumentException("예매 가능 일자는 현재 시각 이후여야 합니다: ticketOpenDate=" + ticketOpenDate);
        }
        boolean hasTickets = enableDates != null && !enableDates.isEmpty()
                && ticketInfos != null && !ticketInfos.isEmpty();

        PerformanceSeason season = seasonPort.save(PerformanceSeason.builder()
                .performance(performance)
                .seasonNo(seasonNo)
                .startDate(enableDates == null || enableDates.isEmpty() ? null : minDate(enableDates))
                .endDate(maxDate(enableDates))
                .ticketOpenDate(ticketOpenDate)
                .amount(hasTickets ? amount : null)
                .build());

        if (hasTickets) {
            ticketInfoPort.bulkInsert(performance.getId(), season.getId(), ticketInfos);
            ticketDatePort.bulkInsert(performance.getId(), season.getId(), enableDates, amount);
            saveDiscounts(performance, season, discounts, minPrice(ticketInfos));
        }
        return season;
    }

    /**
     * 오픈런의 다음 시즌을 만든다(수정 요청에 seasonId가 없을 때). 회차는 필수이고 이전 시즌 마지막 회차 이후여야
     * 한다(시즌끼리 겹치지 않음). 좌석 수·티켓 종류·할인은 null이면 이전 시즌 값을 그대로 이어받는다.
     */
    @Transactional
    public PerformanceSeason createNextSeason(Performance performance, PerformanceSeason previous,
                                              LocalDateTime ticketOpenDate, Long amount,
                                              List<LocalDateTime> enableDates,
                                              List<TicketInfoRequest> ticketInfos,
                                              List<DiscountRequest> discounts, LocalDateTime now) {
        if (enableDates == null || enableDates.isEmpty()) {
            throw new IllegalArgumentException("새 시즌을 만들려면 회차(ticketDates의 추가 항목)가 필요합니다.");
        }
        if (ticketOpenDate == null) {
            throw new IllegalArgumentException("새 시즌을 만들려면 ticketOpenDate(새 시즌의 예매 가능 일자)가 필요합니다.");
        }
        LocalDateTime seasonStart = minDate(enableDates);
        if (!seasonStart.isAfter(now)) {
            throw new IllegalArgumentException("새 시즌의 회차는 현재 시각 이후여야 합니다: " + seasonStart);
        }
        if (previous.getEndDate() != null && !seasonStart.isAfter(previous.getEndDate())) {
            throw new IllegalArgumentException(
                    "새 시즌의 회차는 이전 시즌 마지막 회차(%s) 이후여야 합니다: %s".formatted(previous.getEndDate(), seasonStart));
        }
        if (ticketOpenDate.isBefore(now)) {
            throw new IllegalArgumentException("새 시즌의 예매 가능 일자는 현재 시각 이후여야 합니다: ticketOpenDate=" + ticketOpenDate);
        }
        if (!ticketOpenDate.isBefore(seasonStart)) {
            throw new IllegalArgumentException(
                    "새 시즌의 예매 가능 일자는 새 시즌 첫 회차 이전이어야 합니다: ticketOpenDate=" + ticketOpenDate + ", 첫 회차=" + seasonStart);
        }

        Long resolvedAmount = amount != null ? amount : previous.getAmount();
        if (resolvedAmount == null) {
            throw new IllegalArgumentException("이전 시즌에 좌석 수가 없어 새 시즌의 amount가 필요합니다.");
        }
        List<TicketInfoRequest> resolvedTicketInfos = ticketInfos != null ? ticketInfos
                : ticketInfoPort.findBySeasonIdAndDeletedFalse(previous.getId()).stream()
                        .map(ti -> new TicketInfoRequest(ti.getTicketType(), ti.getPrice()))
                        .toList();
        List<DiscountRequest> resolvedDiscounts = discounts != null ? discounts
                : discountPort.findBySeasonIdAndDeletedFalse(previous.getId()).stream()
                        .map(d -> new DiscountRequest(d.getDiscountName(), d.getDiscountType(), d.getDiscountValue()))
                        .toList();

        return createSeason(performance, previous.getSeasonNo() + 1, ticketOpenDate,
                resolvedAmount, enableDates, resolvedTicketInfos, resolvedDiscounts);
    }

    /**
     * 아직 예매가 열리지 않은 시즌에 좌석 수·회차·티켓 종류·할인 변경을 diff로 반영한다(출연진 수정과 같은 패턴 —
     * id가 없으면 추가, id가 있으면 변경, deleted=true면 삭제. 목록에 없는 항목은 그대로 둔다). 예매가 열렸는지는
     * 호출부가 먼저 확인한다. 삭제는 실제 삭제다. 주문 존재 여부는 따로 조회하지 않는다 — 예매 가능 일자 전에는 구매가
     * 막혀 있어(TicketPurchaseService.validateTicketDateWindow) 수정 가능한 시즌에는 주문이 없다. 반영 후 시즌 시작일·
     * 종료일은 남은 회차로 다시 계산한다.
     */
    @Transactional
    public void applySeasonDiff(Performance performance, PerformanceSeason previous, PerformanceSeason season,
                                Long amount, List<TicketDateUpdateRequest> ticketDates,
                                List<TicketInfoUpdateRequest> ticketInfos, List<DiscountUpdateRequest> discounts,
                                LocalDateTime now) {
        if (amount == null && ticketDates == null && ticketInfos == null && discounts == null) return;

        if (amount != null && !amount.equals(season.getAmount())) {
            Long oldAmount = season.getAmount();
            if (oldAmount != null) {
                ticketDatePort.findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(season.getId())
                        .forEach(td -> td.changeCapacity(oldAmount, amount));
            }
            season.updateAmount(amount);
        }

        if (ticketInfos != null) applyTicketInfoDiff(performance, season, ticketInfos);
        if (ticketDates != null) applyTicketDateDiff(performance, season, ticketDates, now);
        if (discounts != null) applyDiscountDiff(performance, season, discounts);

        List<LocalDateTime> activeDates = ticketDatePort
                .findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(season.getId()).stream()
                .map(TicketDate::getEnableDate)
                .toList();
        if (activeDates.isEmpty()) {
            if (season.getAmount() != null)
                throw new IllegalArgumentException("공연 가능 날짜는 최소 1개 이상이어야 합니다.");
            return;
        }
        validateSeasonDates(previous, activeDates, null);
        season.updateSchedule(minDate(activeDates), maxDate(activeDates), season.getTicketOpenDate());
    }

    private void applyTicketDateDiff(Performance performance, PerformanceSeason season,
                                     List<TicketDateUpdateRequest> requests, LocalDateTime now) {
        for (TicketDateUpdateRequest req : requests) {
            if (req.getTicketDateId() == null) {
                if (req.isDeleted()) continue;
                requireFuture(req.getEnableDate(), now);
                if (season.getAmount() == null)
                    throw new IllegalArgumentException("회차를 추가하려면 좌석 수(amount)가 필요합니다.");
                ticketDatePort.save(TicketDate.builder()
                        .performance(performance)
                        .season(season)
                        .enableDate(req.getEnableDate())
                        .amountLeft(season.getAmount())
                        .build());
                continue;
            }
            TicketDate ticketDate = ticketDatePort.findById(req.getTicketDateId())
                    .filter(td -> !td.isDeleted() && td.getSeason() != null && td.getSeason().getId().equals(season.getId()))
                    .orElseThrow(() -> new IllegalArgumentException("이 시즌의 회차가 아닙니다: ticketDateId=" + req.getTicketDateId()));
            if (req.isDeleted()) {
                ticketDatePort.delete(ticketDate);
            } else if (!ticketDate.getEnableDate().equals(req.getEnableDate())) {
                requireFuture(req.getEnableDate(), now);
                ticketDate.updateEnableDate(req.getEnableDate());
            }
        }
    }

    // 판매 가격은 주문의 ticket_purchase_log에 스냅샷으로 남으므로, 티켓 종류의 가격 변경·삭제는 기존 주문에 영향이 없다.
    private void applyTicketInfoDiff(Performance performance, PerformanceSeason season,
                                     List<TicketInfoUpdateRequest> requests) {
        for (TicketInfoUpdateRequest req : requests) {
            if (req.getTicketInfoId() == null) {
                if (req.isDeleted()) continue;
                requireTicketInfo(req);
                ticketInfoPort.save(TicketInfo.builder()
                        .performance(performance)
                        .season(season)
                        .ticketType(req.getTicketType())
                        .price(req.getPrice())
                        .build());
                continue;
            }
            TicketInfo ticketInfo = ticketInfoPort.findById(req.getTicketInfoId())
                    .filter(ti -> !ti.isDeleted() && ti.getSeason() != null && ti.getSeason().getId().equals(season.getId()))
                    .orElseThrow(() -> new IllegalArgumentException("이 시즌의 티켓 종류가 아닙니다: ticketInfoId=" + req.getTicketInfoId()));
            if (req.isDeleted()) {
                ticketInfoPort.delete(ticketInfo);
            } else {
                requireTicketInfo(req);
                ticketInfo.update(req.getTicketType(), req.getPrice());
            }
        }
        if (season.getAmount() != null && ticketInfoPort.findBySeasonIdAndDeletedFalse(season.getId()).isEmpty()) {
            throw new IllegalArgumentException("티켓 종류는 최소 1개 이상이어야 합니다.");
        }
    }

    // 할인 검증(개수·값)은 반영 후 남은 할인 전체와, 반영 후 시즌 최저가 기준으로 한다.
    private void applyDiscountDiff(Performance performance, PerformanceSeason season,
                                   List<DiscountUpdateRequest> requests) {
        for (DiscountUpdateRequest req : requests) {
            if (req.getDiscountId() == null) {
                if (req.isDeleted()) continue;
                discountPort.save(Discount.builder()
                        .performance(performance)
                        .season(season)
                        .discountName(req.getDiscountName())
                        .discountType(req.getDiscountType())
                        .discountValue(req.getDiscountValue())
                        .build());
                continue;
            }
            Discount discount = discountPort.findById(req.getDiscountId())
                    .filter(d -> !d.isDeleted() && d.getSeason() != null && d.getSeason().getId().equals(season.getId()))
                    .orElseThrow(() -> new IllegalArgumentException("이 시즌의 할인이 아닙니다: discountId=" + req.getDiscountId()));
            if (req.isDeleted()) {
                discountPort.delete(discount);
            } else {
                discount.update(req.getDiscountName(), req.getDiscountType(), req.getDiscountValue());
            }
        }
        List<Discount> active = discountPort.findBySeasonIdAndDeletedFalse(season.getId());
        if (active.size() > Discount.MAX_COUNT) {
            throw new IllegalArgumentException("할인은 최대 " + Discount.MAX_COUNT + "개까지 등록할 수 있습니다.");
        }
        Long minPrice = currentMinPrice(season.getId());
        active.forEach(d -> {
            Discount.validateName(d.getDiscountName());
            if (d.getDiscountType() == null)
                throw new IllegalArgumentException("할인 타입은 비어 있을 수 없습니다.");
            Discount.validate(d.getDiscountType(), d.getDiscountValue(), minPrice);
        });
    }

    private static void requireFuture(LocalDateTime enableDate, LocalDateTime now) {
        if (enableDate == null)
            throw new IllegalArgumentException("회차 일시(enableDate)가 필요합니다.");
        if (!enableDate.isAfter(now))
            throw new IllegalArgumentException("회차 일시는 현재 시각 이후여야 합니다: " + enableDate);
    }

    private static void requireTicketInfo(TicketInfoUpdateRequest req) {
        if (req.getTicketType() == null || req.getPrice() == null)
            throw new IllegalArgumentException("티켓 종류(ticketType)와 가격(price)이 필요합니다.");
    }

    /**
     * 활성(대표) 시즌({@link #resolveCurrent}) 값을 공연에 비정규화한다 — 활성 시즌 id·시작일·예매 가능 일자·종료일·
     * 최저가·좌석 수. 활성 시즌은 "아직 안 끝난 가장 앞 시즌"이라, 공연 end_date가 지났다는 것은 곧 모든 시즌이 끝났다는
     * 뜻이 된다(목록의 종료 필터가 이 값을 그대로 쓸 수 있다).
     * 시즌을 만들거나 고칠 때, 그리고 시간이 지나 활성 시즌이 바뀐 것을 발견했을 때({@link #refreshCurrentSeason}) 호출한다.
     */
    @Transactional
    public void syncPerformanceSummary(Performance performance) {
        List<PerformanceSeason> seasons = getSeasons(performance.getId());
        if (seasons.isEmpty()) return;
        PerformanceSeason current = resolveCurrent(seasons, LocalDateTime.now());
        performance.updateSeasonSchedule(current.getStartDate(), current.getTicketOpenDate(), current.getEndDate());
        performance.updateCurrentSeasonId(current.getId());
        performance.updateTicketAmount(current.getAmount());
        Long minPrice = currentMinPrice(current.getId());
        if (minPrice != null) performance.updatePrice(minPrice);
    }

    /**
     * 저장된 활성 시즌(performance.currentSeasonId)이 지금 시각의 실제 활성 시즌과 다르면 비정규화 값을 다시 맞춘다.
     * 시즌 경계(이전 시즌 마지막 회차 경과)는 쓰기 없이 시간만으로 넘어가므로, 공개 상세 조회가 불일치를 발견할 때
     * 이 메서드를 부른다. 이미 맞으면 아무것도 쓰지 않는다 — 여러 인스턴스가 동시에 불러도 결과가 같다.
     *
     * @return 값을 바꿨으면 true
     */
    @Transactional
    public boolean refreshCurrentSeason(Long performanceId) {
        Performance performance = performancePort.findById(performanceId).orElse(null);
        if (performance == null) return false;
        PerformanceSeason current = resolveCurrent(getSeasons(performanceId), LocalDateTime.now());
        Long currentId = current == null ? null : current.getId();
        if (Objects.equals(performance.getCurrentSeasonId(), currentId)) return false;
        syncPerformanceSummary(performance);
        return true;
    }

    /**
     * 활성 시즌이 끝났는데(공연 end_date 경과) 아직 안 끝난 다음 시즌이 있는 공연 — 즉 시즌 경계를 넘었지만 비정규화
     * 값이 아직 이전 시즌인 공연의 id. {@code PerformanceSeasonSyncScheduler}가 이 목록을 refreshCurrentSeason으로 맞춘다.
     */
    @Transactional(readOnly = true)
    public List<Long> findPerformanceIdsPastSeasonBoundary(LocalDateTime now) {
        return seasonPort.findPerformanceIdsPastSeasonBoundary(now);
    }

    /**
     * 시즌 회차 검증 — 비어 있으면 안 되고, now가 주어지면 모두 그 이후여야 하며, 이전 시즌이 있으면 그 마지막 회차
     * 이후여야 한다(시즌끼리 겹치지 않음). 시즌 시작일은 따로 받지 않고 회차의 가장 이른 날짜로 정한다.
     */
    public void validateSeasonDates(PerformanceSeason previous, List<LocalDateTime> enableDates, LocalDateTime now) {
        if (enableDates == null || enableDates.isEmpty())
            throw new IllegalArgumentException("공연 가능 날짜는 최소 1개 이상 입력해야 합니다.");
        if (now != null) {
            List<LocalDateTime> past = enableDates.stream().filter(d -> !d.isAfter(now)).toList();
            if (!past.isEmpty())
                throw new IllegalArgumentException("공연 가능 날짜는 현재 시각 이후여야 합니다: " + past);
        }
        if (previous != null && previous.getEndDate() != null && !minDate(enableDates).isAfter(previous.getEndDate()))
            throw new IllegalArgumentException(
                    "시즌의 회차는 이전 시즌 마지막 회차(%s) 이후여야 합니다.".formatted(previous.getEndDate()));
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private void saveDiscounts(Performance performance, PerformanceSeason season,
                               List<DiscountRequest> discounts, Long minPrice) {
        if (discounts == null || discounts.isEmpty()) return;
        if (discounts.size() > Discount.MAX_COUNT) {
            throw new IllegalArgumentException("할인은 최대 " + Discount.MAX_COUNT + "개까지 등록할 수 있습니다.");
        }
        discounts.forEach(d -> {
            Discount.validateName(d.getDiscountName());
            Discount.validate(d.getDiscountType(), d.getDiscountValue(), minPrice);
        });
        discountPort.saveAll(discounts.stream()
                .map(d -> Discount.builder()
                        .performance(performance)
                        .season(season)
                        .discountName(d.getDiscountName())
                        .discountType(d.getDiscountType())
                        .discountValue(d.getDiscountValue())
                        .build())
                .toList());
    }

    private Long currentMinPrice(Long seasonId) {
        return ticketInfoPort.findBySeasonIdAndDeletedFalse(seasonId).stream()
                .map(TicketInfo::getPrice)
                .min(Comparator.naturalOrder())
                .orElse(null);
    }

    private static Long minPrice(List<TicketInfoRequest> ticketInfos) {
        if (ticketInfos == null || ticketInfos.isEmpty()) return null;
        return ticketInfos.stream().mapToLong(TicketInfoRequest::getPrice).min().getAsLong();
    }

    private static LocalDateTime maxDate(List<LocalDateTime> dates) {
        if (dates == null || dates.isEmpty()) return null;
        return dates.stream().max(Comparator.naturalOrder()).orElseThrow();
    }

    private static LocalDateTime minDate(List<LocalDateTime> dates) {
        return dates.stream().min(Comparator.naturalOrder()).orElseThrow();
    }
}
