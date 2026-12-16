package com.yeogong.demo.kopisrest.dto;

import lombok.Builder;
import lombok.Getter;

import java.util.List;

/** {@code monthlysumList} 요청 envelope — {@code ntssDate}(8자리) 대신 {@code ntssMonth}(6자리)를 쓴다. */
@Getter
@Builder
public class KopisrestMonthlyRequest<T> {
    private String accessKey;
    private int totCnt;
    private int fromCnt;
    private int toCnt;
    private String contextName;
    private String gubun;
    private String trnsmisBsnmCode;
    private String trnsmisBsnmNm;
    private String trnsmisDate;
    private String ntssMonth;
    private List<T> items;
}
