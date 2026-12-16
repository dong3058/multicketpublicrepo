package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.favorite.port.FavoritePort;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.dto.Genre;
import com.yeogong.demo.performance.dto.reponse.AutoCompleteResponse;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetail;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.dto.reponse.ImminentPerformanceResponse;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.performance.port.AutoCompleteIndex;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import com.yeogong.demo.ticket.dto.TicketDateRow;
import com.yeogong.demo.performance.dto.PerformanceDetailLiveRows;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PerformanceServiceTest {

    @Mock private PerformancePort performancePort;
    @Mock private MemberService memberService;
    @Mock private AutoCompleteIndex autoCompleteIndex;
    @Mock private FavoritePort favoritePort;
    @Mock private PerformanceDetailCacheService performanceDetailCacheService;
    @Mock private com.yeogong.demo.ticket.service.TicketAccountService ticketAccountService;
    @Mock private PerformanceSeasonService performanceSeasonService;

    @InjectMocks private PerformanceService performanceService;

    // ─────────────────────────────────────────────────────────────
    // 헬퍼
    // ─────────────────────────────────────────────────────────────
    private PerformancePageRequest buildRequest(Long cursorId) {
        PerformancePageRequest request = new PerformancePageRequest();
        if (cursorId != null) {
            ReflectionTestUtils.setField(request, "cursorId", cursorId);
        }
        return request;
    }

    // ─────────────────────────────────────────────────────────────
    // getPerformances
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("getPerformances — repository 위임")
    class GetPagePerformances {

        @Test
        @DisplayName("요청을 그대로 repository에 위임하고 결과를 반환한다")
        void firstPage_delegatesToRepository() {
            PerformancePageRequest request = buildRequest(0L);
            ResponsePerformanceDto expected = new ResponsePerformanceDto(List.of(), false);
            when(performancePort.getPerformances(request, null)).thenReturn(expected);

            ResponsePerformanceDto result = performanceService.getPerformances(request, null);

            assertThat(result).isSameAs(expected);
            verify(performancePort).getPerformances(request, null);
        }

        @Test
        @DisplayName("cursorId가 양수이면 요청을 그대로 repository에 위임한다")
        void nextPage_delegatesToRepository() {
            PerformancePageRequest request = buildRequest(42L);
            ResponsePerformanceDto expected = new ResponsePerformanceDto(List.of(), false);
            when(performancePort.getPerformances(request, null)).thenReturn(expected);

            ResponsePerformanceDto result = performanceService.getPerformances(request, null);

            assertThat(result).isSameAs(expected);
        }

        @Test
        @DisplayName("repository가 반환한 ResponsePerformanceDto를 그대로 반환한다")
        void returnsRepositoryResult_asIs() {
            PerformanceListDto item = PerformanceListDto.builder()
                    .id(1L).title("레미제라블").genres(List.of(GenreType.MUSICAL)).build();
            ResponsePerformanceDto expected = new ResponsePerformanceDto(List.of(item), true);

            when(performancePort.getPerformances(any(), any())).thenReturn(expected);

            ResponsePerformanceDto result = performanceService.getPerformances(buildRequest(0L), null);

            assertThat(result.getPerformanceListDtoList()).hasSize(1);
            assertThat(result.getPerformanceListDtoList().get(0).getId()).isEqualTo(1L);
            assertThat(result.getHasNext()).isTrue();
        }

        @Test
        @DisplayName("repository는 정확히 1회 호출된다")
        void repository_isCalledOnce() {
            PerformancePageRequest request = buildRequest(0L);
            when(performancePort.getPerformances(any(), any()))
                    .thenReturn(new ResponsePerformanceDto(List.of(), false));

            performanceService.getPerformances(request, null);

            verify(performancePort, times(1)).getPerformances(any(), any());
        }
    }

    // ─────────────────────────────────────────────────────────────
    // getMemberRecommendPerformance
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("getMemberRecommendPerformance — 회원 맞춤 추천")
    class GetMemberRecommendPerformance {

        @Test
        @DisplayName("비로그인(member=null)이면 기본 추천(getDefaultRecommendPerformance)을 호출한다 — task.md 2번")
        void nullMember_callsDefaultRecommend() {
            when(memberService.securityMemberRead()).thenReturn(null);
            List<PerformanceListDto> expected = List.of(
                    PerformanceListDto.builder().id(1L).title("서울 연극").genres(List.of(GenreType.PLAY)).build());
            when(performancePort.getDefaultRecommendPerformance()).thenReturn(expected);

            List<PerformanceListDto> result = performanceService.getMemberRecommendPerformance();

            assertThat(result).isEqualTo(expected);
            verify(performancePort, never()).getRecommendPerformance(any());
            verify(performancePort).getDefaultRecommendPerformance();
        }

        @Test
        @DisplayName("로그인 회원이 있으면 해당 member 객체로 getRecommendPerformance를 호출한다")
        void withMember_callsRepositoryWithExactMember() {
            Member member = mock(Member.class);
            when(memberService.securityMemberRead()).thenReturn(member);
            when(performancePort.getRecommendPerformance(member)).thenReturn(List.of());

            performanceService.getMemberRecommendPerformance();

            verify(performancePort).getRecommendPerformance(member);
        }

        @Test
        @DisplayName("repository가 반환한 리스트를 그대로 반환한다")
        void returnsRepositoryResultAsIs() {
            Member member = mock(Member.class);
            List<PerformanceListDto> expected = List.of(
                    PerformanceListDto.builder().id(1L).title("연극A").genres(List.of(GenreType.PLAY)).build(),
                    PerformanceListDto.builder().id(2L).title("뮤지컬B").genres(List.of(GenreType.MUSICAL)).build()
            );
            when(memberService.securityMemberRead()).thenReturn(member);
            when(performancePort.getRecommendPerformance(member)).thenReturn(expected);

            List<PerformanceListDto> result = performanceService.getMemberRecommendPerformance();

            assertThat(result).hasSize(2);
            assertThat(result.get(0).getId()).isEqualTo(1L);
            assertThat(result.get(1).getTitle()).isEqualTo("뮤지컬B");
        }

        @Test
        @DisplayName("genre·area가 모두 null인 회원도 repository를 정상 호출한다")
        void memberWithNullPreferences_stillCallsRepository() {
            Member member = mock(Member.class);
            when(memberService.securityMemberRead()).thenReturn(member);
            when(performancePort.getRecommendPerformance(member)).thenReturn(List.of());

            performanceService.getMemberRecommendPerformance();

            verify(performancePort).getRecommendPerformance(member);
        }

        @Test
        @DisplayName("repository가 빈 리스트를 반환하면 서비스도 빈 리스트를 반환한다")
        void repositoryReturnsEmpty_serviceReturnsEmpty() {
            Member member = mock(Member.class);
            when(memberService.securityMemberRead()).thenReturn(member);
            when(performancePort.getRecommendPerformance(member)).thenReturn(List.of());

            List<PerformanceListDto> result = performanceService.getMemberRecommendPerformance();

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("genre=GGGA(뮤지컬), area=서울특별시가 설정된 실제 회원에 대해 repository를 1회만 호출한다")
        void withGenreAndArea_callsRepositoryOnce() {
            Member member = buildMemberWithPreferences(Genre.GGGA, Region.SEOUL);
            when(memberService.securityMemberRead()).thenReturn(member);
            when(performancePort.getRecommendPerformance(member)).thenReturn(List.of());

            performanceService.getMemberRecommendPerformance();

            verify(performancePort, times(1)).getRecommendPerformance(member);
        }
    }

    // ─────────────────────────────────────────────────────────────
    // getImminentPerformances — task.md 7·8번, 로그인 회원이면 memberId 전달
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("getImminentPerformances — 공연임박 목록, repository에 cursorId/cursorStartDate 그대로 위임")
    class GetImminentPerformances {

        @Test
        @DisplayName("cursorId·cursorStartDate를 그대로 repository에 전달하고 결과를 그대로 반환한다")
        void delegatesToRepositoryAndReturnsResultAsIs() {
            LocalDateTime cursorStartDate = LocalDateTime.now();
            ImminentPerformanceResponse expected = new ImminentPerformanceResponse(List.of(), false, null, null);
            when(performancePort.getImminentPerformances(42L, cursorStartDate, 7L)).thenReturn(expected);

            ImminentPerformanceResponse result = performanceService.getImminentPerformances(42L, cursorStartDate, 7L);

            assertThat(result).isSameAs(expected);
            verify(performancePort).getImminentPerformances(42L, cursorStartDate, 7L);
        }

        @Test
        @DisplayName("초회 요청(cursorId=0, cursorStartDate=null)도 그대로 위임한다")
        void firstPage_delegatesWithZeroCursorAndNullDate() {
            ImminentPerformanceResponse expected = new ImminentPerformanceResponse(List.of(), false, null, null);
            when(performancePort.getImminentPerformances(0L, null, null)).thenReturn(expected);

            performanceService.getImminentPerformances(0L, null, null);

            verify(performancePort).getImminentPerformances(0L, null, null);
        }
    }

    // ─────────────────────────────────────────────────────────────
    // autoComplete
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("autoComplete — Redis 자동완성")
    class AutoComplete {

        private void stubAutoComplete(List<AutoCompleteData> returnData) {
            when(autoCompleteIndex.search(anyString(), any())).thenReturn(returnData);
        }

        @Test
        @DisplayName("Redis 결과를 AutoCompleteResponse(title, venue, id, performanceType)로 변환한다")
        void mapsRedisDataToResponse() {
            AutoCompleteData data = new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE);
            stubAutoComplete(List.of(data));

            List<AutoCompleteResponse> result = performanceService.autoComplete("레미", null);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getId()).isEqualTo("1");
            assertThat(result.get(0).getTitle()).isEqualTo("레미제라블");
            assertThat(result.get(0).getVenue()).isEqualTo("예술의 전당");
            assertThat(result.get(0).getPerformanceType()).isEqualTo(PerformanceType.PERFORMANCE);
        }

        @Test
        @DisplayName("해외 공연 결과는 performanceType=OVERSEA로 표시된다")
        void overseaResult_flaggedAsOversea() {
            AutoCompleteData data = new AutoCompleteData("7", "Radiohead", "New York", PerformanceType.OVERSEA);
            stubAutoComplete(List.of(data));

            List<AutoCompleteResponse> result = performanceService.autoComplete("Radio", null);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getPerformanceType()).isEqualTo(PerformanceType.OVERSEA);
        }

        @Test
        @DisplayName("task.md 5-1 — 해외 공연 결과는 countryTag가 그대로 응답에 실린다")
        void overseaResult_carriesCountryTag() {
            AutoCompleteData data = new AutoCompleteData("7", "Radiohead", "New York", PerformanceType.OVERSEA, CountryTag.US);
            stubAutoComplete(List.of(data));

            List<AutoCompleteResponse> result = performanceService.autoComplete("Radio", null);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getCountryTag()).isEqualTo(CountryTag.US);
        }

        @Test
        @DisplayName("task.md 5-1 — 국내 공연 결과는 countryTag가 항상 null이다")
        void domesticResult_countryTagIsNull() {
            AutoCompleteData data = new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE);
            stubAutoComplete(List.of(data));

            List<AutoCompleteResponse> result = performanceService.autoComplete("레미", null);

            assertThat(result.get(0).getCountryTag()).isNull();
        }

        @Test
        @DisplayName("국내/해외 공연이 같은 refId를 가져도 각자의 id로 정확히 응답된다 (Redis 키 충돌 수정 검증)")
        void sameRefIdAcrossTypes_respondsWithCorrectIdEach() {
            AutoCompleteData domestic = new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE);
            AutoCompleteData oversea = new AutoCompleteData("1", "Radiohead", "New York", PerformanceType.OVERSEA);
            stubAutoComplete(List.of(domestic, oversea));

            List<AutoCompleteResponse> result = performanceService.autoComplete("레", null);

            assertThat(result).hasSize(2);
            assertThat(result).extracting(AutoCompleteResponse::getId, AutoCompleteResponse::getPerformanceType)
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple("1", PerformanceType.PERFORMANCE),
                            org.assertj.core.groups.Tuple.tuple("1", PerformanceType.OVERSEA));
        }

        @Test
        @DisplayName("Redis가 빈 결과를 반환하면 빈 리스트를 반환한다")
        void emptyResult_returnsEmptyList() {
            stubAutoComplete(List.of());

            List<AutoCompleteResponse> result = performanceService.autoComplete("없는공연", null);

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("완성된 글자와 미완성 자모가 섞인 검색어는 Redis를 호출하지 않고 빈 리스트를 반환한다")
        void mixedWithIncompleteJamo_returnsEmptyWithoutRedisCall() {
            List<AutoCompleteResponse> result = performanceService.autoComplete("채ㅡ", null);

            assertThat(result).isEmpty();
            verifyNoInteractions(autoCompleteIndex);
        }

        @Test
        @DisplayName("미완성 자모가 섞인 검색어는 performanceType이 지정돼도 Redis를 호출하지 않고 빈 리스트를 반환한다")
        void mixedWithIncompleteJamo_withPerformanceType_returnsEmptyWithoutRedisCall() {
            List<AutoCompleteResponse> result = performanceService.autoComplete("레미ㅈ", PerformanceType.PERFORMANCE);

            assertThat(result).isEmpty();
            verifyNoInteractions(autoCompleteIndex);
        }

        @Test
        @DisplayName("NFD로 분리돼 들어온 한글은 NFC로 합쳐 검색한다")
        void nfdHangul_isComposedBeforeSearch() {
            stubAutoComplete(List.of());
            String nfd = java.text.Normalizer.normalize("레미", java.text.Normalizer.Form.NFD);

            performanceService.autoComplete(nfd, null);

            verify(autoCompleteIndex).search("레미", null);
        }

        @Test
        @DisplayName("미완성 자모만으로 이뤄진 검색어는 Redis를 호출하지 않고 빈 리스트를 반환한다")
        void onlyJamo_returnsEmptyWithoutRedisCall() {
            List<AutoCompleteResponse> result = performanceService.autoComplete("ㄹ ㅁ", null);

            assertThat(result).isEmpty();
            verifyNoInteractions(autoCompleteIndex);
        }

        @Test
        @DisplayName("검색어에 공백이 있어도 레포지토리를 1회 호출한다")
        void whitespaceInSearchWord_callsRepositoryOnce() {
            stubAutoComplete(List.of());

            performanceService.autoComplete("레 미 제 라 블", null);

            verify(autoCompleteIndex, times(1)).search(anyString(), any());
        }

        @Test
        @DisplayName("Redis가 최대 5건을 반환해도 모두 변환되며 5개 이하임을 보장한다")
        void result_isAtMostFive() {
            List<AutoCompleteData> fiveItems = java.util.stream.LongStream.rangeClosed(1, 5)
                    .mapToObj(i -> new AutoCompleteData(String.valueOf(i), "공연" + i, "장소" + i, PerformanceType.PERFORMANCE))
                    .toList();
            stubAutoComplete(fiveItems);

            List<AutoCompleteResponse> result = performanceService.autoComplete("공연", null);

            assertThat(result).hasSizeLessThanOrEqualTo(5);
            assertThat(result).hasSize(5);
        }

        @Test
        @DisplayName("여러 결과가 있을 때 모두 AutoCompleteResponse로 변환한다")
        void multipleResults_allMapped() {
            List<AutoCompleteData> data = List.of(
                    new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE),
                    new AutoCompleteData("2", "캣츠", "샤롯데씨어터", PerformanceType.PERFORMANCE)
            );
            stubAutoComplete(data);

            List<AutoCompleteResponse> result = performanceService.autoComplete("공연", null);

            assertThat(result).hasSize(2);
            assertThat(result.get(0).getId()).isEqualTo("1");
            assertThat(result.get(1).getId()).isEqualTo("2");
        }

        @Test
        @DisplayName("performanceType이 지정되면 그 종류로 좁혀 검색한다")
        void withPerformanceType_searchesWithThatType() {
            AutoCompleteData data = new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE);
            when(autoCompleteIndex.search(anyString(), eq(PerformanceType.PERFORMANCE))).thenReturn(List.of(data));

            List<AutoCompleteResponse> result = performanceService.autoComplete("레미", PerformanceType.PERFORMANCE);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getPerformanceType()).isEqualTo(PerformanceType.PERFORMANCE);
            verify(autoCompleteIndex).search("레미", PerformanceType.PERFORMANCE);
        }
    }

    // ─────────────────────────────────────────────────────────────
    // getPerformanceDetail — L1 캐시(공연+할인) 위임 + ticketDates/isFavorite 라이브 오버레이
    // ─────────────────────────────────────────────────────────────
    // 공연/할인 조립 로직 자체는 PerformanceDetailCacheService로 옮겨갔다 — 관련 검증은
    // PerformanceDetailCacheServiceTest 참고. 여기서는 PerformanceService가 캐시 결과를
    // 위임받아 ticketDates(라이브 조회)와 isFavorite(로그인 회원 기준)을 덮어쓰는지만 검증한다.

    @Nested
    @DisplayName("getPerformanceDetail — 캐시 위임 및 ticketDates/isFavorite 오버레이")
    class GetPerformanceDetail {

        @org.junit.jupiter.api.BeforeEach
        void visibleWithoutTicketDates() {
            org.mockito.Mockito.lenient().when(performancePort.findVisibleDetailLiveRows(eq(1L), any()))
                    .thenReturn(java.util.Optional.of(new PerformanceDetailLiveRows(List.of(), false)));
        }

        @Test
        @DisplayName("삭제된 공연(창작자 직접 삭제·탈퇴)은 캐시를 보기 전에 막는다")
        void deletedPerformance_throwsBeforeCache() {
            when(performancePort.findVisibleDetailLiveRows(2L, null)).thenReturn(java.util.Optional.empty());

            org.assertj.core.api.Assertions.assertThatThrownBy(() -> performanceService.getPerformanceDetail(2L, null))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("없는 공연");

            org.mockito.Mockito.verifyNoInteractions(performanceDetailCacheService, ticketAccountService);
        }

        private PerformanceDetail cachedDetail(boolean cachedFavorite) {
            return PerformanceDetail.builder()
                    .title("테스트 공연")
                    .venueName("테스트 극장")
                    .limitTime(45)
                    .ticketDates(List.of())
                    .discounts(List.of())
                    .isFavorite(cachedFavorite)
                    .build();
        }

        @Test
        @DisplayName("performanceDetailCacheService.get(id)의 결과를 그대로 위임받는다")
        void delegatesToCacheService() {
            PerformanceDetail cached = cachedDetail(false);
            when(performanceDetailCacheService.get(1L)).thenReturn(cached);

            PerformanceDetail detail = performanceService.getPerformanceDetail(1L, null);

            verify(performanceDetailCacheService).get(1L);
            assertThat(detail.getTitle()).isEqualTo("테스트 공연");
            assertThat(detail.getLimitTime()).isEqualTo(45);
        }

        @Test
        @DisplayName("캐시된 값은 isFavorite=false이지만, 로그인 회원이 즐겨찾기했다면 true로 덮어써 반환한다")
        void overridesFavorite_whenMemberFavorited() {
            PerformanceDetail cached = cachedDetail(false);
            when(performanceDetailCacheService.get(1L)).thenReturn(cached);
            // 즐겨찾기 여부는 노출 확인·회차와 같은 SQL(즐겨찾기 LEFT JOIN)로 읽어 온다.
            when(performancePort.findVisibleDetailLiveRows(1L, 100L))
                    .thenReturn(java.util.Optional.of(new PerformanceDetailLiveRows(List.of(), true)));

            PerformanceDetail detail = performanceService.getPerformanceDetail(1L, 100L);

            assertThat(detail.isFavorite()).isTrue();
            org.mockito.Mockito.verifyNoInteractions(favoritePort);
        }

        @Test
        @DisplayName("비로그인(memberId=null)이면 isFavorite은 false로 유지된다")
        void keepsFavoriteFalse_whenNotLoggedIn() {
            when(performanceDetailCacheService.get(1L)).thenReturn(cachedDetail(false));

            PerformanceDetail detail = performanceService.getPerformanceDetail(1L, null);

            assertThat(detail.isFavorite()).isFalse();
        }

        @Test
        @DisplayName("isFavorite을 제외한 캐시 필드(title/venueName/limitTime 등)는 그대로 유지된다")
        void preservesOtherCachedFields() {
            when(performanceDetailCacheService.get(1L)).thenReturn(cachedDetail(false));
            when(performancePort.findVisibleDetailLiveRows(1L, 7L))
                    .thenReturn(java.util.Optional.of(new PerformanceDetailLiveRows(List.of(), true)));

            PerformanceDetail detail = performanceService.getPerformanceDetail(1L, 7L);

            assertThat(detail.getTitle()).isEqualTo("테스트 공연");
            assertThat(detail.getVenueName()).isEqualTo("테스트 극장");
            assertThat(detail.getLimitTime()).isEqualTo(45);
            assertThat(detail.isFavorite()).isTrue();
        }

        @Test
        @DisplayName("ticketDates는 캐시된 값이 아니라 노출 확인과 함께 라이브로 읽은 회차로 채워진다")
        void overwritesTicketDates_withLiveValue() {
            PerformanceDetail cached = cachedDetail(false); // 캐시된 ticketDates는 항상 List.of()
            LocalDateTime later = LocalDateTime.now().plusDays(3);
            LocalDateTime soon = LocalDateTime.now().plusMinutes(10); // limitTime(45분) 이내 → 구매 불가
            when(performancePort.findVisibleDetailLiveRows(1L, null)).thenReturn(java.util.Optional.of(
                    new PerformanceDetailLiveRows(List.of(
                            new TicketDateRow(11L, null, later, 30L),
                            new TicketDateRow(12L, null, soon, 5L)), false)));
            when(performanceDetailCacheService.get(1L)).thenReturn(cached);

            PerformanceDetail detail = performanceService.getPerformanceDetail(1L, null);

            assertThat(detail.getTicketDates()).extracting(TicketDateDto::getId).containsExactly(11L, 12L);
            assertThat(detail.getTicketDates()).extracting(TicketDateDto::getAmountLeft).containsExactly(30L, 5L);
            assertThat(detail.getTicketDates()).extracting(TicketDateDto::isPurchaseDisabled).containsExactly(false, true);
            verify(ticketAccountService, never()).getTicketDatesByPerformanceId(anyLong(), any(), any());
            verify(performancePort, never()).isVisible(anyLong());
        }

        private com.yeogong.demo.performance.entity.PerformanceSeason season(long id, int no,
                                                                             LocalDateTime start, LocalDateTime end) {
            com.yeogong.demo.performance.entity.PerformanceSeason season =
                    com.yeogong.demo.performance.entity.PerformanceSeason.builder()
                            .seasonNo(no).startDate(start).endDate(end).ticketOpenDate(start.minusDays(10)).amount(100L)
                            .build();
            ReflectionTestUtils.setField(season, "id", id);
            return season;
        }

        @Test
        @DisplayName("seasonId 없이 조회하면 대표 시즌 기준 회차·기간·최저가로 덮어쓰고 시즌 목록은 최근 시즌부터 내려간다")
        void noSeasonId_usesCurrentSeason() {
            LocalDateTime now = LocalDateTime.now();
            var past = season(11L, 1, now.minusDays(60), now.minusDays(1));
            var current = season(12L, 2, now.plusDays(1), now.plusDays(30));
            // 시즌 목록과 시즌별 최저가는 L1 캐시에 함께 담겨 있다 — 상세 조회마다 다시 읽지 않는다.
            when(performanceDetailCacheService.get(1L)).thenReturn(cachedDetail(false).toBuilder()
                    .cachedSeasons(List.of(past, current)).cachedSeasonMinPrices(java.util.Map.of(12L, 30_000L)).build());
            // 라이브 회차는 공연 전체가 오므로, 고른 시즌(12)의 회차만 남아야 한다.
            when(performancePort.findVisibleDetailLiveRows(1L, null)).thenReturn(java.util.Optional.of(
                    new PerformanceDetailLiveRows(List.of(
                            new TicketDateRow(21L, 11L, now.minusDays(5), 0L),
                            new TicketDateRow(22L, 12L, now.plusDays(5), 10L)), false)));

            PerformanceDetail detail = performanceService.getPerformanceDetail(1L, null, null);

            assertThat(detail.getTicketDates()).extracting(TicketDateDto::getId).containsExactly(22L);

            assertThat(detail.getSelectedSeasonId()).isEqualTo(12L);
            assertThat(detail.getStartDate()).isEqualTo(current.getStartDate());
            assertThat(detail.getPrice()).isEqualTo(30_000L);
            assertThat(detail.getSeasons()).extracting(com.yeogong.demo.ticket.dto.SeasonTabDto::getSeasonId)
                    .containsExactly(12L, 11L);
            assertThat(detail.getSeasons().get(0).isCurrent()).isTrue();
            verify(ticketAccountService, never()).getDiscountsBySeasonId(anyLong());
            verify(ticketAccountService, never()).findSeasons(anyLong());
            verify(ticketAccountService, never()).getMinPriceBySeasonId(anyLong());
        }

        @Test
        @DisplayName("지난 시즌 id로 조회하면 그 시즌의 회차·기간·할인으로 바뀐다")
        void pastSeasonId_switchesValues() {
            LocalDateTime now = LocalDateTime.now();
            var past = season(11L, 1, now.minusDays(60), now.minusDays(1));
            var current = season(12L, 2, now.plusDays(1), now.plusDays(30));
            when(performanceDetailCacheService.get(1L))
                    .thenReturn(cachedDetail(false).toBuilder().cachedSeasons(List.of(past, current)).build());
            when(ticketAccountService.getDiscountsBySeasonId(11L)).thenReturn(List.of());

            PerformanceDetail detail = performanceService.getPerformanceDetail(1L, null, 11L);

            assertThat(detail.getSelectedSeasonId()).isEqualTo(11L);
            assertThat(detail.getEndDate()).isEqualTo(past.getEndDate());
            assertThat(detail.isUpcoming()).isFalse();
            verify(ticketAccountService).getDiscountsBySeasonId(11L);
        }

        @Test
        @DisplayName("캐시의 활성 시즌과 지금 활성 시즌이 다르면 공연 비정규화 값을 갱신하고 캐시를 다시 채운다")
        void currentSeasonChanged_refreshesAndReloadsCache() {
            LocalDateTime now = LocalDateTime.now();
            var past = season(11L, 1, now.minusDays(60), now.minusDays(1));
            var current = season(12L, 2, now.plusDays(1), now.plusDays(30));
            PerformanceDetail stale = cachedDetail(false).toBuilder().cachedCurrentSeasonId(11L)
                    .cachedSeasons(List.of(past, current)).build();
            PerformanceDetail fresh = cachedDetail(false).toBuilder().cachedCurrentSeasonId(12L)
                    .cachedSeasons(List.of(past, current)).build();
            when(performanceDetailCacheService.get(1L)).thenReturn(stale, fresh);

            performanceService.getPerformanceDetail(1L, null, null);

            org.mockito.InOrder inOrder = inOrder(performanceSeasonService, performanceDetailCacheService);
            inOrder.verify(performanceSeasonService).refreshCurrentSeason(1L);
            inOrder.verify(performanceDetailCacheService).invalidate(1L);
            inOrder.verify(performanceDetailCacheService).get(1L);
        }

        @Test
        @DisplayName("캐시의 활성 시즌이 지금과 같으면 갱신하지 않는다")
        void currentSeasonUnchanged_noRefresh() {
            LocalDateTime now = LocalDateTime.now();
            var current = season(12L, 1, now.plusDays(1), now.plusDays(30));
            when(performanceDetailCacheService.get(1L))
                    .thenReturn(cachedDetail(false).toBuilder().cachedCurrentSeasonId(12L)
                            .cachedSeasons(List.of(current)).build());

            performanceService.getPerformanceDetail(1L, null, null);

            verifyNoInteractions(performanceSeasonService);
            verify(performanceDetailCacheService, never()).invalidate(anyLong());
        }

        @Test
        @DisplayName("다른 공연의 시즌 id면 404")
        void foreignSeasonId_throws() {
            LocalDateTime now = LocalDateTime.now();
            when(performanceDetailCacheService.get(1L)).thenReturn(cachedDetail(false).toBuilder()
                    .cachedSeasons(List.of(season(11L, 1, now.plusDays(1), now.plusDays(9)))).build());

            assertThatThrownBy(() -> performanceService.getPerformanceDetail(1L, null, 999L))
                    .isInstanceOf(com.yeogong.demo.exception.ResourceNotFoundException.class);
        }
    }

    // ─────────────────────────────────────────────────────────────
    // 헬퍼
    // ─────────────────────────────────────────────────────────────

    private Member buildMemberWithPreferences(Genre genre, Region region) {
        Member member = Member.builder()
                .email("pref@test.com")
                .nickName("취향있는유저")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        List<com.yeogong.demo.genre.GenreEntity> genres = genre != null
                ? List.of(com.yeogong.demo.genre.GenreEntity.of(com.yeogong.demo.genre.GenreType.fromKopisGenre(genre))) : List.of();
        member.updateGenreAndRegion(genres, region);
        return member;
    }
}
