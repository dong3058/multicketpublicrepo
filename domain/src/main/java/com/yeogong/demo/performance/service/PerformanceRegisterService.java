package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.port.CrewInfoPort;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.genre.port.GenrePort;
import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.CrewInfo;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.request.CrewInfoRequest;
import com.yeogong.demo.performance.dto.request.PerformanceRegisterRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoRequest;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.event.event.PerformanceAutoCompleteSyncEvent;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class PerformanceRegisterService {

    private final PerformancePort performancePort;
    private final CrewInfoPort crewInfoPort;
    private final GenrePort genrePort;
    private final OutboxEventPublisher outboxEventPublisher;
    private final PerformanceSeasonService seasonService;

    @Transactional
    public Long register(PerformanceRegisterRequest request, Member member) {
        // 일반 공연·오픈런 모두 회차를 직접 지정해 첫 시즌으로 등록한다 — 오픈런의 이후 시즌은 수정 API로 이어 붙인다.
        // 공연 시작일·종료일은 입력받지 않고 회차의 가장 이른·늦은 날짜로 정한다.
        if (request.getEnableDates() == null || request.getEnableDates().isEmpty())
            throw new IllegalArgumentException("공연 가능 날짜는 최소 1개 이상 입력해야 합니다.");
        TicketInfoRequest.assertNoDuplicateType(request.getTicketInfos());
        TicketDate.assertNoDuplicateEnableDates(request.getEnableDates());
        seasonService.validateSeasonDates(null, request.getEnableDates(), LocalDateTime.now());
        // "현재 시각 ≤ 예매 오픈 < 첫 회차" 순서를 강제한다(task.md 공연 일정 시간 제약 재설계).
        validateTicketOpenDateNotPast(request.getTicketOpenDate());
        validateTicketOpenDateBeforeFirstTicketDate(request.getTicketOpenDate(), request.getEnableDates());

        Performance performance = savePerformance(request, member);
        saveCrewInfos(performance, request.getCrewInfos());

        seasonService.createSeason(performance, 1, request.getTicketOpenDate(),
                request.getAmount(), request.getEnableDates(), request.getTicketInfos(), request.getDiscounts());
        seasonService.syncPerformanceSummary(performance);

        // 자동완성 Redis 반영은 커밋 이후 PERFORMANCE_AUTOCOMPLETE_SYNC 소비가 한다 — 등록이 롤백돼도
        // 자동완성에 남는 일을 막는다.
        outboxEventPublisher.publish(OutboxEventType.PERFORMANCE_AUTOCOMPLETE_SYNC,
                new PerformanceAutoCompleteSyncEvent(performance.getId()));
        return performance.getId();
    }

    private Performance savePerformance(PerformanceRegisterRequest request, Member member) {
        Long minPrice = request.getTicketInfos() == null || request.getTicketInfos().isEmpty() ? null
                : request.getTicketInfos().stream().mapToLong(TicketInfoRequest::getPrice).min().orElse(0L);

        LocalDateTime endDate = request.getEnableDates().stream().max(Comparator.naturalOrder()).orElse(null);

        // FREE는 직접 고를 수 없고, 티켓 최저가가 0원이면 서버가 붙인다.
        CollectedGenrePolicy.assertFreeNotSelected(request.getGenres());
        List<GenreEntity> genres = CollectedGenrePolicy.syncFreeGenre(
                resolveGenres(request.getGenres()), minPrice, this::freeGenre);

        Performance performance = Performance.builder()
                .title(request.getTitle())
                .venue_name(request.getVenueName())
                .start_date(firstDate(request.getEnableDates()))
                .end_date(endDate)
                .ticketOpenDate(request.getTicketOpenDate())
                .area(request.getArea().getKoreanName())
                .isOpenRun(request.getIsOpenRun())
                .ticketLinks(request.getTicketLink() == null || request.getTicketLink().isBlank()
                        ? List.of() : List.of(request.getTicketLink().trim()))
                .posterUrl(request.getPosterImageUrl())
                .detailImageUrls(request.getDetailImageUrls())
                .runTime(request.getRunTime())
                .ageLimit(request.getAgeLimit())
                .synopsis(request.getSynopsis())
                .price(minPrice)
                .limitTime(request.getLimitTime())
                .inquiryContent(request.getInquiryContent())
                .organizer(request.getOrganizer())
                .precautions(request.getPrecautions())
                .maxReservationPerPerson(request.getMaxReservationPerPerson())
                // member 파라미터가 없던 시절엔 등록되는 모든 공연의 member가 항상 null이었다 —
                // "내 공연 목록"(member.id로 필터링)이 늘 빈 결과였고, @IsWriter가 붙은 수정/삭제/
                // 상세/대시보드 API도 ownerId==null이라 무조건 권한 거부됐다. CreatorService.register가
                // securityMemberRead()로 얻은 인증 회원을 여기까지 전달해 해결했다.
                .member(member)
                .build();

        performance.updateGenres(genres);
        performance.updateKopisSendInfo(Boolean.TRUE.equals(request.getKopisSendEnabled()),
                request.getPrfOriginator(), request.getSingleSale(), request.getAwards());
        return performancePort.save(performance);
    }

    // task.md 6번 — 요청 리스트의 인덱스를 그대로 orderIndex로 채번해 창작자의 입력 순서를 보존한다.
    private void saveCrewInfos(Performance performance, List<CrewInfoRequest> crewRequests) {
        if (crewRequests == null || crewRequests.isEmpty()) return;

        List<CrewInfo> crewInfos = new ArrayList<>();
        for (int i = 0; i < crewRequests.size(); i++) {
            CrewInfoRequest c = crewRequests.get(i);
            crewInfos.add(CrewInfo.builder()
                    .performance(performance)
                    .name(c.getName())
                    .castStaff(c.getCastStaff())
                    .role(c.getRole())
                    .profileImage(c.getProfileImageUrl())
                    .orderIndex(i)
                    .build());
        }

        crewInfoPort.saveAll(crewInfos);
    }

    private GenreEntity freeGenre() {
        return genrePort.findByGenreType(GenreType.FREE)
                .orElseThrow(() -> new RuntimeException("Genre not initialized: " + GenreType.FREE));
    }

    private List<GenreEntity> resolveGenres(List<GenreType> genreTypes) {
        if (genreTypes == null || genreTypes.isEmpty()) return List.of();
        CollectedGenrePolicy.assertSelectable(genreTypes);
        return genreTypes.stream()
                .map(type -> genrePort.findByGenreType(type)
                        .orElseThrow(() -> new RuntimeException("Genre not initialized: " + type)))
                .toList();
    }

    private static LocalDateTime firstDate(List<LocalDateTime> enableDates) {
        return enableDates.stream().min(Comparator.naturalOrder()).orElseThrow();
    }

    // 예매 오픈 일시는 현재 시각 이후여야 한다 — 과거로 넣으면 등록 즉시 판매가 열린 상태가 된다.
    private void validateTicketOpenDateNotPast(LocalDateTime ticketOpenDate) {
        if (ticketOpenDate != null && ticketOpenDate.isBefore(LocalDateTime.now())) {
            throw new IllegalArgumentException("예매 가능 일자는 현재 시각 이후여야 합니다: ticketOpenDate=" + ticketOpenDate);
        }
    }

    // 예매 시작은 첫 회차보다 반드시 앞서야 한다(같은 시각도 불가) — 시즌 생성·수정
    // (PerformanceSeasonService.createSeason/createNextSeason, PerformanceUpdateService.requireTicketOpenBeforeStart)과
    // 같은 규칙. 첫 회차 후보가 없으면 건너뛴다.
    private void validateTicketOpenDateBeforeFirstTicketDate(LocalDateTime ticketOpenDate,
                                                             List<LocalDateTime> ticketDates) {
        if (ticketOpenDate == null || ticketDates == null) return;
        ticketDates.stream()
                .min(Comparator.naturalOrder())
                .filter(firstDate -> !ticketOpenDate.isBefore(firstDate))
                .ifPresent(firstDate -> {
                    throw new IllegalArgumentException("예매 가능 일자는 첫 회차 이전이어야 합니다: ticketOpenDate="
                            + ticketOpenDate + ", 첫 회차=" + firstDate);
                });
    }
}
