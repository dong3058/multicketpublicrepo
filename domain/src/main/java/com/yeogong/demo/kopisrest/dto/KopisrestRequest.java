package com.yeogong.demo.kopisrest.dto;

import lombok.Builder;
import lombok.Getter;

import java.util.List;

/**
 * {@code ticketList}/{@code dailysumList} 공통 요청 封투(envelope) — {@code gubun}만 "01"/"02"로
 * 갈린다(kopisDev.pdf 3.1절). {@code monthlysumList}는 {@code ntssDate} 대신 {@code ntssMonth}를
 * 쓰는 별도 스키마라 {@link KopisrestMonthlyRequest}로 분리한다.
 */
@Getter
@Builder
public class KopisrestRequest<T> {
    private String accessKey;
    private int totCnt;
    private int fromCnt;
    private int toCnt;
    private String contextName;
    private String gubun;
    private String trnsmisBsnmCode;
    private String trnsmisBsnmNm;
    private String trnsmisDate;
    private String ntssDate;
    private List<T> items;
}
