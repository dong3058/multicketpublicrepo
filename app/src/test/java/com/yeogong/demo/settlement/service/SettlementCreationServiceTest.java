package com.yeogong.demo.settlement.service;

import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.settlement.port.SettlementPort;
import com.yeogong.demo.performance.dto.PerformanceCreatorId;
import com.yeogong.demo.settlement.SettlementDateCalculator;
import com.yeogong.demo.settlement.dto.SettlementBulkInsertRow;
import com.yeogong.demo.settlement.dto.SettlementOrderAggDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SettlementCreationService — 정산 후보 → 벌크 INSERT 행 변환")
class SettlementCreationServiceTest {

    @Mock
    private PerformancePort performancePort;
    @Mock
    private SettlementPort settlementPort;
    @Mock
    private OrderPort orderPort;
    @Mock
    private TicketDatePort ticketDatePort;
    @Mock
    private SettlementDateCalculator settlementDateCalculator;

    @InjectMocks
    private SettlementCreationService settlementCreationService;

    private final LocalDateTime now = LocalDateTime.of(2026, 3, 5, 0, 0);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(settlementCreationService, "feeRate", new BigDecimal("6.5"));
        // 입력 날짜에 대한 결정적 함수로 스텁해, "회차 자기 날짜 기준" 계산 자체(SettlementDateCalculator의
        // 실제 영업일 로직이 아니라 어떤 날짜를 넘겼는지)를 검증할 수 있게 한다.
        lenient().when(settlementDateCalculator.calculateSettlementDate(any()))
                .thenAnswer(invocation -> invocation.getArgument(0, LocalDate.class).plusDays(15));
    }

    @Test
    @DisplayName("후보가 없으면 창작자 id 조회·벌크 INSERT를 전혀 호출하지 않고 빈 리스트를 반환한다")
    void noCandidates_returnsEmptyWithoutTouchingOtherRepositories() {
        List<Long> result = settlementCreationService.createSettlementsForCandidates(List.of());

        assertThat(result).isEmpty();
        verifyNoInteractions(performancePort, settlementPort);
    }

    @Test
    @DisplayName("정상 후보 → 창작자 id를 매핑하고 총 판매금액의 6.5% 수수료를 뺀 금액·회차일 기준 정산 예정일로 행을 만든다")
    void validCandidate_buildsRowWithComputedFinalAmountAndSettlementDate() {
        SettlementOrderAggDto candidate =
                new SettlementOrderAggDto(1L, 101L, now.minusDays(3), 20_000L, 5_000L);
        when(performancePort.findCreatorIdsByIdIn(List.of(1L)))
                .thenReturn(List.of(new PerformanceCreatorId(1L, 100L)));
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(999L));

        List<Long> result = settlementCreationService.createSettlementsForCandidates(List.of(candidate));

        assertThat(result).containsExactly(999L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SettlementBulkInsertRow>> captor = ArgumentCaptor.forClass(List.class);
        verify(settlementPort).bulkInsert(captor.capture());
        List<SettlementBulkInsertRow> rows = captor.getValue();
        assertThat(rows).hasSize(1);

        SettlementBulkInsertRow row = rows.get(0);
        assertThat(row.performanceId()).isEqualTo(1L);
        assertThat(row.creatorId()).isEqualTo(100L);
        assertThat(row.totalSuccessAmount()).isEqualTo(20_000L);
        assertThat(row.totalCancelAmount()).isEqualTo(5_000L);
        assertThat(row.feeRate()).isEqualByComparingTo("6.5");
        // 수수료 = 20_000 * 6.5% = 1_300 → 정산 금액 = 20_000 - 1_300 = 18_700
        assertThat(row.finalAmount()).isEqualTo(18_700L);
        assertThat(row.settlementAmount()).isEqualTo(18_700L);
        assertThat(row.settlementDate())
                .isEqualTo(candidate.getEnableDate().toLocalDate().plusDays(15));
    }

    @Test
    @DisplayName("수수료에 원 미만이 생기면 절사한다 — 10_001원 × 6.5% = 650.065원 → 수수료 650원, 정산 금액 9_351원")
    void feeWithFraction_isTruncated() {
        SettlementOrderAggDto candidate = new SettlementOrderAggDto(1L, 102L, now.minusDays(3), 10_001L, 0L);
        when(performancePort.findCreatorIdsByIdIn(List.of(1L)))
                .thenReturn(List.of(new PerformanceCreatorId(1L, 100L)));
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(1L));

        settlementCreationService.createSettlementsForCandidates(List.of(candidate));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SettlementBulkInsertRow>> captor = ArgumentCaptor.forClass(List.class);
        verify(settlementPort).bulkInsert(captor.capture());
        assertThat(captor.getValue().get(0).finalAmount()).isEqualTo(9_351L);
    }

    @Test
    @DisplayName("정산 예정일은 공연 종료일이 아니라 그 회차 자신의 날짜를 기준으로 계산한다")
    void settlementDate_isBasedOnRoundDateItself() {
        SettlementOrderAggDto candidate = new SettlementOrderAggDto(1L, 103L, now.minusDays(5), 10_000L, 0L);
        when(performancePort.findCreatorIdsByIdIn(List.of(1L)))
                .thenReturn(List.of(new PerformanceCreatorId(1L, 100L)));
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(1L));

        settlementCreationService.createSettlementsForCandidates(List.of(candidate));

        verify(settlementDateCalculator).calculateSettlementDate(candidate.getEnableDate().toLocalDate());
        verify(settlementDateCalculator, times(1)).calculateSettlementDate(any());
    }

    @Test
    @DisplayName("같은 공연의 여러 회차는 가장 늦은 회차로 묶지 않고 회차마다 자기 날짜 기준 정산 예정일을 갖는다")
    void multipleRoundsSamePerformance_eachRoundUsesItsOwnDate() {
        SettlementOrderAggDto earlier = new SettlementOrderAggDto(1L, 104L, now.minusDays(10), 10_000L, 0L);
        SettlementOrderAggDto latest = new SettlementOrderAggDto(1L, 105L, now.minusDays(2), 20_000L, 0L);
        when(performancePort.findCreatorIdsByIdIn(List.of(1L)))
                .thenReturn(List.of(new PerformanceCreatorId(1L, 100L)));
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(1L, 2L));

        settlementCreationService.createSettlementsForCandidates(List.of(earlier, latest));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SettlementBulkInsertRow>> captor = ArgumentCaptor.forClass(List.class);
        verify(settlementPort).bulkInsert(captor.capture());

        assertThat(captor.getValue()).hasSize(2);
        var settlementDateByRoundDate = captor.getValue().stream()
                .collect(java.util.stream.Collectors.toMap(row -> row.enableDate().toLocalDate(),
                        SettlementBulkInsertRow::settlementDate));
        assertThat(settlementDateByRoundDate.get(earlier.getEnableDate().toLocalDate()))
                .isEqualTo(earlier.getEnableDate().toLocalDate().plusDays(15));
        assertThat(settlementDateByRoundDate.get(latest.getEnableDate().toLocalDate()))
                .isEqualTo(latest.getEnableDate().toLocalDate().plusDays(15));
    }

    @Test
    @DisplayName("같은 날짜의 회차가 여러 개면(다른 공연이어도) 영업일 계산은 날짜당 한 번만 한다")
    void sameDayRounds_calculateSettlementDateOncePerDate() {
        LocalDateTime day = now.minusDays(4);
        SettlementOrderAggDto afternoon = new SettlementOrderAggDto(1L, 106L, day.withHour(14), 10_000L, 0L);
        SettlementOrderAggDto evening = new SettlementOrderAggDto(1L, 107L, day.withHour(19), 10_000L, 0L);
        SettlementOrderAggDto otherPerformance = new SettlementOrderAggDto(2L, 108L, day.withHour(20), 10_000L, 0L);
        when(performancePort.findCreatorIdsByIdIn(List.of(1L, 2L)))
                .thenReturn(List.of(new PerformanceCreatorId(1L, 100L), new PerformanceCreatorId(2L, 200L)));
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(1L, 2L, 3L));

        settlementCreationService.createSettlementsForCandidates(List.of(afternoon, evening, otherPerformance));

        verify(settlementDateCalculator, times(1)).calculateSettlementDate(day.toLocalDate());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SettlementBulkInsertRow>> captor = ArgumentCaptor.forClass(List.class);
        verify(settlementPort).bulkInsert(captor.capture());
        assertThat(captor.getValue())
                .hasSize(3)
                .allSatisfy(row -> assertThat(row.settlementDate()).isEqualTo(day.toLocalDate().plusDays(15)));
    }

    @Test
    @DisplayName("같은 공연·같은 일시의 회차 두 개는 하나로 합치지 않고 회차 id마다 행을 만들며, 행에 회차 id를 담는다")
    void sameDateRoundsSamePerformance_buildOneRowPerTicketDateId() {
        LocalDateTime roundAt = now.minusDays(3);
        SettlementOrderAggDto first = new SettlementOrderAggDto(1L, 201L, roundAt, 10_000L, 0L);
        SettlementOrderAggDto second = new SettlementOrderAggDto(1L, 202L, roundAt, 30_000L, 0L);
        when(performancePort.findCreatorIdsByIdIn(List.of(1L)))
                .thenReturn(List.of(new PerformanceCreatorId(1L, 100L)));
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(1L, 2L));

        settlementCreationService.createSettlementsForCandidates(List.of(first, second));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SettlementBulkInsertRow>> captor = ArgumentCaptor.forClass(List.class);
        verify(settlementPort).bulkInsert(captor.capture());
        assertThat(captor.getValue())
                .extracting(SettlementBulkInsertRow::ticketDateId, SettlementBulkInsertRow::totalSuccessAmount)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(201L, 10_000L),
                        org.assertj.core.groups.Tuple.tuple(202L, 30_000L));
    }

    // ── settleRounds — 회차 단위 정산(집계 → 벌크 INSERT → 정산 완료 표시) ──

    @Test
    @DisplayName("settleRounds: 회차 id가 비어 있으면 주문 집계·완료 표시 없이 0을 돌려준다")
    void settleRounds_emptyIds_doesNothing() {
        int created = settlementCreationService.settleRounds(List.of(), now);

        assertThat(created).isZero();
        verifyNoInteractions(orderPort, ticketDatePort, performancePort, settlementPort);
    }

    @Test
    @DisplayName("settleRounds: 청크 회차 id 전체로 주문을 한 번 집계해 정산 row를 만들고, 같은 회차를 기준 시각으로 정산 완료 표시한다")
    void settleRounds_aggregatesInsertsAndMarksSettled() {
        List<Long> ticketDateIds = List.of(11L, 12L, 13L);
        SettlementOrderAggDto c1 = new SettlementOrderAggDto(1L, 109L, now.minusDays(3), 10_000L, 0L);
        SettlementOrderAggDto c2 = new SettlementOrderAggDto(1L, 110L, now.minusDays(2), 20_000L, 1_000L);
        when(orderPort.getSettlementCandidatesForTicketDates(ticketDateIds)).thenReturn(List.of(c1, c2));
        when(performancePort.findCreatorIdsByIdIn(List.of(1L)))
                .thenReturn(List.of(new PerformanceCreatorId(1L, 100L)));
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(501L, 502L));

        int created = settlementCreationService.settleRounds(ticketDateIds, now);

        assertThat(created).isEqualTo(2);
        verify(orderPort, times(1)).getSettlementCandidatesForTicketDates(ticketDateIds);
        verify(ticketDatePort).markSettled(ticketDateIds, now);
        // 정산 row 생성 뒤에 완료 표시가 와야 한다(같은 청크 트랜잭션 안의 순서).
        var inOrder = org.mockito.Mockito.inOrder(settlementPort, ticketDatePort);
        inOrder.verify(settlementPort).bulkInsert(anyList());
        inOrder.verify(ticketDatePort).markSettled(ticketDateIds, now);
    }

    @Test
    @DisplayName("settleRounds: 판매가 없는 회차만 있으면 정산 row는 만들지 않지만 회차는 정산 완료로 표시한다")
    void settleRounds_noSales_stillMarksSettled() {
        List<Long> ticketDateIds = List.of(21L, 22L);
        when(orderPort.getSettlementCandidatesForTicketDates(ticketDateIds)).thenReturn(List.of());

        int created = settlementCreationService.settleRounds(ticketDateIds, now);

        assertThat(created).isZero();
        verifyNoInteractions(settlementPort, performancePort);
        verify(ticketDatePort).markSettled(ticketDateIds, now);
    }

    @Test
    @DisplayName("여러 회차가 같은 공연을 공유해도 창작자 id 조회는 distinct 공연 id로 한 번만 호출된다")
    void multipleCandidatesSamePerformance_looksUpCreatorIdsOnce() {
        SettlementOrderAggDto c1 = new SettlementOrderAggDto(1L, 111L, now.minusDays(3), 10_000L, 0L);
        SettlementOrderAggDto c2 = new SettlementOrderAggDto(1L, 112L, now.minusDays(2), 20_000L, 0L);
        when(performancePort.findCreatorIdsByIdIn(List.of(1L)))
                .thenReturn(List.of(new PerformanceCreatorId(1L, 100L)));
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(1L, 2L));

        settlementCreationService.createSettlementsForCandidates(List.of(c1, c2));

        verify(performancePort, times(1)).findCreatorIdsByIdIn(List.of(1L));
    }

    @Test
    @DisplayName("청크에 여러 공연이 섞여 있어도 distinct 공연 id 전체를 한 번에 묶어 조회하고, 공연별로 다른 정산 예정일을 계산한다")
    void multiplePerformancesInChunk_looksUpAllCreatorIdsAtOnceAndComputesPerPerformanceSettlementDate() {
        SettlementOrderAggDto c1 = new SettlementOrderAggDto(1L, 113L, now.minusDays(3), 10_000L, 0L);
        SettlementOrderAggDto c2 = new SettlementOrderAggDto(2L, 114L, now.minusDays(20), 20_000L, 0L);
        when(performancePort.findCreatorIdsByIdIn(List.of(1L, 2L)))
                .thenReturn(List.of(new PerformanceCreatorId(1L, 100L), new PerformanceCreatorId(2L, 200L)));
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(1L, 2L));

        List<Long> result = settlementCreationService.createSettlementsForCandidates(List.of(c1, c2));

        assertThat(result).containsExactly(1L, 2L);
        verify(performancePort, times(1)).findCreatorIdsByIdIn(List.of(1L, 2L));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SettlementBulkInsertRow>> captor = ArgumentCaptor.forClass(List.class);
        verify(settlementPort).bulkInsert(captor.capture());
        var rowByPerformanceId = captor.getValue().stream()
                .collect(java.util.stream.Collectors.toMap(SettlementBulkInsertRow::performanceId, r -> r));

        assertThat(rowByPerformanceId.get(1L).settlementDate())
                .isEqualTo(c1.getEnableDate().toLocalDate().plusDays(15));
        assertThat(rowByPerformanceId.get(2L).settlementDate())
                .isEqualTo(c2.getEnableDate().toLocalDate().plusDays(15));
        assertThat(rowByPerformanceId.get(1L).settlementDate())
                .isNotEqualTo(rowByPerformanceId.get(2L).settlementDate());
    }

    @Test
    @DisplayName("창작자 id 매핑에 없는(삭제된) 공연의 후보는 건너뛰고 나머지만 저장한다")
    void missingCreatorId_skipsThatCandidateOnly() {
        SettlementOrderAggDto validCandidate = new SettlementOrderAggDto(1L, 115L, now.minusDays(3), 10_000L, 0L);
        SettlementOrderAggDto orphanCandidate = new SettlementOrderAggDto(999L, 116L, now.minusDays(1), 5_000L, 0L);
        when(performancePort.findCreatorIdsByIdIn(List.of(1L, 999L)))
                .thenReturn(List.of(new PerformanceCreatorId(1L, 100L))); // 999L은 매핑에 없음
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(1L));

        settlementCreationService.createSettlementsForCandidates(List.of(validCandidate, orphanCandidate));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SettlementBulkInsertRow>> captor = ArgumentCaptor.forClass(List.class);
        verify(settlementPort).bulkInsert(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().get(0).performanceId()).isEqualTo(1L);
    }

    @Test
    @DisplayName("모든 후보의 창작자 id 매핑이 없으면 벌크 INSERT 자체를 호출하지 않는다")
    void allCandidatesMissingCreatorId_neverCallsBulkInsert() {
        SettlementOrderAggDto orphanCandidate = new SettlementOrderAggDto(999L, 117L, now.minusDays(1), 5_000L, 0L);
        when(performancePort.findCreatorIdsByIdIn(List.of(999L))).thenReturn(List.of());

        List<Long> result = settlementCreationService.createSettlementsForCandidates(List.of(orphanCandidate));

        assertThat(result).isEmpty();
        verifyNoInteractions(settlementPort);
    }
}
