package com.yeogong.demo.settlement;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 정산 예정일(PortOne 이체 예정일) 계산.
 *
 * <p>{@link #calculateSettlementDate}는 정산 예정일 값을 계산한다 — 정산 대상 마지막 회차의
 * 종료일 다음 날부터 영업일(주말·노동절·공휴일 제외) 7일째로 잡는다. 예를 들어 마지막 회차가 금요일이면
 * 다음날(토요일)부터 세되, 토·일·노동절·공휴일은 건너뛰고 실제 7번째 영업일에 도달한 날짜를 반환한다.
 * 영업일 판정 자체는 {@link KoreanBusinessDayChecker}에 위임한다 — 공휴일 판정이 외부 API 호출을
 * 필요로 해서 순수 static 메서드로는 둘 수 없다.</p>
 */
@Component
@RequiredArgsConstructor
public class SettlementDateCalculator {

    public static final int SETTLEMENT_BUSINESS_DAYS = 7;

    private final KoreanBusinessDayChecker businessDayChecker;

    public LocalDate calculateSettlementDate(LocalDate lastRoundDate) {
        LocalDate cursor = lastRoundDate.plusDays(1);
        int businessDayCount = 0;
        while (true) {
            if (businessDayChecker.isBusinessDay(cursor)) {
                businessDayCount++;
                if (businessDayCount == SETTLEMENT_BUSINESS_DAYS) {
                    return cursor;
                }
            }
            cursor = cursor.plusDays(1);
        }
    }

    /**
     * 이니시스에 보낼 지급일자(dtPay). 정산 예정일이 아직 안 왔으면 그대로 쓰고, 이미 지났거나 오늘이면 내일
     * 이후 첫 영업일로 미룬다 — 차수구분을 "익일지급"으로 보내므로 과거·당일 날짜는 보낼 수 없다.
     */
    public LocalDate resolvePayDate(LocalDate settlementDate, LocalDate today) {
        if (settlementDate.isAfter(today)) {
            return settlementDate;
        }
        LocalDate cursor = today.plusDays(1);
        while (!businessDayChecker.isBusinessDay(cursor)) {
            cursor = cursor.plusDays(1);
        }
        return cursor;
    }
}
