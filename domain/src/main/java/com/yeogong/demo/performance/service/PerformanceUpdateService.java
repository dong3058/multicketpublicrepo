package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.port.CrewInfoPort;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.ticket.port.TicketInfoPort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.genre.port.GenrePort;
import com.yeogong.demo.favorite.port.FavoritePort;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.block.port.BlockPort;
import com.yeogong.demo.event.event.PerformanceAutoCompleteSyncEvent;
import com.yeogong.demo.event.event.PerformanceDetailCacheEvictEvent;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.genre.GenreUpdateRequest;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.performance.CrewInfo;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.port.PerformanceSeasonPort;
import com.yeogong.demo.performance.dto.request.CrewUpdateRequest;
import com.yeogong.demo.performance.dto.request.DetailImageUpdateRequest;
import com.yeogong.demo.performance.dto.request.DiscountRequest;
import com.yeogong.demo.performance.dto.request.DiscountUpdateRequest;
import com.yeogong.demo.performance.dto.request.PerformanceMetadataUpdate;
import com.yeogong.demo.performance.dto.request.PerformanceUpdateRequest;
import com.yeogong.demo.performance.dto.request.PerformanceUpdateRequestV2;
import com.yeogong.demo.performance.dto.request.TicketDateUpdateRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoUpdateRequest;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.performance.port.AutoCompleteIndex;
import com.yeogong.demo.s3file.service.S3Service;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

@Service
@RequiredArgsConstructor
@Slf4j
public class PerformanceUpdateService {

    private final PerformancePort performancePort;
    private final CrewInfoPort crewInfoPort;
    private final TicketInfoPort ticketInfoPort;
    private final TicketDatePort ticketDatePort;
    private final DiscountPort discountPort;
    private final PerformanceSeasonPort seasonPort;
    private final PerformanceSeasonService seasonService;
    private final S3Service s3Service;
    private final GenrePort genrePort;
    private final FavoritePort favoritePort;
    private final BlockPort blockPort;
    private final OutboxEventPublisher outboxEventPublisher;
    private final AutoCompleteIndex autoCompleteRedisService;
    private final PerformanceDetailCacheService performanceDetailCacheService;
    private final OrderPort orderPort;

    // closePerformancesByMember()에서 건별 트랜잭션 경계를 보장하기 위해 프록시를 통해 self-invoke 한다.
    @Lazy
    @Autowired
    private PerformanceUpdateService self;

    /** v2 수정 — seasonId로 대상 시즌을 고르고 티켓 값은 diff로 받는다({@link #updateTickets}). */
    @Transactional
    public void update(Long performanceId, PerformanceUpdateRequestV2 request) {
        Performance performance = findPerformance(performanceId);
        LocalDateTime now = LocalDateTime.now();
        List<PerformanceSeason> seasons = seasonService.getSeasons(performanceId);

        applyMetadata(performance, request);
        updateTickets(performance, seasons, request, now);
        finishUpdate(performance, performanceId);
    }

    /**
     * v1 수정 — 옛 요청 모양(티켓 값 전체 목록)을 대표 시즌 규칙으로 바꿔 처리한다({@link #updateTicketsV1}).
     * startDate·schedules·openRunEffectiveFrom은 시즌 도입 전 필드라 받기만 하고 쓰지 않는다.
     */
    @Transactional
    public void update(Long performanceId, PerformanceUpdateRequest request) {
        Performance performance = findPerformance(performanceId);
        LocalDateTime now = LocalDateTime.now();
        List<PerformanceSeason> seasons = seasonService.getSeasons(performanceId);

        applyMetadata(performance, request);
        updateTicketsV1(performance, seasons, request, now);
        finishUpdate(performance, performanceId);
    }

    private Performance findPerformance(Long performanceId) {
        return performancePort.findById(performanceId)
                .orElseThrow(() -> new ResourceNotFoundException("공연을 찾을 수 없습니다: " + performanceId));
    }

    private void applyMetadata(Performance performance, PerformanceMetadataUpdate request) {
        validateKopisSendToggle(performance, request);
        validateKopisExtraInfoLock(performance, request);

        // FREE 장르는 아래 시즌 반영 뒤 활성 시즌 최저가로 다시 맞춘다(syncFreeGenre) — 지금은 최저가를 모른다.
        List<GenreEntity> finalGenres = computeGenreDiff(performance, request.getGenreUpdate());
        // 시작일·예매 가능 일자는 아래 시즌 반영 뒤 syncPerformanceSummary가 활성 시즌 값으로 다시 채운다.
        performance.updateRegistered(
                request.getTitle(), request.getVenueName(),
                performance.getStart_date(), performance.getTicketOpenDate(),
                // updateRegistered(area: Area)는 그대로다 — 입력은 Region이라 toArea()로 역변환한다
                // (GWANGJU_JEONNAM은 GWANGJU로 대표, Region.toArea() 참고).
                finalGenres, request.getRegion().toArea(),
                request.getIsOpenRun(), request.getRunTime(),
                request.getAgeLimit(), request.getSynopsis(),
                null, null);

        performance.updateLimitTime(request.getLimitTime());
        performance.updateInquiryInfo(request.getInquiryContent(), request.getMaxReservationPerPerson());
        performance.updateOrganizer(request.getOrganizer());
        performance.updatePrecautions(request.getPrecautions());
        if (request.getKopisSendEnabled() != null) {
            performance.updateKopisSendInfo(request.getKopisSendEnabled(),
                    request.getPrfOriginator(), request.getSingleSale(), request.getAwards());
        }

        if (request.isPosterChanged() && request.getPosterImageUrl() != null) {
            performance.updatePosterUrl(request.getPosterImageUrl());
        }

        List<String> finalDetailImageUrls = computeDetailImageDiff(performance, request.getDetailImageUpdate());
        performance.updateDetailImageUrls(finalDetailImageUrls);

        updateCrews(performance, request.getCrews());
    }

    private void finishUpdate(Performance performance, Long performanceId) {
        seasonService.syncPerformanceSummary(performance);
        syncFreeGenre(performance);

        outboxEventPublisher.publish(OutboxEventType.PERFORMANCE_AUTOCOMPLETE_SYNC,
                new PerformanceAutoCompleteSyncEvent(performanceId));
        // 공개 상세 조회(PerformanceService.getPerformanceDetail)의 L1 캐시가 수정 내용을 최대
        // refreshAfterWrite(2분)~expireAfterWrite(10분)까지 stale하게 들고 있지 않도록 무효화를
        // 요청한다. outbox에 적재해 이 트랜잭션과 같이 커밋되고, 실제 invalidate()는 CDC → MQ를
        // 거쳐 비동기로 실행된다(RabbitMqManager.processByType, PERFORMANCE_DETAIL_CACHE_EVICT) —
        // 커밋 직후 여기서 직접 호출하던 것과 달리 이 사이에 앱이 죽어도 이벤트가 유실되지 않는다.
        outboxEventPublisher.publish(OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT,
                new PerformanceDetailCacheEvictEvent(performanceId));
    }

    @Transactional
    public void deletePerformance(Long performanceId) {
        Performance performance = performancePort.findById(performanceId)
                .orElseThrow(() -> new ResourceNotFoundException("없는 공연 삭제는 안됩니다"));
        if (performance.isDeleted()) return;

        performance.updateDeleted();
        outboxEventPublisher.publish(OutboxEventType.PERFORMANCE_AUTOCOMPLETE_SYNC,
                new PerformanceAutoCompleteSyncEvent(performanceId));
        // 삭제 후에도 공개 상세 조회 L1 캐시에 삭제 전 스냅샷이 최대 10분간 남아 있지 않도록 무효화를
        // outbox에 적재한다 — update()와 동일한 이유(CDC 기반 MQ로 커밋-후 유실 gap을 없앰).
        outboxEventPublisher.publish(OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT,
                new PerformanceDetailCacheEvictEvent(performanceId));

        List<String> cdnUrls = new ArrayList<>();
        if (performance.getPosterUrl() != null) cdnUrls.add(performance.getPosterUrl());
        Collections.addAll(cdnUrls, performance.getDetailImageUrls());
        performance.getCrewInfos().stream()
                .map(CrewInfo::getProfileImage)
                .filter(Objects::nonNull)
                .forEach(cdnUrls::add);

        s3Service.bulkDeleteByCdnUrls(cdnUrls);

        // CrewInfo/GenreAssociation은 자체 deleted 컬럼이 없으므로, cascade=ALL+orphanRemoval을
        // 이용해 실제로 제거(hard-delete)한다.
        performance.clearCrewInfos();
        performance.clearGenreAssociations();

        softDeleteDependents(performanceId);
    }

    private void softDeleteDependents(Long performanceId) {
        seasonPort.softDeleteAllByPerformanceId(performanceId);
        ticketDatePort.softDeleteAllByPerformanceId(performanceId);
        ticketInfoPort.softDeleteAllByPerformanceId(performanceId);
        discountPort.softDeleteAllByPerformanceId(performanceId);
        favoritePort.softDeleteAllByPerformanceId(performanceId);
        blockPort.softDeleteAllByPerformanceId(performanceId);
    }

    /**
     * 회원 탈퇴로 남겨진 공연 1건을 정리한다. 창작자가 직접 지우는 {@link #deletePerformance(Long)}처럼 삭제 표시를
     * 하고 회차·찜·차단을 soft-delete한다 — 그래서 목록·검색·상세 어디서도 조회되지 않는다. 자동완성(Redis)·상세
     * L1 캐시는 여기서 공연마다 이벤트로 비우지 않고, 호출부 {@link #closePerformancesByMember}가 모든 공연을
     * 정리한 뒤 한 번에 지운다. 다만 포스터·상세 이미지, 출연진, 장르, 티켓 종류·할인은 지우지 않는다 — 관람을 마친 관객의
     * 예매 내역이 주문을 통해 이 공연 정보를 계속 끌어오기 때문이다(시즌도 같은 이유로 남긴다). member_id는 FK 없는 값으로만 남는다.
     *
     * <p>정산 생성 배치(SettlementBatchConfig)는 공연 삭제 여부를 보지 않으므로, 탈퇴 시점에 아직 만들어지지 않은
     * 정산도 시즌이 끝나면 그대로 생성된다.</p>
     *
     * <p>이미 삭제된 공연이면 아무것도 하지 않아 재실행에 안전하다.</p>
     */
    @Transactional
    public void closeForWithdrawal(Long performanceId) {
        Performance performance = performancePort.findById(performanceId)
                .orElseThrow(() -> new ResourceNotFoundException("없는 공연입니다: " + performanceId));
        if (performance.isDeleted()) return;

        performance.updateDeleted();

        ticketDatePort.softDeleteAllByPerformanceId(performanceId);
        favoritePort.softDeleteAllByPerformanceId(performanceId);
        blockPort.softDeleteAllByPerformanceId(performanceId);
    }

    /**
     * 회원 탈퇴 시 그 회원이 등록한 공연을 정리한다({@link #closeForWithdrawal(Long)}, 이미지·출연진 등은 남김).
     * 이 메서드 자체는 트랜잭션을 걸지 않고, {@code self}(프록시)를 통해 공연 1건씩 호출한다 — 공연마다 별도
     * 트랜잭션으로 커밋되어 (1) 이미 커밋된 이전 건들은 이후 실패와 무관하게 그대로 유지되고, (2) 다수 공연을
     * 하나의 긴 트랜잭션/락으로 묶지 않는다.
     * 공연 1건이라도 실패하면 로그를 남기고 그 즉시 예외를 던져 나머지 공연은 시도하지 않는다 — 계속 진행해서
     * "공연 일부만 정리된 채 이후 단계(Redis 로그아웃, 이니시스 파트너 탈퇴 표시, member 하드 삭제)까지 흘러가
     * 버리는" 상황을 막기 위해서다. 호출부(RabbitMqManager.processMemberEvent, 라이브 트래픽과
     * InboxEventService.retry 관리자 수동 재실행 양쪽 모두)는 이 예외를 그대로 전파시켜 DLQ 재시도·
     * inbox_event FAILED 기록으로 넘긴다 — {@link #closeForWithdrawal(Long)}가 멱등이라 처음부터 다시 불러도 안전하다.
     * 회원 탈퇴 요청(MemberService.delete)이 outbox에 적재한 이벤트를 RabbitMqManager 컨슈머 스레드가
     * 비동기로 실행하므로, 회원 탈퇴 요청 자체는 이 작업을 기다리지 않고 즉시 응답한다.
     *
     * <p>공연을 모두 정리한 뒤 자동완성 Redis 색인과 공개 상세 L1 캐시를 한 번에 지운다. 이미 회원 탈퇴 이벤트를
     * 처리하는 MQ 컨슈머 안이라 공연마다 outbox 이벤트를 다시 발행할 필요가 없다. 대상은 이미 삭제된 공연까지 포함한
     * 회원의 공연 전체다 — 앞선 시도에서 공연 정리만 커밋되고 캐시 삭제 전에 실패했다가 재시도되는 경우에도 빠짐없이
     * 지우기 위해서다(이미 없는 키를 지워도 무해하다). L1 캐시는 이 컨슈머가 도는 인스턴스의 것만 지워지지만, 공개
     * 상세 조회가 캐시 전에 DB로 삭제 여부를 확인하므로 다른 인스턴스에 남은 캐시가 노출되지는 않는다.</p>
     */
    public void closePerformancesByMember(Long memberId) {
        List<Long> performanceIds = performancePort.findIdsByMemberId(memberId);
        for (Long performanceId : performanceIds) {
            try {
                self.closeForWithdrawal(performanceId);
            } catch (Exception e) {
                log.error("회원 탈퇴에 따른 공연 정리 실패 - memberId: {}, performanceId: {}, error: {}",
                        memberId, performanceId, e.getMessage(), e);
                throw new RuntimeException(
                        "회원 탈퇴에 따른 공연 정리 실패 - memberId: " + memberId + ", performanceId: " + performanceId, e);
            }
        }

        autoCompleteRedisService.removeAll(
                performanceIds.stream().map(String::valueOf).toList(), PerformanceType.PERFORMANCE);
        performanceDetailCacheService.invalidateAll(performanceIds);
    }

    // ── private ──────────────────────────────────────────────────────────

    /**
     * 시즌 단위 수정. 요청의 seasonId로 대상을 고른다.
     * <ul>
     *   <li>seasonId 있음 → 그 시즌의 좌석 수·회차·티켓 종류·할인(diff)과 예매 가능 일자를 고친다. 예매가 열린 시즌이면
     *       값이 바뀌는 요청을 거부한다 — 과거·현재·미래 시즌 모두 같은 규칙이다.</li>
     *   <li>seasonId 없음 + 티켓 값 있음 → 마지막 시즌 뒤에 새 시즌을 만든다(오픈런만, 시즌이 하나도 없으면 1번 시즌).
     *       이때 diff 목록의 추가 항목(id 없음)만 새 시즌 값으로 쓰고, ticketOpenDate가 새 시즌의 예매 가능 일자다.</li>
     *   <li>seasonId 없음 + 티켓 값 없음 → 시즌은 건드리지 않는다(메타데이터만 수정).</li>
     * </ul>
     * 시즌 시작일·종료일은 입력받지 않고 회차로 정한다.
     */
    private void updateTickets(Performance performance, List<PerformanceSeason> seasons,
                               PerformanceUpdateRequestV2 request, LocalDateTime now) {
        boolean hasTicketChange = request.getAmount() != null || request.getTicketDates() != null
                || request.getTicketInfos() != null || request.getDiscounts() != null;

        if (request.getSeasonId() != null) {
            updateSeason(performance, seasons, request, hasTicketChange, now);
            return;
        }
        if (!hasTicketChange) return;

        if (seasons.isEmpty()) {
            List<LocalDateTime> dates = newDates(request);
            seasonService.validateSeasonDates(null, dates, now);
            PerformanceSeason created = seasonService.createSeason(performance, 1, request.getTicketOpenDate(),
                    request.getAmount(), dates, newTicketInfos(request), newDiscounts(request));
            requireTicketOpenBeforeStart(created);
            return;
        }
        if (!Boolean.TRUE.equals(performance.getIsOpenRun())) {
            throw new IllegalArgumentException(
                    "일반 공연은 시즌을 추가할 수 없습니다. 기존 시즌을 고치려면 seasonId를 함께 보내세요.");
        }
        seasonService.createNextSeason(performance, seasons.get(seasons.size() - 1), request.getTicketOpenDate(),
                request.getAmount(), newDates(request), newTicketInfos(request), newDiscounts(request), now);
    }

    private void updateSeason(Performance performance, List<PerformanceSeason> seasons,
                              PerformanceUpdateRequestV2 request, boolean hasTicketChange, LocalDateTime now) {
        PerformanceSeason target = seasons.stream()
                .filter(season -> season.getId().equals(request.getSeasonId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("해당 공연의 시즌이 아닙니다: seasonId=" + request.getSeasonId()));
        boolean ticketOpenDateChanged = request.getTicketOpenDate() != null
                && !request.getTicketOpenDate().equals(target.getTicketOpenDate());
        if (!hasTicketChange && !ticketOpenDateChanged) return;

        // 예매가 열린 시즌은 관객이 이미 본 가격·회차라 바꾸지 않는다(기존 "예매 시작 이후 수정 불가" 제한).
        if (target.isTicketOpened(now)) {
            throw new IllegalStateException("티켓 예매가 시작된 시즌은 좌석 수·회차·티켓·할인·예매 가능 일자를 변경할 수 없습니다.");
        }

        applyToSeason(performance, seasons, target, request.getAmount(), request.getTicketDates(),
                request.getTicketInfos(), request.getDiscounts(), ticketOpenDateChanged ? request.getTicketOpenDate() : null, now);
    }

    /**
     * 예매 전 시즌에 diff와 예매 가능 일자(null이면 그대로)를 반영하고 시즌 검증(예매 가능 일자 &lt; 첫 회차, 앞뒤 시즌과
     * 겹침 금지)을 한다. v1·v2가 같은 검증을 거치도록 둘 다 이 메서드로 반영한다.
     */
    private void applyToSeason(Performance performance, List<PerformanceSeason> seasons, PerformanceSeason target,
                               Long amount, List<TicketDateUpdateRequest> ticketDates,
                               List<TicketInfoUpdateRequest> ticketInfos, List<DiscountUpdateRequest> discounts,
                               LocalDateTime newTicketOpenDate, LocalDateTime now) {
        seasonService.applySeasonDiff(performance, previousOf(seasons, target), target, amount,
                ticketDates, ticketInfos, discounts, now);
        if (newTicketOpenDate != null) {
            // 예매 가능 일자를 바꾸는 경우에만 현재 시각 이후인지 본다 — 그대로 둔 값은 등록·이전 수정 때 이미 검증됐다.
            if (newTicketOpenDate.isBefore(now)) {
                throw new IllegalArgumentException("예매 가능 일자는 현재 시각 이후여야 합니다: ticketOpenDate=" + newTicketOpenDate);
            }
            target.updateSchedule(target.getStartDate(), target.getEndDate(), newTicketOpenDate);
        }
        requireTicketOpenBeforeStart(target);

        // 시즌끼리 겹치지 않게 — 다음 시즌이 있으면 이 시즌 마지막 회차는 다음 시즌 첫 회차 이전이어야 한다.
        PerformanceSeason next = nextOf(seasons, target);
        if (next != null && target.getEndDate() != null && next.getStartDate() != null
                && !target.getEndDate().isBefore(next.getStartDate())) {
            throw new IllegalArgumentException(
                    "시즌의 회차는 다음 시즌 첫 회차(%s) 이전이어야 합니다.".formatted(next.getStartDate()));
        }
    }

    /**
     * v1 티켓 값 반영. 옛 클라이언트는 메타데이터만 고칠 때도 티켓 값 전체를 그대로 다시 보내므로, 대표 시즌
     * ({@link PerformanceSeasonService#resolveCurrent}) 현재 값과 같으면 변경 없음으로 본다(순서 무관 비교).
     * 다르면 대표 시즌을 보낸 목록으로 통째로 교체한다 — 목록을 기존 항목과 맞춰 diff(같은 것 유지·없는 것 삭제·새 것
     * 추가)로 바꾼 뒤 v2와 같은 경로({@link #applyToSeason})로 반영해 시즌 검증을 똑같이 받게 한다.
     * v1으로는 새 시즌을 만들지 않는다. 다만 시즌이 하나도 없으면 v2처럼 1번 시즌을 만든다.
     */
    private void updateTicketsV1(Performance performance, List<PerformanceSeason> seasons,
                                 PerformanceUpdateRequest request, LocalDateTime now) {
        TicketInfoRequest.assertNoDuplicateType(request.getTicketInfos());
        TicketDate.assertNoDuplicateEnableDates(request.getEnableDates());

        PerformanceSeason current = PerformanceSeasonService.resolveCurrent(seasons, now);
        if (current == null) {
            createFirstSeasonV1(performance, request, now);
            return;
        }

        List<TicketDate> currentDates = request.getEnableDates() == null ? List.of()
                : ticketDatePort.findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(current.getId());
        List<TicketInfo> currentInfos = request.getTicketInfos() == null ? List.of()
                : ticketInfoPort.findBySeasonIdAndDeletedFalse(current.getId());
        List<Discount> currentDiscounts = request.getDiscounts() == null ? List.of()
                : discountPort.findBySeasonIdAndDeletedFalse(current.getId());

        List<TicketDateUpdateRequest> dateDiff = request.getEnableDates() == null ? null
                : ticketDateReplaceDiff(currentDates, request.getEnableDates());
        List<TicketInfoUpdateRequest> infoDiff = request.getTicketInfos() == null ? null
                : ticketInfoReplaceDiff(currentInfos, request.getTicketInfos());
        List<DiscountUpdateRequest> discountDiff = request.getDiscounts() == null ? null
                : discountReplaceDiff(currentDiscounts, request.getDiscounts());
        Long amount = current.isAmountChanged(request.getAmount()) ? request.getAmount() : null;
        LocalDateTime ticketOpenDate = current.isTicketOpenDateChanged(request.getTicketOpenDate())
                ? request.getTicketOpenDate() : null;

        if (amount == null && ticketOpenDate == null
                && isEmpty(dateDiff) && isEmpty(infoDiff) && isEmpty(discountDiff)) return;

        // v1은 시즌을 고를 수 없어 대표 시즌만 고친다 — 예매가 열린 시즌을 바꾸려면 시즌을 지정하는 v2를 쓰게 한다.
        if (current.isTicketOpened(now)) {
            throw new IllegalArgumentException("예매가 시작된 시즌은 v1으로 수정할 수 없습니다. "
                    + "/api/v2/creator/update에서 seasonId를 지정해 수정하세요.");
        }

        applyToSeason(performance, seasons, current, amount, emptyToNull(dateDiff), emptyToNull(infoDiff),
                emptyToNull(discountDiff), ticketOpenDate, now);
    }

    // v2의 "시즌 없음 + 티켓 값" 경로와 같다. ticketOpenDate는 v1에서 늘 오므로 티켓 값 판단에서 뺀다.
    private void createFirstSeasonV1(Performance performance, PerformanceUpdateRequest request, LocalDateTime now) {
        boolean hasTicketChange = request.getAmount() != null || request.getEnableDates() != null
                || request.getTicketInfos() != null || request.getDiscounts() != null;
        if (!hasTicketChange) return;
        seasonService.validateSeasonDates(null, request.getEnableDates(), now);
        PerformanceSeason created = seasonService.createSeason(performance, 1, request.getTicketOpenDate(),
                request.getAmount(), request.getEnableDates(), request.getTicketInfos(), request.getDiscounts());
        requireTicketOpenBeforeStart(created);
    }

    // 회차는 일시 집합으로 맞춘다 — 같은 일시는 유지(잔여 좌석 보존), 목록에 없는 기존 회차는 삭제, 새 일시는 추가.
    private static List<TicketDateUpdateRequest> ticketDateReplaceDiff(List<TicketDate> current,
                                                                       List<LocalDateTime> requested) {
        Set<LocalDateTime> requestedSet = new HashSet<>(requested);
        Set<LocalDateTime> currentSet = new HashSet<>();
        List<TicketDateUpdateRequest> diff = new ArrayList<>();
        for (TicketDate td : current) {
            currentSet.add(td.getEnableDate());
            if (!requestedSet.contains(td.getEnableDate())) {
                diff.add(new TicketDateUpdateRequest(td.getId(), null, true));
            }
        }
        requestedSet.stream()
                .filter(date -> !currentSet.contains(date))
                .sorted()
                .forEach(date -> diff.add(new TicketDateUpdateRequest(null, date, false)));
        return diff;
    }

    private static List<TicketInfoUpdateRequest> ticketInfoReplaceDiff(List<TicketInfo> current,
                                                                       List<TicketInfoRequest> requested) {
        List<TicketInfoUpdateRequest> diff = new ArrayList<>();
        List<TicketInfoRequest> added = matchByKey(current, requested,
                ti -> List.of(String.valueOf(ti.getTicketType()), String.valueOf(ti.getPrice())),
                r -> List.of(String.valueOf(r.getTicketType()), String.valueOf(r.getPrice())),
                removed -> diff.add(new TicketInfoUpdateRequest(removed.getId(), null, null, true)));
        added.forEach(r -> diff.add(new TicketInfoUpdateRequest(null, r.getTicketType(), r.getPrice(), false)));
        return diff;
    }

    private static List<DiscountUpdateRequest> discountReplaceDiff(List<Discount> current,
                                                                   List<DiscountRequest> requested) {
        List<DiscountUpdateRequest> diff = new ArrayList<>();
        List<DiscountRequest> added = matchByKey(current, requested,
                d -> List.of(String.valueOf(d.getDiscountName()), String.valueOf(d.getDiscountType()),
                        String.valueOf(d.getDiscountValue())),
                r -> List.of(String.valueOf(r.getDiscountName()), String.valueOf(r.getDiscountType()),
                        String.valueOf(r.getDiscountValue())),
                removed -> diff.add(new DiscountUpdateRequest(removed.getId(), null, null, null, true)));
        added.forEach(r -> diff.add(
                new DiscountUpdateRequest(null, r.getDiscountName(), r.getDiscountType(), r.getDiscountValue(), false)));
        return diff;
    }

    /**
     * 기존 항목과 요청 항목을 값(key)으로 짝짓는다 — 같은 값이 여러 개면 개수만큼만 짝짓는다(순서 무관 다중 집합 비교).
     * 짝이 없는 기존 항목은 onRemoved로 넘기고, 짝이 없는 요청 항목을 돌려준다.
     */
    private static <E, R> List<R> matchByKey(List<E> current, List<R> requested,
                                             Function<E, List<String>> currentKey,
                                             Function<R, List<String>> requestedKey,
                                             Consumer<E> onRemoved) {
        Map<List<String>, Integer> remaining = new HashMap<>();
        requested.forEach(r -> remaining.merge(requestedKey.apply(r), 1, Integer::sum));
        for (E item : current) {
            List<String> key = currentKey.apply(item);
            Integer count = remaining.get(key);
            if (count == null || count == 0) {
                onRemoved.accept(item);
            } else {
                remaining.put(key, count - 1);
            }
        }
        List<R> added = new ArrayList<>();
        for (R r : requested) {
            List<String> key = requestedKey.apply(r);
            Integer count = remaining.get(key);
            if (count != null && count > 0) {
                added.add(r);
                remaining.put(key, count - 1);
            }
        }
        return added;
    }

    private static boolean isEmpty(List<?> list) {
        return list == null || list.isEmpty();
    }

    private static <T> List<T> emptyToNull(List<T> list) {
        return isEmpty(list) ? null : list;
    }

    // 예매 가능 일자가 시즌 첫 회차보다 늦거나 같으면 "예매 시작 전에 공연이 이미 시작"하는 모순이라 막는다(같은 시각도 불가).
    private static void requireTicketOpenBeforeStart(PerformanceSeason season) {
        if (season.getTicketOpenDate() != null && season.getStartDate() != null
                && !season.getTicketOpenDate().isBefore(season.getStartDate())) {
            throw new IllegalArgumentException("예매 가능 일자는 시즌 첫 회차 이전이어야 합니다: ticketOpenDate="
                    + season.getTicketOpenDate() + ", 첫 회차=" + season.getStartDate());
        }
    }

    // 새 시즌을 만들 때는 diff 목록 중 추가 항목(id 없음, 삭제 아님)만 쓴다. 목록이 null이면 null(=이전 시즌 승계).
    private static List<LocalDateTime> newDates(PerformanceUpdateRequestV2 request) {
        if (request.getTicketDates() == null) return null;
        return request.getTicketDates().stream()
                .filter(d -> d.getTicketDateId() == null && !d.isDeleted() && d.getEnableDate() != null)
                .map(TicketDateUpdateRequest::getEnableDate)
                .toList();
    }

    private static List<TicketInfoRequest> newTicketInfos(PerformanceUpdateRequestV2 request) {
        if (request.getTicketInfos() == null) return null;
        return request.getTicketInfos().stream()
                .filter(t -> t.getTicketInfoId() == null && !t.isDeleted())
                .map(t -> new TicketInfoRequest(t.getTicketType(), t.getPrice()))
                .toList();
    }

    private static List<DiscountRequest> newDiscounts(PerformanceUpdateRequestV2 request) {
        if (request.getDiscounts() == null) return null;
        return request.getDiscounts().stream()
                .filter(d -> d.getDiscountId() == null && !d.isDeleted())
                .map(d -> new DiscountRequest(d.getDiscountName(), d.getDiscountType(), d.getDiscountValue()))
                .toList();
    }

    private static PerformanceSeason previousOf(List<PerformanceSeason> seasons, PerformanceSeason season) {
        int index = seasons.indexOf(season);
        return index > 0 ? seasons.get(index - 1) : null;
    }

    private static PerformanceSeason nextOf(List<PerformanceSeason> seasons, PerformanceSeason season) {
        int index = seasons.indexOf(season);
        return index >= 0 && index < seasons.size() - 1 ? seasons.get(index + 1) : null;
    }

    /**
     * task.md 6번 — 기존 크루(crewId 있음)는 orderIndex를 건드리지 않아 입력 순서가 그대로
     * 보존되고, 신규 크루(crewId 없음)만 기존 최대 orderIndex 다음부터 이어서 채번된다. 삭제된
     * 크루는 제거만 하고 남은 크루의 orderIndex는 그대로 둔다 — 값 사이에 빈틈이 생겨도 정렬
     * 결과(오름차순)에는 영향이 없다.
     */
    private void updateCrews(Performance performance, List<CrewUpdateRequest> requests) {
        if (requests == null) return;

        int nextOrderIndex = performance.getCrewInfos().stream()
                .mapToInt(CrewInfo::getOrderIndex)
                .max().orElse(-1) + 1;

        for (CrewUpdateRequest req : requests) {
            if (req.isDeleted()) {
                if (req.getCrewId() != null) crewInfoPort.deleteById(req.getCrewId());
                continue;
            }

            if (req.getCrewId() != null) {
                CrewInfo crew = crewInfoPort.findById(req.getCrewId())
                        .orElseThrow(() -> new ResourceNotFoundException("크루를 찾을 수 없습니다: " + req.getCrewId()));
                crew.update(req.getName(), req.getCastStaff(), req.getRole());
                if (req.isImageChanged() && req.getProfileImageUrl() != null) {
                    crew.updateProfileImage(req.getProfileImageUrl());
                }
            } else {
                crewInfoPort.save(CrewInfo.builder()
                        .performance(performance)
                        .name(req.getName())
                        .castStaff(req.getCastStaff())
                        .role(req.getRole())
                        .profileImage(req.getProfileImageUrl())
                        .orderIndex(nextOrderIndex++)
                        .build());
            }
        }
    }

    /**
     * 일반 공연은 예매 오픈 일시가 지나면(판매가 열리면) KOPIS 전송 부가 정보(극작가/단독판매/수상실적)를 바꿀 수
     * 없다 — 오픈런은 범위 밖이라 건너뛴다. 예매 오픈 일시가 없는 옛 데이터는 잠그지 않는다. 전송 여부 자체는
     * {@link #validateKopisSendToggle}이 판매 이력 기준으로 막는다.
     */
    private void validateKopisExtraInfoLock(Performance performance, PerformanceMetadataUpdate request) {
        if (request.getKopisSendEnabled() == null || Boolean.TRUE.equals(request.getIsOpenRun())) return;
        LocalDateTime ticketOpenDate = performance.getTicketOpenDate();
        if (ticketOpenDate == null || LocalDateTime.now().isBefore(ticketOpenDate)) return;
        if (performance.isKopisExtraInfoChanged(request.getKopisSendEnabled(),
                request.getPrfOriginator(), request.getSingleSale(), request.getAwards())) {
            throw new IllegalStateException(
                    "일반 공연은 예매 오픈 이후 KOPIS 전송 정보(극작가/단독판매/수상실적)를 변경할 수 없습니다.");
        }
    }

    /**
     * KOPIS 전송 여부는 판매 이력(결제 확정된 주문, 이후 취소 포함)이 하나라도 생기면 바꿀 수 없다 — 공연 시작
     * 여부와 무관하다. 판매 도중 전송을 켜면 앞서 안 보낸 예매의 취소만 KOPIS에 가고(예매 없는 취소), 끄면 이미
     * 보낸 예매의 취소가 빠져 KOPIS 쪽 매수/금액이 어긋난다. 판매 이력이 없으면 어느 쪽으로 바꿔도 이후 예매/취소가
     * 같은 기준으로 묶여 안전하다.
     */
    private void validateKopisSendToggle(Performance performance, PerformanceMetadataUpdate request) {
        if (request.getKopisSendEnabled() == null
                || request.getKopisSendEnabled() == performance.isKopisSendEnabled()) return;
        if (orderPort.existsByPerformance_IdAndPaidAtIsNotNull(performance.getId())) {
            throw new IllegalStateException("판매 이력이 있는 공연은 KOPIS 전송 여부를 변경할 수 없습니다.");
        }
    }

    // FREE는 직접 고를 수 없고, 활성 시즌 최저가(syncPerformanceSummary가 채운 performance.price)가 0원이면 서버가
    // 붙이고 아니면 뗀다.
    private void syncFreeGenre(Performance performance) {
        List<GenreEntity> current = performance.getGenreAssociations().stream()
                .map(ga -> ga.getGenre())
                .toList();
        performance.updateGenres(CollectedGenrePolicy.syncFreeGenre(current, performance.getPrice(), this::freeGenre));
    }

    private List<String> computeDetailImageDiff(Performance performance, DetailImageUpdateRequest request) {
        if (request == null) {
            return List.of(performance.getDetailImageUrls());
        }

        Set<String> toDelete = new HashSet<>(request.safeDeleteImages());

        List<String> remaining = Arrays.stream(performance.getDetailImageUrls())
                .filter(url -> !toDelete.contains(url))
                .toList();

        Set<String> remainingUrls = new HashSet<>(remaining);
        List<String> toAdd = request.safeAddImages().stream()
                .filter(url -> !remainingUrls.contains(url))
                .toList();

        List<String> result = new ArrayList<>(remaining);
        result.addAll(toAdd);
        return result;
    }

    private GenreEntity freeGenre() {
        return genrePort.findByGenreType(GenreType.FREE)
                .orElseThrow(() -> new RuntimeException("Genre not initialized: " + GenreType.FREE));
    }

    private List<GenreEntity> computeGenreDiff(Performance performance, GenreUpdateRequest request) {
        if (request == null) {
            return performance.getGenreAssociations().stream()
                    .map(ga -> ga.getGenre())
                    .toList();
        }

        CollectedGenrePolicy.assertSelectable(request.safeAddGenres());
        CollectedGenrePolicy.assertFreeNotSelected(request.safeAddGenres());
        Set<GenreType> toDelete = new HashSet<>(request.safeDeleteGenres());

        List<GenreEntity> remaining = performance.getGenreAssociations().stream()
                .filter(ga -> !toDelete.contains(ga.getGenre().getGenreType()))
                .map(ga -> ga.getGenre())
                .toList();

        Set<GenreType> remainingTypes = new HashSet<>();
        remaining.forEach(g -> remainingTypes.add(g.getGenreType()));

        List<GenreEntity> toAdd = request.safeAddGenres().stream()
                .filter(type -> !remainingTypes.contains(type))
                .map(type -> genrePort.findByGenreType(type)
                        .orElseThrow(() -> new RuntimeException("Genre not initialized: " + type)))
                .toList();

        // FREE는 가격에서 서버가 붙이는 장르라 선택 상한(MAX_GENRE_COUNT)에 포함하지 않는다.
        int total = (int) (remaining.stream().filter(g -> g.getGenreType() != GenreType.FREE).count() + toAdd.size());
        if (total > Performance.MAX_GENRE_COUNT) {
            throw new IllegalArgumentException(
                    "장르는 최대 " + Performance.MAX_GENRE_COUNT + "개까지 선택할 수 있습니다. 요청 결과: " + total + "개");
        }

        List<GenreEntity> result = new ArrayList<>(remaining);
        result.addAll(toAdd);
        return result;
    }
}
