package com.yeogong.demo.settlement.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.settlement.dto.SettlementBulkInsertRow;
import com.yeogong.demo.settlement.exception.SettlementValidationException;
import com.yeogong.demo.settlement.port.SettlementPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

/**
 * <b>연동 테스트 전용(임시)</b> — 인증 없는 정산 연동 테스트 경로({@code SettlementTransferTestController})가 지급요청할 정산을
 * 그 자리에서 1건 만든다. 정산 배치를 기다리거나 실제 판매 데이터를 만들 필요 없이 지급요청 흐름만 확인하기 위해서다.
 * 연동 테스트가 끝나면 테스트 경로와 함께 지운다.
 *
 * <p>정산 row는 배치와 같은 {@code SettlementPort.bulkInsert}로 넣는다(PENDING). 공연은 그 창작자의 가장 최근 공연(id 최댓값)에
 * 붙인다. 실제 회차가 없으므로 회차 id는 실제 회차와 겹치지 않는 음수(호출 시각 기반)로, 회차 일시는 호출 시각으로 채워
 * (공연, 회차 id) 유니크 제약에 걸리지 않는다. 금액은 수수료 없이 요청 금액 그대로 지급
 * 대상이며(총 판매금액 = 정산 금액, 수수료율 0), 정산예정일은 오늘이라 실제 지급일자는 내일 이후 첫 영업일로 보정된다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SettlementTestSupportService {

    /** 테스트 정산 금액 상한(원) — 인증 없는 경로에서 실제 지급요청이 나가므로 크게 잡지 않는다. */
    public static final long MAX_TEST_AMOUNT = 100_000L;

    private final PerformancePort performancePort;
    private final SettlementPort settlementPort;

    /** 창작자의 테스트 정산을 PENDING으로 1건 만들고 id를 돌려준다. */
    @Transactional
    public Long createSettlementForTest(Long creatorId, long amount) {
        if (amount < 1 || amount > MAX_TEST_AMOUNT) {
            throw new SettlementValidationException("테스트 정산 금액은 1원 이상 " + MAX_TEST_AMOUNT + "원 이하여야 합니다: " + amount);
        }
        Long performanceId = performancePort.findIdsByMemberId(creatorId).stream()
                .max(Comparator.naturalOrder())
                .orElseThrow(() -> new SettlementValidationException(
                        "회원 " + creatorId + "번에게 공연이 없어 테스트 정산을 만들 수 없습니다."));

        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        long syntheticTicketDateId = -now.toInstant(ZoneOffset.UTC).toEpochMilli();
        Long settlementId = settlementPort.bulkInsert(List.of(new SettlementBulkInsertRow(
                performanceId, syntheticTicketDateId, now, creatorId, amount, now.toLocalDate(),
                amount, 0L, BigDecimal.ZERO, amount))).get(0);
        log.warn("[SettlementTestSupport] 연동 테스트 정산 생성 — settlementId={}, creatorId={}, performanceId={}, amount={}",
                settlementId, creatorId, performanceId, amount);
        return settlementId;
    }
}
