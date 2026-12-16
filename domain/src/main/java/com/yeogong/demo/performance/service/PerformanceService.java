package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.favorite.port.FavoritePort;
import com.yeogong.demo.exception.ResourceNotFoundException;


import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.dto.reponse.AutoCompleteResponse;
import com.yeogong.demo.performance.dto.reponse.ImminentPerformanceResponse;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetail;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.ticket.dto.SeasonTabDto;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetailV2;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import com.yeogong.demo.performance.port.AutoCompleteIndex;
import com.yeogong.demo.ticket.dto.DiscountDto;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import com.yeogong.demo.performance.dto.PerformanceDetailLiveRows;
import com.yeogong.demo.ticket.service.TicketAccountService;
import com.yeogong.demo.util.annotation.LogUserAction;
import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.RefType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class PerformanceService {
    /** 완성형 음절로 조합되지 않은 한글 자모 — 한글 자모(U+1100~11FF), 호환용 자모(U+3130~318F),
     *  확장 자모 A/B(U+A960~A97F, U+D7B0~D7FF). */
    private static final Pattern INCOMPLETE_HANGUL_JAMO =
            Pattern.compile("[\\u1100-\\u11FF\\u3130-\\u318F\\uA960-\\uA97F\\uD7B0-\\uD7FF]");

    private final PerformancePort performancePort;
    private final MemberService memberService;
    private final AutoCompleteIndex autoCompleteIndex;
    private final FavoritePort favoritePort;
    private final PerformanceDetailCacheService performanceDetailCacheService;
    private final TicketAccountService ticketAccountService;
    private final PerformanceSeasonService performanceSeasonService;


    @LogUserAction(actionType = ActionType.TAG_CLICK, refType = RefType.PERFORMANCE)
    public ResponsePerformanceDto getPerformances(PerformancePageRequest req, Long memberId) {
        return performancePort.getPerformances(req, memberId);
    }

    // 공개 경로(비로그인 접근 가능) 전용 — 공연 정보·할인은 L1 캐시(PerformanceDetailCacheService)에서
    // 가져오고, 잔여 좌석에 직결되는 ticketDates와 회원마다 다른 isFavorite은 캐시를 거치지 않고
    // 매 요청마다 라이브로 조회해 캐시된 값 위에 조립한다. 크리에이터/관리자용 상세 조회
    // (CreatorService/AdminService)는 이 캐시를 거치지 않고 애초에 전부 라이브로 조회한다.
    public PerformanceDetail getPerformanceDetail(Long id, Long memberId) {
        return getPerformanceDetail(id, memberId, null);
    }

    /**
     * 시즌 기준 상세 — 회차·기간·예매 가능 일자·최저가·할인을 고른 시즌(seasonId 없으면 대표 시즌) 값으로 덮어쓴다.
     * 캐시에는 공연 단위 값과 대표 시즌 할인만 들어 있으므로, 다른 시즌을 고르면 할인을 라이브로 다시 읽는다.
     */
    @LogUserAction(actionType = ActionType.PERFORMANCE_VIEW, refType = RefType.PERFORMANCE)
    public PerformanceDetail getPerformanceDetail(Long id, Long memberId, Long seasonId) {
        // 삭제된 공연은 L1 캐시에 남아 있더라도(캐시 무효화는 MQ로 비동기, 인스턴스마다 따로 가짐) 보여주지 않도록
        // 캐시보다 먼저 DB로 확인한다 — 탈퇴 창작자의 공연은 관객 본인의 예매 내역(주문 조회)으로만 보인다.
        // 노출 여부 확인·라이브 회차·(로그인 회원이면) 즐겨찾기 여부를 SQL 한 번으로 함께 읽는다(부하 테스트에서 상세
        // 조회가 노출 확인·회차·즐겨찾기로 커넥션을 여러 번 빌리던 것을 줄임).
        PerformanceDetailLiveRows live = performancePort.findVisibleDetailLiveRows(id, memberId)
                .orElseThrow(() -> new ResourceNotFoundException("없는 공연입니다"));
        PerformanceDetail cached = performanceDetailCacheService.get(id);
        LocalDateTime now = LocalDateTime.now();
        // 시즌 목록은 L1 캐시에 함께 담긴 값을 쓴다(캐시 채울 때 한 번 읽음). 시즌 수정은 공연 수정 경로가 캐시를 무효화한다.
        List<PerformanceSeason> seasons = cached.getCachedSeasons();
        PerformanceSeason current = PerformanceSeasonService.resolveCurrent(seasons, now);
        // 시즌 경계는 시간만으로 넘어간다 — 캐시(=공연 행)가 기억하는 활성 시즌과 지금 활성 시즌이 다르면
        // 공연의 비정규화 값(활성 시즌·최저가·좌석 수)을 갱신하고, 이전 시즌 할인이 담긴 캐시를 다시 채운다.
        if (current != null && !current.getId().equals(cached.getCachedCurrentSeasonId())) {
            performanceSeasonService.refreshCurrentSeason(id);
            performanceDetailCacheService.invalidate(id);
            cached = performanceDetailCacheService.get(id);
            seasons = cached.getCachedSeasons();
            current = PerformanceSeasonService.resolveCurrent(seasons, now);
        }
        PerformanceSeason selected = PerformanceSeasonService.select(seasons, seasonId, now);

        // 라이브 회차는 공연 전체를 한 번에 읽어 왔으므로 고른 시즌의 회차만 남긴다.
        Long selectedSeasonId = selected == null ? null : selected.getId();
        Integer limitTime = cached.getLimitTime();
        List<TicketDateDto> ticketDates = live.ticketDates().stream()
                .filter(row -> selectedSeasonId == null || selectedSeasonId.equals(row.seasonId()))
                .map(row -> TicketDateDto.from(row, limitTime))
                .toList();
        boolean isFavorite = live.favorite();

        PerformanceDetail.PerformanceDetailBuilder builder = cached.toBuilder()
                .ticketDates(ticketDates)
                .isFavorite(isFavorite)
                .seasons(SeasonTabDto.listOf(seasons, current, now));
        LocalDateTime ticketOpenDate = cached.getTicketOpenDate();
        if (selected != null) {
            ticketOpenDate = selected.getTicketOpenDate();
            Long seasonMinPrice = cached.getCachedSeasonMinPrices().get(selected.getId());
            builder.selectedSeasonId(selected.getId())
                    .startDate(selected.getStartDate())
                    .endDate(selected.getEndDate())
                    .ticketOpenDate(ticketOpenDate)
                    .price(seasonMinPrice != null ? seasonMinPrice : cached.getPrice());
            if (!selected.getId().equals(current.getId())) {
                builder.discounts(ticketAccountService.getDiscountsBySeasonId(selected.getId()));
            }
        }
        // isFavorite과 동일한 이유로 캐시된 정적 ticketOpenDate 위에서 "지금" 기준으로만 매번 재계산한다.
        boolean isUpcoming = ticketOpenDate != null && now.isBefore(ticketOpenDate);
        return builder.isUpcoming(isUpcoming).build();
    }

    // v2(지역이 region, #138) — api-versioning 스킬 참고. L1 캐시(PerformanceDetailCacheService)는
    // PerformanceDetail(v1) 전용이라 이 경로는 캐시를 타지 않고 매 요청마다 라이브로 조회한다 —
    // v1처럼 트래픽이 커지면 v2 전용 캐시를 별도로 둘 것.
    @LogUserAction(actionType = ActionType.PERFORMANCE_VIEW, refType = RefType.PERFORMANCE)
    public PerformanceDetailV2 getPerformanceDetailV2(Long id, Long memberId) {
        if (!performancePort.isVisible(id)) {
            throw new ResourceNotFoundException("없는 공연입니다");
        }
        Performance performance = performancePort.findPerformanceById(id);
        List<DiscountDto> discounts = ticketAccountService.getActiveDiscountsByPerformanceId(id);
        List<TicketDateDto> ticketDates = ticketAccountService.getTicketDatesByPerformanceId(id, performance.getLimitTime());
        boolean isFavorite = favoritePort.isFavorited(memberId, PerformanceType.PERFORMANCE, id);
        boolean isUpcoming = performance.getTicketOpenDate() != null
                && LocalDateTime.now().isBefore(performance.getTicketOpenDate());
        return PerformanceDetailV2.from(performance, ticketDates, discounts, isFavorite, isUpcoming);
    }

    // 공유 카드(OG 미리보기, GET /p/{id})용 — 메신저 링크 언퍼얼러가 반복 호출할 수 있어 조회수
    // 집계(@LogUserAction PERFORMANCE_VIEW) 대상이 아니다. ticketDates/discounts/favorite 조립 없이
    // 엔티티만 그대로 내려준다.
    public Performance getPerformanceForShare(Long id) {
        if (!performancePort.isVisible(id)) {
            throw new ResourceNotFoundException("없는 공연입니다");
        }
        return performancePort.findPerformanceById(id);
    }

    /** 국내·해외 공연을 통합해 자동완성한다 — Redis 인덱스 자체가 이미 둘을 함께 담고 있고,
     *  각 항목의 performanceType 플래그로 국내(PERFORMANCE)/해외(OVERSEA) 여부를 구분해 내려준다.
     *  performanceType이 지정되면 해당 종류만 탐색하도록 Redis 쿼리 자체를 분기한다. */
    public List<AutoCompleteResponse> autoComplete(String searchWord, PerformanceType performanceType){
        // 저장값(titleNoSpace/venueNoSpace)과 똑같이 정규화해야 부분일치가 성립한다. 비어 버리면(예: "!!!")
        // "**"가 전체 매칭이 되므로 Redis를 호출하지 않는다.
        String normalizedWord = AutoCompleteData.normalizeForSearch(searchWord);
        // 조합 중인 미완성 자모(예: "채ㅡ"의 "ㅡ", "ㄹ")가 하나라도 섞이면 RediSearch가 쿼리 문법 오류
        // (Syntax error)를 내므로, 자모를 지워 검색어를 바꾸지 않고 Redis 호출 없이 결과 없음으로 처리한다.
        if (normalizedWord.isEmpty() || INCOMPLETE_HANGUL_JAMO.matcher(normalizedWord).find()) {
            return Collections.emptyList();
        }

        List<AutoCompleteData> autoCompleteDatas = autoCompleteIndex.search(normalizedWord, performanceType);

        return autoCompleteDatas.stream()
                .map(x -> new AutoCompleteResponse(x.getTitle(), x.getVenue(), x.getRefId(),
                        x.getPerformanceType(), x.getCountryTag()))
                .toList();
    }

    /**
     * task.md 2번 — 비로그인 사용자도 조회할 수 있다. 로그인 회원은 기존처럼 선호 장르/지역 기반
     * 추천을, 비로그인 사용자는 서울/연극/공연 시작일 오름차순 3건으로 고정된 기본 추천을 받는다.
     */
    public List<PerformanceListDto> getMemberRecommendPerformance(){
        Member member=memberService.securityMemberRead();
        if(member==null){
            return performancePort.getDefaultRecommendPerformance();
        }
        return performancePort.getRecommendPerformance(member);
    }

    // task.md 7·8번 — "공연임박" 목록. 비로그인(memberId=null)도 조회 가능하고, 로그인 회원은 차단한 공연이 빠진다.
    public ImminentPerformanceResponse getImminentPerformances(Long cursorId, LocalDateTime cursorStartDate, Long memberId) {
        return performancePort.getImminentPerformances(cursorId, cursorStartDate, memberId);
    }

}
