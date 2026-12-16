package com.yeogong.demo.kopisrest.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.extern.jackson.Jacksonized;

/**
 * kopisrest {@code dailysumList}/{@code monthlysumList} 공통 {@code items[]} 1건 — 공연·회차
 * 단위의 예매/취소 건수·금액 집계. 두 전송 데이터가 동일한 item 스키마를 쓴다(rules.pdf [붙임 2]).
 */
@Getter
@Builder
@Jacksonized // ObjectMapper가 KopisSendService에서 payload를 다시 읽어들일 때 Lombok 빌더로 역직렬화한다
public class SummaryItem {
    private String mt10Id;
    private String mt10Nm;
    private String mt13Id;
    private String mt13Nm;
    private String prfDt;
    private String ntssDate;
    private String mt20Id;
    private String mt20Nm;
    private Long ntssViewingCo;
    private Long canclViewingCo;
    private Long ntssSmAmount;
    private Long canclSmAmount;
}
