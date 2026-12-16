package com.yeogong.demo.kopisrest.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.kopisrest.client.KopisrestApiException;
import com.yeogong.demo.kopisrest.client.KopisrestClient;
import com.yeogong.demo.kopisrest.config.KopisrestProperties;
import com.yeogong.demo.kopisrest.dto.KopisrestMonthlyRequest;
import com.yeogong.demo.kopisrest.dto.KopisrestRequest;
import com.yeogong.demo.kopisrest.dto.SummaryItem;
import com.yeogong.demo.kopisrest.dto.TicketListItem;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItemStatus;
import com.yeogong.demo.kopisrest.entity.KopisTransmissionLog;
import com.yeogong.demo.kopisrest.entity.KopisTransmissionStatus;
import com.yeogong.demo.kopisrest.mapper.KopisSummaryItemMapper;
import com.yeogong.demo.kopisrest.repository.KopisOutboundItemRepository;
import com.yeogong.demo.kopisrest.repository.KopisTransmissionLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Supplier;

/**
 * {@link KopisOutboundItem}로 스테이징된 데이터를 KOPIS로 순차·분할 전송한다 — 4-way 파티션으로
 * 병렬 채워진 스테이징 데이터를 {@code sortKey} 오름차순 최대 1000건씩 끊어 단일 스레드로 순서대로
 * POST한다(kopisDev.pdf: fromCnt/toCnt 분할전송 순서를 KOPIS가 검증하므로 병렬 전송 불가).
 *
 * <p>{@code send*Chunk} 메서드는 호출 한 번에 청크 하나만 보내고 남은 PENDING이 있는지 돌려준다. 전송 Step의
 * Tasklet이 남았으면 {@code RepeatStatus.CONTINUABLE}을 돌려줘 Spring Batch가 같은 Tasklet을 새 트랜잭션으로 다시
 * 부르므로, <b>트랜잭션 하나 = 청크 하나</b>다 — 전부 보낼 때까지 트랜잭션(=DB 커넥션) 하나를 붙잡고 있지 않고,
 * KOPIS 응답을 기다리는 동안 점유하는 범위도 POST 한 번으로 줄어든다. POST가 성공하면 그 청크의 SENT 표시와
 * 전송 이력이 그 청크 트랜잭션과 함께 커밋되므로, 뒤 청크가 실패해도 앞 청크 기록은 이미 남아 있다.</p>
 *
 * <p>재시작 시 {@link KopisOutboundItemStatus#SENT} 수를 다시 세어 {@code fromCnt} 기준점으로 삼고 PENDING만
 * 이어서 보낸다. KOPIS는 받았는데 SENT 커밋 전에 끊긴 청크는 다시 나가며, 그때 오는 1020/1012는
 * {@link KopisrestClient}가 멱등 성공으로 흡수한다.</p>
 *
 * <p>실패 이력({@link #recordFailure})만 {@code REQUIRES_NEW}로 독립 커밋한다 — 실패하면 예외를 다시 던져 청크
 * 트랜잭션이 롤백되는데, 같은 트랜잭션에 쓰면 실패 이력까지 함께 지워지기 때문이다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class KopisSendService {

    private static final int CHUNK_SIZE = 1000;
    /**
     * 0건 더미 행의 sortKey — 실제 행의 sortKey(TicketDate.id/Order.orderId)는 IDENTITY라 1부터
     * 시작하므로 0과 겹치지 않는다.
     */
    private static final long DUMMY_SORT_KEY = 0L;
    private static final DateTimeFormatter YYYYMMDD_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter YYYYMM_FMT = DateTimeFormatter.ofPattern("yyyyMM");

    private final KopisOutboundItemRepository kopisOutboundItemRepository;
    private final KopisTransmissionLogRepository kopisTransmissionLogRepository;
    private final KopisrestClient kopisrestClient;
    private final KopisrestProperties kopisrestProperties;
    private final KopisSummaryItemMapper kopisSummaryItemMapper;
    private final ObjectMapper objectMapper;

    // recordFailure를 REQUIRES_NEW로 독립 커밋시키기 위한 self-injection — 같은 빈 안에서
    // this.recordFailure(...)로 직접 호출하면 프록시를 우회해 REQUIRES_NEW가 적용되지 않는다
    // (SettlementTransferService의 self-invoke 패턴과 동일한 이유).
    @Lazy
    @Autowired
    private KopisSendService self;

    /** @return 이번 청크를 보낸 뒤에도 PENDING이 남았으면 true(Tasklet은 CONTINUABLE을 돌려준다) */
    public boolean sendTicketListChunk(LocalDate targetDate) {
        return sendNextChunk(KopisOutboundGubun.TICKET_LIST, targetDate, TicketListItem.class, true,
                (totCnt, fromCnt, toCnt, items) -> kopisrestClient.sendTicketList(
                        KopisrestRequest.<TicketListItem>builder()
                                .accessKey(kopisrestProperties.getAccessKey())
                                .totCnt(totCnt).fromCnt(fromCnt).toCnt(toCnt)
                                .contextName("일별결제")
                                .gubun(KopisOutboundGubun.TICKET_LIST.getCode())
                                .trnsmisBsnmCode(kopisrestProperties.getBsnmCode())
                                .trnsmisBsnmNm(kopisrestProperties.getBsnmName())
                                .trnsmisDate(LocalDate.now().format(YYYYMMDD_FMT))
                                .ntssDate(targetDate.format(YYYYMMDD_FMT))
                                .items(items)
                                .build()));
    }

    /** @return 이번 청크를 보낸 뒤에도 PENDING이 남았으면 true */
    public boolean sendDailySumListChunk(LocalDate targetDate) {
        ensureAtLeastDummy(KopisOutboundGubun.DAILY_SUM, targetDate);
        return sendNextChunk(KopisOutboundGubun.DAILY_SUM, targetDate, SummaryItem.class, true,
                (totCnt, fromCnt, toCnt, items) -> kopisrestClient.sendDailySumList(
                        KopisrestRequest.<SummaryItem>builder()
                                .accessKey(kopisrestProperties.getAccessKey())
                                .totCnt(totCnt).fromCnt(fromCnt).toCnt(toCnt)
                                .contextName("일별집계")
                                .gubun(KopisOutboundGubun.DAILY_SUM.getCode())
                                .trnsmisBsnmCode(kopisrestProperties.getBsnmCode())
                                .trnsmisBsnmNm(kopisrestProperties.getBsnmName())
                                .trnsmisDate(LocalDate.now().format(YYYYMMDD_FMT))
                                .ntssDate(targetDate.format(YYYYMMDD_FMT))
                                .items(items)
                                .build()));
    }

    /**
     * 월별 집계가 0건이면 일별과 같은 더미 1건(전부 0/placeholder)을 담되, 헤더는 0이 아니라 실제 담긴 건수대로
     * 1/1/1로 보낸다. 센터 안내("월별 집계의 경우 0건으로 보내주시면 됩니다")를 따르면서 KOPIS 개발 서버가 거절한 두
     * 형식을 피한 것이다 — 헤더 0 + 더미 1건은 1015(헤더와 데이터 건수 불일치), 헤더 0 + 빈 목록은 1002(items 필수)로
     * 거절됐다. 개발 서버에서 이 형식이 받아지는지 확인 중이다(TODO.md).
     *
     * <p>더미 행도 스테이징 테이블에 들어가 SENT로 표시되므로, 재실행 시 다시 보내지 않는 것은 일반 행과 같다.
     * 이전 버전이 0건 달에 남긴 더미 행(sortKey=0)도 같은 방식으로 보낸다.</p>
     *
     * @return 이번 청크를 보낸 뒤에도 PENDING이 남았으면 true
     */
    public boolean sendMonthlySumListChunk(LocalDate targetMonth) {
        KopisOutboundGubun gubun = KopisOutboundGubun.MONTHLY_SUM;
        ensureAtLeastDummy(gubun, targetMonth);
        return sendNextChunk(gubun, targetMonth, SummaryItem.class, false,
                (totCnt, fromCnt, toCnt, items) -> sendMonthly(targetMonth, totCnt, fromCnt, toCnt, items));
    }

    private String sendMonthly(LocalDate targetMonth, int totCnt, int fromCnt, int toCnt, List<SummaryItem> items) {
        return kopisrestClient.sendMonthlySumList(
                KopisrestMonthlyRequest.<SummaryItem>builder()
                        .accessKey(kopisrestProperties.getAccessKey())
                        .totCnt(totCnt).fromCnt(fromCnt).toCnt(toCnt)
                        .contextName("월별집계")
                        .gubun(KopisOutboundGubun.MONTHLY_SUM.getCode())
                        .trnsmisBsnmCode(kopisrestProperties.getBsnmCode())
                        .trnsmisBsnmNm(kopisrestProperties.getBsnmName())
                        .trnsmisDate(LocalDate.now().format(YYYYMMDD_FMT))
                        .ntssMonth(targetMonth.format(YYYYMM_FMT))
                        .items(items)
                        .build());
    }

    /**
     * PDF 3.6 — 결제데이터 0건인 날은 dailysumList를 totCnt=0 + 더미 1건으로 보낸다(월별도 더미 1건을 쓰되 헤더는 1/1/1 — {@link #sendMonthlySumListChunk}). 더미 행도
     * 스테이징 테이블에 들어가 건수에 잡히므로, 실제 헤더를 0으로 바꾸는 건 {@link #isDummyOnly}가
     * 담당한다. 청크마다 다시 불려도 이미 행이 있으면 아무것도 하지 않는다.
     */
    private void ensureAtLeastDummy(KopisOutboundGubun gubun, LocalDate targetDate) {
        long count = kopisOutboundItemRepository.countByGubunAndTargetDate(gubun, targetDate);
        if (count > 0) {
            return;
        }
        log.info("[KopisSend] {} {} 집계 대상 0건 — 더미 1건으로 전송합니다.", gubun, targetDate);
        SummaryItem dummy = kopisSummaryItemMapper.toDummyItem(targetDate);
        kopisOutboundItemRepository.save(
                KopisOutboundItem.builder()
                        .gubun(gubun)
                        .targetDate(targetDate)
                        .sortKey(DUMMY_SORT_KEY)
                        .payload(serialize(dummy))
                        .build());
    }

    /**
     * 스테이징된 행이 더미 1건뿐인지 — 이 경우 헤더는 PDF 3.6대로 totCnt/fromCnt/toCnt를 모두 0으로
     * 보낸다(더미 행을 그대로 세면 1/1/1이 되어 KOPIS 건수 검증에 걸린다).
     */
    private boolean isDummyOnly(KopisOutboundGubun gubun, LocalDate targetDate, long totalCnt) {
        return totalCnt == 1
                && kopisOutboundItemRepository.existsByGubunAndTargetDateAndSortKey(gubun, targetDate, DUMMY_SORT_KEY);
    }

    @FunctionalInterface
    private interface EnvelopeSender<T> {
        String send(int totCnt, int fromCnt, int toCnt, List<T> items);
    }

    /**
     * 다음 청크 하나(PENDING sortKey 오름차순 최대 {@value #CHUNK_SIZE}건)를 보낸다. 헤더 건수는 매번 DB에서 다시
     * 세므로(전체 행 수, SENT 수) 재시작이든 다음 회차든 fromCnt/toCnt가 이어서 매겨진다.
     *
     * @param zeroHeaderForDummy 더미 1건만 있을 때 헤더를 0/0/0으로 바꿀지 — 일별은 true(PDF 3.6), 월별은 false
     * @return 이번 청크를 보낸 뒤에도 PENDING이 남았으면 true
     */
    private <T> boolean sendNextChunk(KopisOutboundGubun gubun, LocalDate targetDate, Class<T> itemType,
                                      boolean zeroHeaderForDummy, EnvelopeSender<T> sender) {
        long totalCnt = kopisOutboundItemRepository.countByGubunAndTargetDate(gubun, targetDate);
        if (totalCnt == 0) {
            log.info("[KopisSend] {} {} 전송 대상 0건 — 호출 생략.", gubun, targetDate);
            return false;
        }

        long sentSoFar = kopisOutboundItemRepository.countByGubunAndTargetDateAndStatus(
                gubun, targetDate, KopisOutboundItemStatus.SENT);
        if (sentSoFar >= totalCnt) {
            return false;
        }

        List<KopisOutboundItem> chunk = kopisOutboundItemRepository.findByGubunAndTargetDateAndStatusOrderBySortKeyAsc(
                gubun, targetDate, KopisOutboundItemStatus.PENDING, PageRequest.of(0, CHUNK_SIZE));
        if (chunk.isEmpty()) {
            log.warn("[KopisSend] {} {} sentSoFar={} totalCnt={}인데 PENDING 항목이 없습니다 — 중단.",
                    gubun, targetDate, sentSoFar, totalCnt);
            return false;
        }

        boolean dummyOnly = zeroHeaderForDummy && isDummyOnly(gubun, targetDate, totalCnt);
        int totCnt = dummyOnly ? 0 : (int) totalCnt;
        int fromCnt = dummyOnly ? 0 : (int) sentSoFar + 1;
        int toCnt = dummyOnly ? 0 : (int) sentSoFar + chunk.size();
        List<T> items = chunk.stream().map(i -> deserialize(i.getPayload(), itemType)).toList();

        sendChunk(gubun, targetDate, chunk, fromCnt, toCnt, () -> sender.send(totCnt, fromCnt, toCnt, items));

        return sentSoFar + chunk.size() < totalCnt;
    }

    /**
     * POST 후 결과를 기록한다. 성공 기록(SENT 표시 + 이력)은 호출한 청크 트랜잭션에 그대로 쓴다 — 이 트랜잭션은
     * 청크 하나만 담으므로 커밋되면 곧바로 확정된다. 실패는 {@link #recordFailure}로 독립 커밋한 뒤 예외를 다시
     * 던져 청크 트랜잭션을 롤백하고 Step을 실패시킨다.
     */
    private void sendChunk(KopisOutboundGubun gubun, LocalDate targetDate, List<KopisOutboundItem> chunk,
                           int fromCnt, int toCnt, Supplier<String> doSend) {
        LocalDateTime attemptAt = LocalDateTime.now();
        String statusCode;
        try {
            statusCode = doSend.get();
        } catch (KopisrestApiException e) {
            self.recordFailure(gubun, targetDate, fromCnt, toCnt, e.getMessage(), attemptAt);
            throw e;
        }

        chunk.forEach(KopisOutboundItem::markSent);
        kopisOutboundItemRepository.saveAll(chunk);
        kopisTransmissionLogRepository.save(KopisTransmissionLog.builder()
                .gubun(gubun).targetDate(targetDate).fromCnt(fromCnt).toCnt(toCnt)
                .status(KopisTransmissionStatus.SUCCESS)
                .statusCode(statusCode) // 0000 또는 멱등 흡수한 1020/1012(KopisrestClient)
                .attemptAt(attemptAt)
                .build());
        log.info("[KopisSend] {} {} 청크 전송 완료 — {}~{} ({})", gubun, targetDate, fromCnt, toCnt, statusCode);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(KopisOutboundGubun gubun, LocalDate targetDate, int fromCnt, int toCnt,
                               String statusMsg, LocalDateTime attemptAt) {
        kopisTransmissionLogRepository.save(KopisTransmissionLog.builder()
                .gubun(gubun).targetDate(targetDate).fromCnt(fromCnt).toCnt(toCnt)
                .status(KopisTransmissionStatus.FAIL)
                .statusMsg(statusMsg)
                .attemptAt(attemptAt)
                .build());
    }

    private String serialize(SummaryItem item) {
        try {
            return objectMapper.writeValueAsString(item);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("[KopisOutbound] 더미 항목 직렬화 실패", e);
        }
    }

    private <T> T deserialize(String payload, Class<T> type) {
        try {
            return objectMapper.readValue(payload, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("[KopisOutbound] 전송 항목 역직렬화 실패", e);
        }
    }
}
