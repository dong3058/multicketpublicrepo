package com.yeogong.demo.kopisrest.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.kopisrest.client.KopisrestApiException;
import com.yeogong.demo.kopisrest.client.KopisrestClient;
import com.yeogong.demo.kopisrest.config.KopisrestProperties;
import com.yeogong.demo.kopisrest.dto.KopisrestMonthlyRequest;
import com.yeogong.demo.kopisrest.dto.KopisrestRequest;
import com.yeogong.demo.kopisrest.dto.SummaryItem;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItemStatus;
import com.yeogong.demo.kopisrest.entity.KopisTransmissionLog;
import com.yeogong.demo.kopisrest.entity.KopisTransmissionStatus;
import com.yeogong.demo.kopisrest.mapper.KopisSummaryItemMapper;
import com.yeogong.demo.kopisrest.repository.KopisOutboundItemRepository;
import com.yeogong.demo.kopisrest.repository.KopisTransmissionLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("KopisSendService — 청크 단위 전송·0건 처리·실패 기록")
class KopisSendServiceTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 3, 10);

    @Mock
    private KopisOutboundItemRepository kopisOutboundItemRepository;
    @Mock
    private KopisTransmissionLogRepository kopisTransmissionLogRepository;
    @Mock
    private KopisrestClient kopisrestClient;
    @Mock
    private KopisrestProperties kopisrestProperties;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final KopisSummaryItemMapper kopisSummaryItemMapper = new KopisSummaryItemMapper();

    private KopisSendService kopisSendService;
    private KopisSendService self;

    @BeforeEach
    void setUp() {
        kopisSendService = new KopisSendService(kopisOutboundItemRepository, kopisTransmissionLogRepository,
                kopisrestClient, kopisrestProperties, kopisSummaryItemMapper, objectMapper);
        // 실패 기록(REQUIRES_NEW)은 프록시(self)를 거친다 — 여기선 호출 여부만 확인하도록 mock으로 대체한다.
        self = mock(KopisSendService.class);
        ReflectionTestUtils.setField(kopisSendService, "self", self);
    }

    @Test
    @DisplayName("dailysumList 0건 — 더미 1건을 담되 totCnt/fromCnt/toCnt는 모두 0으로 보내고, 같은 트랜잭션에서 SENT로 기록한다")
    void sendDailySumListChunk_noAggregates_sendsZeroHeaderWithDummy() throws Exception {
        KopisOutboundItem dummy = stagedDummy(KopisOutboundGubun.DAILY_SUM, TARGET_DATE);
        when(kopisOutboundItemRepository.countByGubunAndTargetDate(KopisOutboundGubun.DAILY_SUM, TARGET_DATE))
                .thenReturn(0L, 1L);
        when(kopisOutboundItemRepository.existsByGubunAndTargetDateAndSortKey(KopisOutboundGubun.DAILY_SUM, TARGET_DATE, 0L))
                .thenReturn(true);
        when(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.DAILY_SUM, TARGET_DATE, KopisOutboundItemStatus.SENT)).thenReturn(0L);
        when(kopisOutboundItemRepository.findByGubunAndTargetDateAndStatusOrderBySortKeyAsc(
                eq(KopisOutboundGubun.DAILY_SUM), eq(TARGET_DATE), eq(KopisOutboundItemStatus.PENDING), any(Pageable.class)))
                .thenReturn(List.of(dummy));
        when(kopisrestClient.sendDailySumList(any())).thenReturn("0000");

        boolean remaining = kopisSendService.sendDailySumListChunk(TARGET_DATE);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<KopisrestRequest<?>> captor = ArgumentCaptor.forClass(KopisrestRequest.class);
        verify(kopisrestClient).sendDailySumList(captor.capture());
        KopisrestRequest<?> request = captor.getValue();
        assertThat(request.getTotCnt()).isZero();
        assertThat(request.getFromCnt()).isZero();
        assertThat(request.getToCnt()).isZero();
        assertThat(request.getItems()).hasSize(1);
        assertThat(remaining).isFalse();
        assertThat(dummy.getStatus()).isEqualTo(KopisOutboundItemStatus.SENT);
        verify(self, never()).recordFailure(any(), any(), anyInt(), anyInt(), anyString(), any());
    }

    @Test
    @DisplayName("1500건 — 호출 한 번에 1000건만 보내고 남았다고 알리며, 다음 호출은 1001~1500을 이어서 보낸다")
    void sendTicketListChunk_sendsOneChunkPerCall() {
        List<KopisOutboundItem> first = stagedTicketItems(1, 1000);
        List<KopisOutboundItem> second = stagedTicketItems(1001, 1500);
        when(kopisOutboundItemRepository.countByGubunAndTargetDate(KopisOutboundGubun.TICKET_LIST, TARGET_DATE))
                .thenReturn(1500L);
        when(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.TICKET_LIST, TARGET_DATE, KopisOutboundItemStatus.SENT)).thenReturn(0L, 1000L);
        when(kopisOutboundItemRepository.findByGubunAndTargetDateAndStatusOrderBySortKeyAsc(
                eq(KopisOutboundGubun.TICKET_LIST), eq(TARGET_DATE), eq(KopisOutboundItemStatus.PENDING), any(Pageable.class)))
                .thenReturn(first, second);
        when(kopisrestClient.sendTicketList(any())).thenReturn("0000");

        boolean afterFirst = kopisSendService.sendTicketListChunk(TARGET_DATE);
        boolean afterSecond = kopisSendService.sendTicketListChunk(TARGET_DATE);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<KopisrestRequest<?>> captor = ArgumentCaptor.forClass(KopisrestRequest.class);
        verify(kopisrestClient, org.mockito.Mockito.times(2)).sendTicketList(captor.capture());
        KopisrestRequest<?> firstRequest = captor.getAllValues().get(0);
        KopisrestRequest<?> secondRequest = captor.getAllValues().get(1);
        assertThat(afterFirst).isTrue();
        assertThat(firstRequest.getTotCnt()).isEqualTo(1500);
        assertThat(firstRequest.getFromCnt()).isEqualTo(1);
        assertThat(firstRequest.getToCnt()).isEqualTo(1000);
        assertThat(afterSecond).isFalse();
        assertThat(secondRequest.getFromCnt()).isEqualTo(1001);
        assertThat(secondRequest.getToCnt()).isEqualTo(1500);
        assertThat(first).allMatch(item -> item.getStatus() == KopisOutboundItemStatus.SENT);
        assertThat(second).allMatch(item -> item.getStatus() == KopisOutboundItemStatus.SENT);
    }

    @Test
    @DisplayName("성공 기록은 KOPIS가 실제로 준 응답 코드(멱등 흡수한 1012 포함)로 남긴다")
    void sendTicketListChunk_recordsActualStatusCode() {
        List<KopisOutboundItem> chunk = stagedTicketItems(1, 3);
        when(kopisOutboundItemRepository.countByGubunAndTargetDate(KopisOutboundGubun.TICKET_LIST, TARGET_DATE))
                .thenReturn(3L);
        when(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.TICKET_LIST, TARGET_DATE, KopisOutboundItemStatus.SENT)).thenReturn(0L);
        when(kopisOutboundItemRepository.findByGubunAndTargetDateAndStatusOrderBySortKeyAsc(
                eq(KopisOutboundGubun.TICKET_LIST), eq(TARGET_DATE), eq(KopisOutboundItemStatus.PENDING), any(Pageable.class)))
                .thenReturn(chunk);
        when(kopisrestClient.sendTicketList(any())).thenReturn("1012");

        kopisSendService.sendTicketListChunk(TARGET_DATE);

        ArgumentCaptor<KopisTransmissionLog> logCaptor = ArgumentCaptor.forClass(KopisTransmissionLog.class);
        verify(kopisTransmissionLogRepository).save(logCaptor.capture());
        assertThat(logCaptor.getValue().getStatus()).isEqualTo(KopisTransmissionStatus.SUCCESS);
        assertThat(logCaptor.getValue().getStatusCode()).isEqualTo("1012");
    }

    @Test
    @DisplayName("전송 실패 — 실패 이력은 별도 트랜잭션(recordFailure)으로 남기고 예외를 다시 던지며, 항목은 SENT로 바꾸지 않는다")
    void sendTicketListChunk_failure_recordsFailureAndRethrows() {
        List<KopisOutboundItem> chunk = stagedTicketItems(1, 3);
        when(kopisOutboundItemRepository.countByGubunAndTargetDate(KopisOutboundGubun.TICKET_LIST, TARGET_DATE))
                .thenReturn(3L);
        when(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.TICKET_LIST, TARGET_DATE, KopisOutboundItemStatus.SENT)).thenReturn(0L);
        when(kopisOutboundItemRepository.findByGubunAndTargetDateAndStatusOrderBySortKeyAsc(
                eq(KopisOutboundGubun.TICKET_LIST), eq(TARGET_DATE), eq(KopisOutboundItemStatus.PENDING), any(Pageable.class)))
                .thenReturn(chunk);
        KopisrestApiException failure = new KopisrestApiException("statusCode=1002");
        when(kopisrestClient.sendTicketList(any())).thenThrow(failure);

        assertThatThrownBy(() -> kopisSendService.sendTicketListChunk(TARGET_DATE)).isSameAs(failure);

        verify(self).recordFailure(eq(KopisOutboundGubun.TICKET_LIST), eq(TARGET_DATE), eq(1), eq(3),
                eq("statusCode=1002"), any());
        verify(kopisTransmissionLogRepository, never()).save(any());
        assertThat(chunk).allMatch(item -> item.getStatus() == KopisOutboundItemStatus.PENDING);
    }

    @Test
    @DisplayName("이미 전부 SENT면 보내지 않고 끝났다고 알린다(재시작·재실행 시)")
    void sendTicketListChunk_allSent_returnsFalseWithoutSending() {
        when(kopisOutboundItemRepository.countByGubunAndTargetDate(KopisOutboundGubun.TICKET_LIST, TARGET_DATE))
                .thenReturn(3L);
        when(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.TICKET_LIST, TARGET_DATE, KopisOutboundItemStatus.SENT)).thenReturn(3L);

        assertThat(kopisSendService.sendTicketListChunk(TARGET_DATE)).isFalse();

        verify(kopisrestClient, never()).sendTicketList(any());
    }

    @Test
    @DisplayName("monthlysumList 0건 — 더미 1건을 담고 헤더는 실제 건수대로 1/1/1로 보낸다(0 헤더는 1015, 빈 목록은 1002)")
    void sendMonthlySumListChunk_noAggregates_sendsDummyWithOneHeader() throws Exception {
        LocalDate targetMonth = LocalDate.of(2026, 9, 1);
        KopisOutboundItem dummy = stagedDummy(KopisOutboundGubun.MONTHLY_SUM, targetMonth);
        when(kopisOutboundItemRepository.countByGubunAndTargetDate(KopisOutboundGubun.MONTHLY_SUM, targetMonth))
                .thenReturn(0L, 1L);
        when(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.MONTHLY_SUM, targetMonth, KopisOutboundItemStatus.SENT)).thenReturn(0L);
        when(kopisOutboundItemRepository.findByGubunAndTargetDateAndStatusOrderBySortKeyAsc(
                eq(KopisOutboundGubun.MONTHLY_SUM), eq(targetMonth), eq(KopisOutboundItemStatus.PENDING), any(Pageable.class)))
                .thenReturn(List.of(dummy));
        when(kopisrestClient.sendMonthlySumList(any())).thenReturn("0000");

        assertThat(kopisSendService.sendMonthlySumListChunk(targetMonth)).isFalse();

        verify(kopisOutboundItemRepository).save(any(KopisOutboundItem.class));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<KopisrestMonthlyRequest<?>> captor = ArgumentCaptor.forClass(KopisrestMonthlyRequest.class);
        verify(kopisrestClient).sendMonthlySumList(captor.capture());
        KopisrestMonthlyRequest<?> request = captor.getValue();
        assertThat(request.getTotCnt()).isEqualTo(1);
        assertThat(request.getFromCnt()).isEqualTo(1);
        assertThat(request.getToCnt()).isEqualTo(1);
        assertThat(request.getItems()).hasSize(1);
        assertThat(dummy.getStatus()).isEqualTo(KopisOutboundItemStatus.SENT);
    }

    @Test
    @DisplayName("monthlysumList 0건 — 더미가 이미 SENT면(재실행) 다시 보내지 않는다")
    void sendMonthlySumListChunk_dummyAlreadySent_skips() {
        LocalDate targetMonth = LocalDate.of(2026, 9, 1);
        when(kopisOutboundItemRepository.countByGubunAndTargetDate(KopisOutboundGubun.MONTHLY_SUM, targetMonth))
                .thenReturn(1L);
        when(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.MONTHLY_SUM, targetMonth, KopisOutboundItemStatus.SENT)).thenReturn(1L);

        assertThat(kopisSendService.sendMonthlySumListChunk(targetMonth)).isFalse();

        verify(kopisOutboundItemRepository, never()).save(any());
        verify(kopisrestClient, never()).sendMonthlySumList(any());
    }

    @Test
    @DisplayName("실제 집계 1건 — 더미가 아니면 기존대로 totCnt=1, fromCnt=1, toCnt=1로 보낸다")
    void sendDailySumListChunk_singleRealAggregate_sendsNormalHeader() throws Exception {
        KopisOutboundItem real = KopisOutboundItem.builder()
                .gubun(KopisOutboundGubun.DAILY_SUM).targetDate(TARGET_DATE).sortKey(15L)
                .payload(objectMapper.writeValueAsString(kopisSummaryItemMapper.toDummyItem(TARGET_DATE)))
                .build();
        ReflectionTestUtils.setField(real, "id", 2L);
        when(kopisOutboundItemRepository.countByGubunAndTargetDate(KopisOutboundGubun.DAILY_SUM, TARGET_DATE))
                .thenReturn(1L);
        when(kopisOutboundItemRepository.existsByGubunAndTargetDateAndSortKey(KopisOutboundGubun.DAILY_SUM, TARGET_DATE, 0L))
                .thenReturn(false);
        when(kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                KopisOutboundGubun.DAILY_SUM, TARGET_DATE, KopisOutboundItemStatus.SENT)).thenReturn(0L);
        when(kopisOutboundItemRepository.findByGubunAndTargetDateAndStatusOrderBySortKeyAsc(
                eq(KopisOutboundGubun.DAILY_SUM), eq(TARGET_DATE), eq(KopisOutboundItemStatus.PENDING), any(Pageable.class)))
                .thenReturn(List.of(real));
        when(kopisrestClient.sendDailySumList(any())).thenReturn("0000");

        kopisSendService.sendDailySumListChunk(TARGET_DATE);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<KopisrestRequest<?>> captor = ArgumentCaptor.forClass(KopisrestRequest.class);
        verify(kopisrestClient).sendDailySumList(captor.capture());
        KopisrestRequest<?> request = captor.getValue();
        assertThat(request.getTotCnt()).isEqualTo(1);
        assertThat(request.getFromCnt()).isEqualTo(1);
        assertThat(request.getToCnt()).isEqualTo(1);
    }

    private KopisOutboundItem stagedDummy(KopisOutboundGubun gubun, LocalDate targetDate) throws Exception {
        SummaryItem dummyItem = kopisSummaryItemMapper.toDummyItem(targetDate);
        KopisOutboundItem dummy = KopisOutboundItem.builder()
                .gubun(gubun).targetDate(targetDate).sortKey(0L)
                .payload(objectMapper.writeValueAsString(dummyItem))
                .build();
        ReflectionTestUtils.setField(dummy, "id", 1L);
        return dummy;
    }

    private List<KopisOutboundItem> stagedTicketItems(long fromSortKey, long toSortKey) {
        return LongStream.rangeClosed(fromSortKey, toSortKey)
                .mapToObj(sortKey -> {
                    KopisOutboundItem item = KopisOutboundItem.builder()
                            .gubun(KopisOutboundGubun.TICKET_LIST).targetDate(TARGET_DATE).sortKey(sortKey)
                            .ticketInnb(sortKey + "-1").eventType("1").payload("{}")
                            .build();
                    ReflectionTestUtils.setField(item, "id", sortKey);
                    return item;
                })
                .toList();
    }
}
