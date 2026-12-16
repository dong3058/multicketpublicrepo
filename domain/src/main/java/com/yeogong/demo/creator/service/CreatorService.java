package com.yeogong.demo.creator.service;

import org.springframework.transaction.annotation.Propagation;
import java.util.function.Supplier;
import java.util.function.Consumer;
import java.nio.charset.StandardCharsets;
import java.io.Writer;
import java.io.UncheckedIOException;
import java.io.OutputStreamWriter;
import java.io.OutputStream;
import java.io.IOException;
import java.io.BufferedWriter;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.settlement.port.SettlementPort;
import com.yeogong.demo.creator.CreatorPerformanceFilter;
import com.yeogong.demo.creator.ReservationHistorySortOption;
import com.yeogong.demo.creator.dto.BenchmarkDto;
import com.yeogong.demo.creator.dto.BulkTicketReceivedResponse;
import com.yeogong.demo.creator.dto.CreatorDashboardResponse;
import com.yeogong.demo.creator.dto.CreatorDashboardResponseV2;
import com.yeogong.demo.creator.dto.CreatorPerformanceDetailResponse;
import com.yeogong.demo.creator.dto.CreatorPerformanceDetailResponseV2;
import com.yeogong.demo.creator.dto.CreatorPerformanceDto;
import com.yeogong.demo.creator.dto.CreatorPerformanceResponse;
import com.yeogong.demo.creator.dto.CreatorReservationDto;
import com.yeogong.demo.creator.dto.CreatorReservationHistoryResponse;
import com.yeogong.demo.creator.dto.CreatorReservationHistoryRowDto;
import com.yeogong.demo.creator.dto.CreatorReservationListResponse;
import com.yeogong.demo.creator.dto.CreatorReservationRowDto;
import com.yeogong.demo.creator.dto.DailyBookingTrendDto;
import com.yeogong.demo.creator.dto.DdayBookingBucketDto;
import com.yeogong.demo.creator.dto.DdayBookingCountDto;
import com.yeogong.demo.creator.dto.ReservationOrderAggDto;
import com.yeogong.demo.creator.dto.ReservationSessionSummaryDto;
import com.yeogong.demo.creator.dto.ReservationSummaryDto;
import com.yeogong.demo.creator.dto.SessionOccupancyDto;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.inquiry.InquiryService;
import com.yeogong.demo.inquiry.InquiryType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.service.PerformanceSeasonService;
import com.yeogong.demo.ticket.dto.SeasonTabDto;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.dto.request.PerformanceRegisterRequest;
import com.yeogong.demo.performance.dto.request.PerformanceRegisterRequestV2;
import com.yeogong.demo.performance.dto.request.PerformanceUpdateRequest;
import com.yeogong.demo.performance.dto.request.PerformanceUpdateRequestV2;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetail;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetailV2;
import com.yeogong.demo.performance.service.PerformanceRegisterService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.CreatorSettlementListResponse;
import com.yeogong.demo.settlement.dto.SettlementItemDto;
import com.yeogong.demo.ticket.dto.TicketAccountResponse;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.ticket.service.TicketAccountService;
import com.yeogong.demo.util.ContentType;
import com.yeogong.demo.util.annotation.IsWriter;
import com.yeogong.demo.util.annotation.RequireBusinessAuth;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RequiredArgsConstructor
@Service
@Transactional
public class CreatorService {

    // CSV 반출 때 한 번에 읽어 쓰는 주문 수 — 묶음 하나의 행만 힙에 머문다.
    private static final int CSV_CHUNK_SIZE = 1_000;

    private final PerformanceRegisterService performanceRegisterService;
    private final PerformanceUpdateService performanceUpdateService;
    private final PerformancePort performancePort;
    private final MemberService memberService;
    private final TicketAccountService ticketAccountService;
    private final TicketDatePort ticketDatePort;
    private final OrderPort orderPort;
    private final InquiryService inquiryService;
    private final SettlementPort settlementPort;

    @RequireBusinessAuth
    public CreatorPerformanceDetailResponse register(PerformanceRegisterRequest request) {
        Member member = memberService.securityMemberRead();
        Long performanceId = performanceRegisterService.register(request, member);
        return fetchDetail(performanceId, null);
    }

    // v2(지역이 region)는 기존 PerformanceRegisterService를 그대로 재사용한다 — 요청을 v1 모양으로
    // 변환(region→area)만 하고, 공연 저장/검증 로직은 중복하지 않는다(api-versioning 스킬 참고).
    @RequireBusinessAuth
    public CreatorPerformanceDetailResponseV2 registerV2(PerformanceRegisterRequestV2 request) {
        Member member = memberService.securityMemberRead();
        Long performanceId = performanceRegisterService.register(toV1Request(request), member);
        return fetchDetailV2(performanceId);
    }

    private PerformanceRegisterRequest toV1Request(PerformanceRegisterRequestV2 v2) {
        return PerformanceRegisterRequest.builder()
                .title(v2.getTitle())
                .venueName(v2.getVenueName())
                .ticketOpenDate(v2.getTicketOpenDate())
                .genres(v2.getGenres())
                .area(v2.getRegion().toArea())
                .isOpenRun(v2.getIsOpenRun())
                .runTime(v2.getRunTime())
                .ageLimit(v2.getAgeLimit())
                .synopsis(v2.getSynopsis())
                .ticketLink(v2.getTicketLink())
                .amount(v2.getAmount())
                .posterImageUrl(v2.getPosterImageUrl())
                .detailImageUrls(v2.getDetailImageUrls())
                .crewInfos(v2.getCrewInfos())
                .enableDates(v2.getEnableDates())
                .ticketInfos(v2.getTicketInfos())
                .limitTime(v2.getLimitTime())
                .discounts(v2.getDiscounts())
                .inquiryContent(v2.getInquiryContent())
                .organizer(v2.getOrganizer())
                .precautions(v2.getPrecautions())
                .maxReservationPerPerson(v2.getMaxReservationPerPerson())
                .kopisSendEnabled(v2.getKopisSendEnabled())
                .prfOriginator(v2.getPrfOriginator())
                .singleSale(v2.getSingleSale())
                .awards(v2.getAwards())
                .build();
    }

    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    public CreatorPerformanceDetailResponse update(Long performanceId, PerformanceUpdateRequest request) {
        performanceUpdateService.update(performanceId, request);
        return fetchDetail(performanceId, null);
    }

    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    public CreatorPerformanceDetailResponseV2 updateV2(Long performanceId, PerformanceUpdateRequestV2 request) {
        performanceUpdateService.update(performanceId, request);
        return fetchDetailV2(performanceId);
    }
    // 이름과 달리 공연을 직접 삭제하지 않는다 — 관리자 검토용 문의(PERFORMANCE_CHECK)만 생성하고,
    // 실제 삭제는 그 문의를 관리자가 승인한 뒤 별도로 처리된다.
    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    public void deletePerformanceInfos(Long performanceId) {
        Performance performance = performancePort.findPerformanceById(performanceId);
        Member member = memberService.securityMemberRead();
        inquiryService.createWithWriter(
                member,
                InquiryType.PERFORMANCE_CHECK,
                performanceId,
                "[공연 삭제 요청] " + performance.getTitle(),
                String.format("공연 ID: %d\n공연명: %s\n요청자: %s (%s)",
                        performanceId, performance.getTitle(),
                        member.getNickName(), member.getEmail())
        );
    }

    public CreatorPerformanceResponse getMyPerformances(Long cursorId, CreatorPerformanceFilter filter,
                                                        GenreType genre, LocalDateTime startDate, LocalDateTime endDate) {
        return performancePort.getCreatorsPerformances(
                memberService.securityMemberRead().getId(), cursorId, filter, genre, startDate, endDate);
    }

    @Transactional(readOnly = true)
    public CreatorPerformanceResponse searchPerformancesByTitle(String title, Long cursorId) {
        return performancePort.searchByTitle(title, cursorId);
    }

    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(readOnly = true)
    public CreatorPerformanceDetailResponse getPerformanceDetail(Long performanceId, Long seasonId) {
        return fetchDetail(performanceId, seasonId);
    }

    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(readOnly = true)
    public CreatorPerformanceDetailResponseV2 getPerformanceDetailV2(Long performanceId) {
        return fetchDetailV2(performanceId);
    }

    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(readOnly = true)
    public ReservationSummaryDto getReservationSummary(Long performanceId, Long ticketDateId) {
        Performance performance = performancePort.findPerformanceById(performanceId);
        List<ReservationOrderAggDto> aggs = orderPort.getOrderAggsForSummary(performanceId, ticketDateId);
        return ReservationSummaryDto.from(performance.getTitle(), aggs);
    }

    /**
     * 회차 단위 예매자 CSV를 {@code openOutput}이 여는 스트림에 바로 쓴다.
     *
     * <p>예전에는 전체 행을 리스트로 받은 뒤 CSV 전체를 byte[] 하나로 만들어 돌려줬다 — 주문이 많은 공연에서는 결과 리스트와
     * CSV 사본이 함께 힙에 올라가고, 여러 창작자가 동시에 받으면 그만큼 겹쳤다. 지금은 주문 {@value #CSV_CHUNK_SIZE}건씩
     * 읽어 바로 쓰므로 힙 사용량이 묶음 크기에 묶인다.</p>
     *
     * <p>트랜잭션을 걸지 않는다(NOT_SUPPORTED) — 클래스 기본 트랜잭션 안에서 돌면 응답을 다 쓸 때까지 DB 커넥션 하나를
     * 붙잡는다(느린 클라이언트면 그 시간만큼). 밖에서 돌면 묶음 조회마다 커넥션을 잡았다 놓는다. 조회 전용이고 행은
     * 주문 id 순이라 묶음 사이에 주문이 바뀌어도 한 주문이 두 번 나오거나 빠지지 않는다(그 사이 생긴 주문은 빠진다).</p>
     *
     * <p>{@code openOutput}은 소유권 검증({@code @IsWriter})을 통과한 뒤에만 부른다 — 응답 헤더(파일 다운로드)를 그때
     * 정해야, 권한 오류가 CSV 파일이 아니라 일반 오류 응답으로 나간다. 스트림은 닫지 않는다(서블릿 컨테이너 몫).</p>
     */
    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void exportReservationsCsv(Long performanceId, Long ticketDateId, Supplier<OutputStream> openOutput) {
        writeReservationsCsv(openOutput, sink -> orderPort.forEachReservationChunkByTicketDate(
                performanceId, ticketDateId, CSV_CHUNK_SIZE, sink));
    }

    /**
     * 공연 단위 CSV 반출. fromDate/toDate가 모두 null이면 공연 전체 회차,
     * 아니면 그 회차(enableDate) 범위만 반출한다. 스트리밍·트랜잭션 방식은 회차 단위와 같다.
     */
    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void exportReservationsCsv(Long performanceId, LocalDateTime fromDate, LocalDateTime toDate,
                                      Supplier<OutputStream> openOutput) {
        writeReservationsCsv(openOutput, sink -> orderPort.forEachReservationChunkByPerformance(
                performanceId, fromDate, toDate, CSV_CHUNK_SIZE, sink));
    }

    private void writeReservationsCsv(Supplier<OutputStream> openOutput,
                                      Consumer<Consumer<List<CreatorReservationDto>>> fetchChunks) {
        Writer writer = new BufferedWriter(new OutputStreamWriter(openOutput.get(), StandardCharsets.UTF_8));
        try {
            ReservationCsvWriter.writeHeader(writer);
            int[] nextNo = {1};
            fetchChunks.accept(rows -> {
                try {
                    nextNo[0] = ReservationCsvWriter.writeRows(writer, rows, nextNo[0]);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            writer.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 창작자용 예매자 간략 리스트 — 공연의 회차(ticketDateId) 하나를 골라 그 회차에 누가 예매했는지 확인하고
     * (현장 티켓 지급 시) 수령 여부를 체크하는 용도. 커서(orderId) 기반 페이지네이션이며 첫 페이지는 0을 쓴다.
     */
    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(readOnly = true)
    public CreatorReservationListResponse getReservationList(Long performanceId, Long ticketDateId, Long cursorId,
                                                              Boolean ticketReceived) {
        return orderPort.getReservationRows(performanceId, ticketDateId, cursorId, ticketReceived);
    }

    /**
     * 창작자용 공연 전체 예매+취소 내역 — 회차로 좁히지 않고 해당 공연의 모든 회차에 걸친 SUCCESS/CANCEL
     * 내역을 반환한다. 커서(orderId) 기반 페이지네이션이며 첫 페이지는 0을 쓴다.
     */
    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(readOnly = true)
    public CreatorReservationListResponse getAllReservationHistory(Long performanceId, Long cursorId,
                                                                    Boolean ticketReceived) {
        return orderPort.getReservationRows(performanceId, null, cursorId, ticketReceived);
    }

    /**
     * 창작자의 전체 예매자 통합 목록. 위 {@link #getAllReservationHistory}
     * 와 달리 특정 공연 하나로 좁히지 않고, 로그인한 창작자가 등록한 모든 공연에 걸친 예매+취소
     * 내역을 한 목록으로 합쳐서 보여준다. performanceId를 선택적으로 넘기면 그중 하나로 좁혀볼 수도
     * 있다. 사용자 확인 결과 필드 확장(결제수단/D-day)·4가지 정렬 옵션·offset 기반 페이지네이션은
     * 원래 이 화면("이번에 추가된 전체 예매내역 조회")에 적용하는 것이었다 — 처음에
     * {@link #getAllReservationHistory}(공연별 화면)에 잘못 적용했다가 이 메서드로 옮겼다. 자세한
     * 이유는 {@link CreatorReservationHistoryResponse} 문서 참고.
     *
     * <p>단일 리소스 소유권 검증({@code @IsWriter})은 여기 필요 없다 — 조회 조건 자체가 항상
     * "로그인한 창작자 본인 소유 공연"으로 제한되고(performance.member.id = 내 id),
     * 만약 다른 창작자의 performanceId를 넘겨도 그 조건과 AND로 묶여 자연히 빈 목록이 반환될 뿐
     * 데이터가 노출되지 않는다.</p>
     */
    @Transactional(readOnly = true)
    public CreatorReservationHistoryResponse getAllReservationsForCreator(Long cursorId, Long performanceId,
                                                                           Boolean ticketReceived,
                                                                           ReservationHistorySortOption sort) {
        Long creatorId = memberService.securityMemberRead().getId();
        return orderPort.getReservationHistoryRowsForCreator(
                creatorId, performanceId, cursorId, ticketReceived, sort);
    }

    /**
     * 일괄 티켓 수령 처리. 기존엔 주문 수만큼 단건 API를 순차 호출해야 했고 중간에
     * 하나가 실패하면 일부만 처리된 채 알 수 없는 상태로 남았다 — 그 단건 API는 삭제하고 이 API
     * 하나로 통합했다(주문 1건만 처리하려면 orderIds에 1개만 담아 호출). 실제 상태 변경/방어로직은
     * {@link Order#markTicketReceived}에 있다(SUCCESS 상태만 허용, 실공연 당일만 허용, 한 번 true가
     * 되면 불가역). performanceId가 해당 주문의 실제 공연과 일치하는지 별도로 확인한다 —
     * {@code @IsWriter}는 본인 소유 공연인지만 검증할 뿐, 넘어온 orderId가 그 공연 소속인지까지는
     * 보장하지 않기 때문이다. 하나가 실패해도(이미 처리됨/취소된 주문/당일 아님 등) 나머지를 계속
     * 처리하고, 성공·실패 목록을 한 번에 반환한다 — 원자적 롤백 대신 "한 번의 호출로 전체 결과를
     * 확인 가능하게" 하는 쪽을 택했다.
     */
    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    public BulkTicketReceivedResponse markTicketReceivedBulk(Long performanceId, List<Long> orderIds) {
        List<Long> succeeded = new ArrayList<>();
        List<BulkTicketReceivedResponse.FailedItem> failed = new ArrayList<>();

        for (Long orderId : orderIds) {
            try {
                Order order = orderPort.findById(orderId)
                        .orElseThrow(() -> new TicketException("존재하지 않는 주문입니다."));
                if (!order.getPerformance().getId().equals(performanceId)) {
                    throw new TicketException("해당 공연의 주문이 아닙니다.");
                }
                order.markTicketReceived(LocalDateTime.now());
                succeeded.add(orderId);
            } catch (RuntimeException e) {
                failed.add(new BulkTicketReceivedResponse.FailedItem(orderId, e.getMessage()));
            }
        }

        return new BulkTicketReceivedResponse(succeeded, failed);
    }

    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(readOnly = true)
    public SettlementItemDto getSettlements(Long performanceId, Long ticketDateId) {
        ticketDatePort.findByIdAndPerformanceId(ticketDateId, performanceId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 회차입니다."));
        return settlementPort.getSettlementForRound(performanceId, ticketDateId);
    }

    /**
     * 창작자의 전체 정산 목록. 위 {@link #getSettlements}는 공연+회차 하나로 좁혀서
     * 조회하는데, 이 메서드는 로그인한 창작자가 등록한 모든 공연에 걸친 정산 내역을 한 목록으로
     * 합쳐서 보여준다. {@link #getAllReservationsForCreator}와 같은 이유로 {@code @IsWriter}가
     * 필요 없다 — 조회 조건 자체가 항상 creator id로 제한된다.
     */
    @Transactional(readOnly = true)
    public CreatorSettlementListResponse getSettlementListForCreator(Long cursorId, SettlementStatus status,
                                                                       Long performanceId) {
        Long creatorId = memberService.securityMemberRead().getId();
        return settlementPort.getListForCreator(creatorId, cursorId, status, performanceId);
    }

    // v1은 1.0.0 베이스라인 계약을 유지한다 — D-Day 구간 묶음(buildDdayBuckets)으로 응답한다.
    // 구간 없는 값별 카운트(#154)는 v2(getDashboardV2)에서만 적용된다(api-versioning 스킬 참고).
    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(readOnly = true)
    public CreatorDashboardResponse getDashboard(Long performanceId, Long seasonId) {
        Performance performance = performancePort.findPerformanceById(performanceId);

        // 통계는 고른 시즌(seasonId 없으면 대표 시즌)의 회차·주문만 집계한다. 시즌이 없는 공연은 공연 전체.
        LocalDateTime now = LocalDateTime.now();
        List<PerformanceSeason> seasons = ticketAccountService.findSeasons(performanceId);
        PerformanceSeason current = PerformanceSeasonService.resolveCurrent(seasons, now);
        PerformanceSeason selected = PerformanceSeasonService.select(seasons, seasonId, now);
        Long selectedSeasonId = selected == null ? null : selected.getId();

        //언제 예매를 했는가를 비교-->회차상관없이
        List<DailyBookingTrendDto> dailyTrend = orderPort.findDailyBookingTrend(performanceId, selectedSeasonId);

        //각 회차별 상영날짜를 기준으로 몇일전부터 예매를 했는가를의미.
        List<DdayBookingBucketDto> ddayDistribution = buildDdayBuckets(
                orderPort.countPaidOrdersByDday(performanceId, selectedSeasonId));

        List<SessionOccupancyDto> sessionOccupancy = orderPort.getSessionOccupancy(performanceId, selectedSeasonId);

        //동일지역 이면서 동일 한 장르를 가지는공연들의 평균 예매율과, 내 예매율을 보여줌
        //-->모든 회차의 예매수량/모든 회차의 용량  이렇게 계산됨. 내 예매율만 시즌 기준이다.
        BenchmarkDto benchmark = buildBenchmark(performance, performanceId, selectedSeasonId);

        return new CreatorDashboardResponse(dailyTrend, ddayDistribution, sessionOccupancy, benchmark,
                selectedSeasonId, SeasonTabDto.listOf(seasons, current, now));
    }

    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(readOnly = true)
    public CreatorDashboardResponseV2 getDashboardV2(Long performanceId) {
        Performance performance = performancePort.findPerformanceById(performanceId);

        List<DailyBookingTrendDto> dailyTrend = orderPort.findDailyBookingTrend(performanceId);

        //각 회차별 상영날짜를 기준으로 몇일전에 예매를 했는가를 D-Day 값 그대로 카운팅(구간 묶음 없음, client가 표시 담당).
        List<DdayBookingCountDto> ddayDistribution = buildDdayCounts(orderPort.countPaidOrdersByDday(performanceId));

        List<SessionOccupancyDto> sessionOccupancy = orderPort.getSessionOccupancy(performanceId);

        BenchmarkDto benchmark = buildBenchmark(performance, performanceId);

        return new CreatorDashboardResponseV2(dailyTrend, ddayDistribution, sessionOccupancy, benchmark);
    }

    private List<DdayBookingBucketDto> buildDdayBuckets(Map<Integer, Long> countsByDday) {
        long same = 0, one = 0, twoToSix = 0, sevenTo13 = 0, fourteenTo29 = 0, thirtyPlus = 0;
        for (Map.Entry<Integer, Long> e : countsByDday.entrySet()) {
            int d = e.getKey();
            long n = e.getValue();
            if (d < 0) continue;
            if (d == 0) same += n;
            else if (d == 1) one += n;
            else if (d <= 6) twoToSix += n;
            else if (d <= 13) sevenTo13 += n;
            else if (d <= 29) fourteenTo29 += n;
            else thirtyPlus += n;
        }
        List<DdayBookingBucketDto> result = new ArrayList<>();
        result.add(new DdayBookingBucketDto("D-30+", thirtyPlus));
        result.add(new DdayBookingBucketDto("D-14~29", fourteenTo29));
        result.add(new DdayBookingBucketDto("D-7~13", sevenTo13));
        result.add(new DdayBookingBucketDto("D-2~6", twoToSix));
        result.add(new DdayBookingBucketDto("D-1", one));
        result.add(new DdayBookingBucketDto("D-0(당일)", same));
        return result;
    }

    /**
     * {@code countPaidOrdersByDday}가 DB에서 센 D-Day별 주문 수를 구간 묶음 없이 그대로 내보낸다
     * (구간화·표시는 client 몫). 상영일 이후에 결제된 음수 차이는 D-Day로 볼 수 없어 제외하고,
     * 가장 이른 예매(D-Day가 큰 값)부터 D-0 순으로 정렬한다.
     */
    private List<DdayBookingCountDto> buildDdayCounts(Map<Integer, Long> countsByDday) {
        return countsByDday.entrySet().stream()
                .filter(e -> e.getKey() >= 0)
                .sorted(Map.Entry.<Integer, Long>comparingByKey().reversed())
                .map(e -> new DdayBookingCountDto(e.getKey(), e.getValue()))
                .toList();
    }

    // 시즌을 구분하지 않는 v2 대시보드용 — 내 예매율·비교군 모두 공연 전체 기준.
    private BenchmarkDto buildBenchmark(Performance performance, Long performanceId) {
        return buildBenchmark(performance, performanceId, null);
    }

    private BenchmarkDto buildBenchmark(Performance performance, Long performanceId, Long seasonId) {
        double myRate = seasonId == null
                ? orderPort.getOccupancyRate(performanceId)
                : orderPort.getOccupancyRate(performanceId, seasonId);

        List<GenreType> genreTypes = performance.getGenreAssociations().stream()
                .map(ga -> ga.getGenre().getGenreType())
                .toList();
        // 사용자 확인 결과 — Area는 KOPIS 원본 데이터 보존용이고, 이 벤치마크처럼 비교군을 묶는
        // 용도는 Region을 쓴다.
        Region region = performance.getRegion();

        if (region == null || genreTypes.isEmpty()) {
            return new BenchmarkDto(myRate, 0.0, genreTypes, region);
        }

        List<Long> peerIds = orderPort.getPeerPerformanceIds(genreTypes, region, performanceId);
        if (peerIds.isEmpty()) {
            return new BenchmarkDto(myRate, 0.0, genreTypes, region);
        }

        // 내 예매율이 선택 시즌 하나 기준이면, 비교군도 공연마다 대표 시즌 하나씩만 집계해 단위를 맞춘다.
        double avgRate = seasonId == null
                ? orderPort.getAvgOccupancyRate(peerIds)
                : orderPort.getAvgOccupancyRateBySeasons(ticketAccountService.findCurrentSeasonIds(peerIds));
        return new BenchmarkDto(myRate, avgRate, genreTypes, region);
    }

    // ticketAccount(좌석 수·티켓·할인)와 ticketDates는 seasonId로 고른 시즌 기준, ticketAccount.seasons에 전체 시즌.
    private CreatorPerformanceDetailResponse fetchDetail(Long performanceId, Long seasonId) {
        Performance performance = performancePort.findPerformanceById(performanceId);
        PerformanceDetail detail = PerformanceDetail.from(performance);
        // 위에서 읽은 공연을 그대로 넘겨 공연 조회 SQL이 한 번 더 나가지 않게 한다.
        TicketAccountResponse ticketAccount = ticketAccountService.getTicketAccount(performance, seasonId);
        List<TicketDateDto> ticketDates = ticketAccountService.getTicketDatesByPerformanceId(performanceId, null, seasonId);

        LocalDateTime lastScheduledTicketDate = null;
        if (Boolean.TRUE.equals(performance.getIsOpenRun())) {
            lastScheduledTicketDate = ticketDatePort
                    .findMaxUpcomingEnableDate(performanceId, LocalDateTime.now())
                    .orElse(null);
        }

        return CreatorPerformanceDetailResponse.of(
                performanceId, performance, detail, ticketAccount, ticketDates,
                performance.getCreateDate(), performance.getUpdateDate(),
                lastScheduledTicketDate);
    }

    private CreatorPerformanceDetailResponseV2 fetchDetailV2(Long performanceId) {
        Performance performance = performancePort.findPerformanceById(performanceId);
        PerformanceDetailV2 detail = PerformanceDetailV2.from(performance, List.of(), List.of(), false, false);
        TicketAccountResponse ticketAccount = ticketAccountService.getTicketAccount(performance);
        List<TicketDateDto> ticketDates = ticketAccountService.getTicketDatesByPerformanceId(performanceId);

        LocalDateTime lastScheduledTicketDate = null;
        if (Boolean.TRUE.equals(performance.getIsOpenRun())) {
            lastScheduledTicketDate = ticketDatePort
                    .findMaxUpcomingEnableDate(performanceId, LocalDateTime.now())
                    .orElse(null);
        }

        return CreatorPerformanceDetailResponseV2.of(
                performanceId, detail, ticketAccount, ticketDates,
                performance.getCreateDate(), performance.getUpdateDate(),
                lastScheduledTicketDate);
    }
}
