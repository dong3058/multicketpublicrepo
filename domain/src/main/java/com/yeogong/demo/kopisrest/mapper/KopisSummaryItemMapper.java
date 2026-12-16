package com.yeogong.demo.kopisrest.mapper;

import com.yeogong.demo.kopisrest.dto.OrderAggregateRow;
import com.yeogong.demo.kopisrest.dto.SummaryItem;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * {@link OrderAggregateRow}(공연·회차 단위 집계) → kopisrest {@code dailysumList}/{@code
 * monthlysumList} 공통 item 매핑. 필드 정의는 rules.pdf(운영정책 [붙임 2]) 기준이다.
 *
 * <p>{@code mt10Id}/{@code mt13Id}는 {@link KopisTicketItemMapper}와 같은 자체 공연시설·공연장
 * 코드(공연장을 세분화하지 않아 동일 코드), {@code mt20Id}/{@code mt20Nm}은 공연코드/공연명으로
 * {@link KopisTicketItemMapper}의 {@code fcltyPerfCode}/{@code prfNm}과 같은 값이다.</p>
 */
@Component
public class KopisSummaryItemMapper {

    private static final DateTimeFormatter PRFDT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter YYYYMMDD_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    public SummaryItem toSummaryItem(OrderAggregateRow row, LocalDate targetDate) {
        String venueCode = row.venueName() != null ? "V" + Integer.toHexString(row.venueName().hashCode()) : "";
        return SummaryItem.builder()
                .mt10Id(venueCode)
                .mt10Nm(row.venueName() != null ? row.venueName() : "")
                .mt13Id(venueCode)
                .mt13Nm(row.venueName() != null ? row.venueName() : "")
                .prfDt(row.enableDate() != null ? row.enableDate().format(PRFDT_FMT) : "")
                .ntssDate(targetDate.format(YYYYMMDD_FMT))
                .mt20Id("P" + row.performanceId())
                .mt20Nm(row.performanceTitle() != null ? row.performanceTitle() : "")
                .ntssViewingCo(row.ntssViewingCo())
                .ntssSmAmount(row.ntssSmAmount())
                .canclViewingCo(row.canclViewingCo())
                .canclSmAmount(row.canclSmAmount())
                .build();
    }

    /** 운영정책 [붙임 1] 2절 — 결제데이터 0건인 날 dailysumList에 넣어 보내는 더미 1건(전부 0/placeholder). */
    public SummaryItem toDummyItem(LocalDate targetDate) {
        return SummaryItem.builder()
                .mt10Id("00").mt10Nm("00").mt13Id("00").mt13Nm("00")
                .prfDt("2099-12-31 00:00")
                .ntssDate(targetDate.format(YYYYMMDD_FMT))
                .mt20Id("00").mt20Nm("00")
                .ntssViewingCo(0L).canclViewingCo(0L)
                .ntssSmAmount(0L).canclSmAmount(0L)
                .build();
    }
}
