package com.yeogong.demo.kopisrest.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.extern.jackson.Jacksonized;

/**
 * kopisrest {@code ticketList}(일별결제) 1건(JSON Schema {@code items[]}) — 공연티켓 예매/취소
 * "1매"에 대한 결제 데이터(운영정책상 {@code ntssNmrsSm}은 항상 1, 주문 단위가 아니라 티켓 단위다).
 *
 * <p>필드 의미는 rules.pdf(공연예술통합전산망 운영정책 [붙임 2]/[붙임 4]) 기준이다. 값 출처와 기본값은
 * {@link com.yeogong.demo.kopisrest.mapper.KopisTicketItemMapper} 참고.</p>
 */
@Getter
@Builder
@Jacksonized // ObjectMapper가 Lombok 빌더로 역직렬화할 수 있게 한다 — KopisSendService가 전송 직전
             // KopisOutboundItem.payload를 다시 이 타입으로 읽어들인다
public class TicketListItem {
    private String fcltyPerfCode;
    private String mt10Id;
    private String mt10Nm;
    private String mt13Id;
    private String mt13Nm;
    private String prfDt;
    private String prfNm;
    private String prfTime;
    private String ticketInnb;
    private String ntssDt;
    private String ntssOrCancl;
    private Long ntssNmrsSm;
    private Long ntssAmountSm;
    private String sexdstn;
    private String age;
    private String prfPdFrom;
    private String prfPdTo;
    private String prfRuntime;
    private String ntssMthdCode;
    private String ntssMthdNm;
    private String setleMnSeCode;
    private String setleMnSeNm;
    private Long dscntAmout;
    private String dscntKndCode;
    private String dscntKndNm;
    private Long sheetPrice;
    private String seatNo;
    private String genreNm;
    private String genreNmDetail;
    private String areaNm;
    private String prfDetailInfo;
    private String prfCast;
    private String prfCrew;
    private String entrpsNm;
    private String prfOriginator;
    private String awards;
    private String prfAge;
    private String chilPrf;
    private String festival;
    private String visitPrf;
    private String openRun;
    private String singleSale;
    private String seatReservat;
    private String startSaleDt;
    private String endSaleDt;
    private String seatPrice;
    private String relateUrl;
}
