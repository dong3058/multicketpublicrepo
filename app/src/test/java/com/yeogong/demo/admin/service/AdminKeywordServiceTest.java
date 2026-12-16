package com.yeogong.demo.admin.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.admin.port.SearchKeywordPort;
import com.yeogong.demo.admin.port.AdminPort;
import com.yeogong.demo.admin.SearchKeyword;
import com.yeogong.demo.admin.dto.AdminUpdateSearchKeyword;
import com.yeogong.demo.admin.dto.KeywordStatusDto;
import com.yeogong.demo.admin.dto.KeywordType;
import com.yeogong.demo.notice.service.NoticeService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.ticket.service.TicketAccountService;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.keyword.SearchKeywordChangedEvent;
import org.springframework.context.ApplicationEventPublisher;
import com.yeogong.demo.event.event.MemberUpdateEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminKeywordServiceTest {

    @Mock private AdminPort adminPort;
    @Mock private PerformancePort performancePort;
    @Mock private MemberPort memberPort;
    @Mock private TicketAccountService ticketAccountService;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private ApplicationEventPublisher applicationEventPublisher;
    @Mock private SearchKeywordPort searchKeywordPort;
    @Mock private PerformanceUpdateService performanceUpdateService;
    @Mock private NoticeService noticeService;

    @InjectMocks private AdminService adminService;

    // ────────────────────────────────────────────────────────────────
    // updateSearchKeyword
    // ────────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("updateSearchKeyword")
    class UpdateSearchKeyword {

        @Test
        @DisplayName("신규 키워드는 DB에 저장하고 bulk Redis sync 후 활성 목록을 반환한다")
        void newKeyword_savesToDbAndReturnsActiveList() {
            // given: DB 활성 = [MUSICAL], 요청 = [MUSICAL, SCHOOL]
            SearchKeyword existing = new SearchKeyword(KeywordType.GENRE, "MUSICAL");
            when(searchKeywordPort.findByKeywordTypeAndDeletedFalse(KeywordType.GENRE))
                    .thenReturn(List.of(existing));
            when(searchKeywordPort.findByKeywordTypeAndKeyword(KeywordType.GENRE, "SCHOOL"))
                    .thenReturn(Optional.empty());

            // when
            Map<KeywordType, List<String>> result = adminService.updateSearchKeyword(buildRequest(
                    Map.of(KeywordType.GENRE, List.of("MUSICAL", "SCHOOL"))
            ));

            // then: "SCHOOL" 신규 저장
            ArgumentCaptor<SearchKeyword> captor = ArgumentCaptor.forClass(SearchKeyword.class);
            verify(searchKeywordPort).save(captor.capture());
            assertThat(captor.getValue().getKeyword()).isEqualTo("SCHOOL");

            // bulk sync 한 번 호출, 인자 확인
            verify(applicationEventPublisher).publishEvent(any(SearchKeywordChangedEvent.class));

            // 반환값 = 업데이트 후 활성 목록
            assertThat(result).containsKey(KeywordType.GENRE);
            assertThat(result.get(KeywordType.GENRE)).containsExactlyInAnyOrder("MUSICAL", "SCHOOL");
        }

        @Test
        @DisplayName("요청 목록에서 빠진 키워드는 soft delete되고 활성 목록만 반환된다")
        void removedKeyword_isSoftDeletedAndNotInReturnValue() {
            // given: DB 활성 = [MUSICAL, SCHOOL], 요청 = [MUSICAL]
            SearchKeyword musical = new SearchKeyword(KeywordType.GENRE, "MUSICAL");
            SearchKeyword school = new SearchKeyword(KeywordType.GENRE, "SCHOOL");
            when(searchKeywordPort.findByKeywordTypeAndDeletedFalse(KeywordType.GENRE))
                    .thenReturn(List.of(musical, school));

            // when
            Map<KeywordType, List<String>> result = adminService.updateSearchKeyword(buildRequest(
                    Map.of(KeywordType.GENRE, List.of("MUSICAL"))
            ));

            // then: "SCHOOL" soft delete
            assertThat(school.isDeleted()).isTrue();
            assertThat(musical.isDeleted()).isFalse();

            // 반환값에는 활성 키워드만 포함
            assertThat(result.get(KeywordType.GENRE)).containsExactly("MUSICAL");
            assertThat(result.get(KeywordType.GENRE)).doesNotContain("SCHOOL");

            verify(applicationEventPublisher).publishEvent(any(SearchKeywordChangedEvent.class));
        }

        @Test
        @DisplayName("이전에 soft delete 된 키워드를 다시 요청하면 restore되고 반환값에 포함된다")
        void previouslyDeletedKeyword_isRestoredAndReturnedAsActive() {
            when(searchKeywordPort.findByKeywordTypeAndDeletedFalse(KeywordType.GENRE))
                    .thenReturn(List.of());

            SearchKeyword deletedMusical = new SearchKeyword(KeywordType.GENRE, "MUSICAL");
            deletedMusical.softDelete();
            when(searchKeywordPort.findByKeywordTypeAndKeyword(KeywordType.GENRE, "MUSICAL"))
                    .thenReturn(Optional.of(deletedMusical));

            // when
            Map<KeywordType, List<String>> result = adminService.updateSearchKeyword(buildRequest(
                    Map.of(KeywordType.GENRE, List.of("MUSICAL"))
            ));

            // restore 호출 → deleted=false
            assertThat(deletedMusical.isDeleted()).isFalse();
            verify(searchKeywordPort, never()).save(any());

            // 반환값에 포함
            assertThat(result.get(KeywordType.GENRE)).containsExactly("MUSICAL");
        }

        @Test
        @DisplayName("비수집 장르(CLASSICAL 등)는 검색어로 저장할 수 없다 - IllegalArgumentException")
        void nonCollectedGenre_isRejected() {
            assertThatThrownBy(() ->
                    adminService.updateSearchKeyword(buildRequest(
                            Map.of(KeywordType.GENRE, List.of("MUSICAL", "CLASSICAL"))
                    ))
            )
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("올바르지 못한 데이터")
                    .hasMessageContaining("CLASSICAL");
        }

        @Test
        @DisplayName("허용되지 않는 GENRE 값은 IllegalArgumentException을 발생시키고 아무것도 반환하지 않는다")
        void invalidGenre_throwsIllegalArgumentException() {
            assertThatThrownBy(() ->
                    adminService.updateSearchKeyword(buildRequest(
                            Map.of(KeywordType.GENRE, List.of("UNKNOWN_GENRE"))
                    ))
            )
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("올바르지 못한 데이터")
                    .hasMessageContaining("GENRE")
                    .hasMessageContaining("UNKNOWN_GENRE");

            verifyNoInteractions(searchKeywordPort, applicationEventPublisher);
        }

        @Test
        @DisplayName("FREE는 \"무료\" 외의 값이 오면 IllegalArgumentException을 발생시킨다")
        void invalidFree_throwsIllegalArgumentException() {
            assertThatThrownBy(() ->
                    adminService.updateSearchKeyword(buildRequest(
                            Map.of(KeywordType.FREE, List.of("Free"))
                    ))
            )
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("올바르지 못한 데이터")
                    .hasMessageContaining("FREE")
                    .hasMessageContaining("Free");

            verifyNoInteractions(searchKeywordPort, applicationEventPublisher);
        }

        @Test
        @DisplayName("유효성 검사 실패 시 DB와 Redis는 변경되지 않는다")
        void validationFail_noDbOrRedisChange() {
            assertThatThrownBy(() ->
                    adminService.updateSearchKeyword(buildRequest(
                            Map.of(KeywordType.GENRE, List.of("MUSICAL", "INVALID_VALUE"))
                    ))
            ).isInstanceOf(IllegalArgumentException.class);

            verifyNoInteractions(searchKeywordPort, applicationEventPublisher);
        }

        @Test
        @DisplayName("빈 목록 전달 시 기존 키워드 전체 soft delete 후 빈 리스트를 반환한다")
        void emptyList_softDeletesAllAndReturnsEmpty() {
            SearchKeyword k1 = new SearchKeyword(KeywordType.GENRE, "MUSICAL");
            SearchKeyword k2 = new SearchKeyword(KeywordType.GENRE, "PLAY");
            when(searchKeywordPort.findByKeywordTypeAndDeletedFalse(KeywordType.GENRE))
                    .thenReturn(List.of(k1, k2));

            Map<KeywordType, List<String>> result = adminService.updateSearchKeyword(buildRequest(
                    Map.of(KeywordType.GENRE, List.of())
            ));

            assertThat(k1.isDeleted()).isTrue();
            assertThat(k2.isDeleted()).isTrue();
            verify(searchKeywordPort, never()).save(any());

            // 반환값: 빈 리스트
            assertThat(result.get(KeywordType.GENRE)).isEmpty();

            // bulk sync에 빈 리스트 전달 (Redis에서 field 제거)
            verify(applicationEventPublisher).publishEvent(any(SearchKeywordChangedEvent.class));
        }

        @Test
        @DisplayName("변경이 없으면 save·softDelete 없이 bulk sync 후 그대로 반환한다")
        void noChange_returnsExistingActiveList() {
            SearchKeyword musical = new SearchKeyword(KeywordType.GENRE, "MUSICAL");
            when(searchKeywordPort.findByKeywordTypeAndDeletedFalse(KeywordType.GENRE))
                    .thenReturn(List.of(musical));

            Map<KeywordType, List<String>> result = adminService.updateSearchKeyword(buildRequest(
                    Map.of(KeywordType.GENRE, List.of("MUSICAL"))
            ));

            assertThat(musical.isDeleted()).isFalse();
            verify(searchKeywordPort, never()).save(any());

            assertThat(result.get(KeywordType.GENRE)).containsExactly("MUSICAL");
            verify(applicationEventPublisher).publishEvent(any(SearchKeywordChangedEvent.class));
        }

        @Test
        @DisplayName("여러 KeywordType을 한 번에 업데이트하면 bulk sync가 한 번만 호출된다")
        void multipleKeywordTypes_syncEventPublishedOnce() {
            when(searchKeywordPort.findByKeywordTypeAndDeletedFalse(KeywordType.GENRE))
                    .thenReturn(List.of());
            when(searchKeywordPort.findByKeywordTypeAndDeletedFalse(KeywordType.FREE))
                    .thenReturn(List.of());
            when(searchKeywordPort.findByKeywordTypeAndKeyword(eq(KeywordType.GENRE), any()))
                    .thenReturn(Optional.empty());
            when(searchKeywordPort.findByKeywordTypeAndKeyword(eq(KeywordType.FREE), any()))
                    .thenReturn(Optional.empty());

            Map<KeywordType, List<String>> result = adminService.updateSearchKeyword(
                    buildRequest(Map.of(
                            KeywordType.GENRE, List.of("MUSICAL"),
                            KeywordType.FREE,  List.of("무료")
                    ))
            );

            // 검색어 변경 이벤트는 타입 수와 무관하게 단 한 번 발행 — 커밋 후 SearchKeywordCacheService가 L1 캐시를 비운다
            verify(applicationEventPublisher, times(1)).publishEvent(any(SearchKeywordChangedEvent.class));

            assertThat(result).containsKeys(KeywordType.GENRE, KeywordType.FREE);
        }
    }

    // ────────────────────────────────────────────────────────────────
    // getKeyword
    // ────────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("getKeyword")
    class GetKeyword {

        @Test
        @DisplayName("활성·비활성 키워드를 KeywordType별로 분리하여 반환한다")
        void returnsActiveAndInactiveGroupedByType() {
            SearchKeyword activeMusical = new SearchKeyword(KeywordType.GENRE, "MUSICAL");
            SearchKeyword deletedOpera  = new SearchKeyword(KeywordType.GENRE, "OPERA");
            deletedOpera.softDelete();

            for (KeywordType type : KeywordType.values()) {
                when(searchKeywordPort.findAllByKeywordType(type)).thenReturn(List.of());
            }
            when(searchKeywordPort.findAllByKeywordType(KeywordType.GENRE))
                    .thenReturn(List.of(activeMusical, deletedOpera));

            Map<KeywordType, KeywordStatusDto> result = adminService.getKeyword();

            KeywordStatusDto genreStatus = result.get(KeywordType.GENRE);
            assertThat(genreStatus.getActive()).containsExactly("MUSICAL");
            assertThat(genreStatus.getInactive()).containsExactly("OPERA");
        }

        @Test
        @DisplayName("비수집 장르 GENRE 검색어는 활성·비활성 모두 관리자 조회에서 가린다")
        void masksNonCollectedGenreKeywords() {
            SearchKeyword activeClassical = new SearchKeyword(KeywordType.GENRE, "CLASSICAL");
            SearchKeyword deletedDance = new SearchKeyword(KeywordType.GENRE, "DANCE");
            deletedDance.softDelete();
            SearchKeyword activePlay = new SearchKeyword(KeywordType.GENRE, "PLAY");
            for (KeywordType type : KeywordType.values()) {
                when(searchKeywordPort.findAllByKeywordType(type)).thenReturn(List.of());
            }
            when(searchKeywordPort.findAllByKeywordType(KeywordType.GENRE))
                    .thenReturn(List.of(activeClassical, deletedDance, activePlay));

            Map<KeywordType, KeywordStatusDto> result = adminService.getKeyword();

            assertThat(result.get(KeywordType.GENRE).getActive()).containsExactly("PLAY");
            assertThat(result.get(KeywordType.GENRE).getInactive()).isEmpty();
        }

        @Test
        @DisplayName("DB에 키워드가 없는 타입은 active·inactive 모두 빈 리스트로 반환된다")
        void emptyDb_returnsEmptyLists() {
            for (KeywordType type : KeywordType.values()) {
                when(searchKeywordPort.findAllByKeywordType(type)).thenReturn(List.of());
            }

            Map<KeywordType, KeywordStatusDto> result = adminService.getKeyword();

            for (KeywordType type : KeywordType.values()) {
                assertThat(result.get(type).getActive()).isEmpty();
                assertThat(result.get(type).getInactive()).isEmpty();
            }
        }

        @Test
        @DisplayName("모든 KeywordType이 결과에 포함된다")
        void allKeywordTypesPresent() {
            for (KeywordType type : KeywordType.values()) {
                when(searchKeywordPort.findAllByKeywordType(type)).thenReturn(List.of());
            }

            Map<KeywordType, KeywordStatusDto> result = adminService.getKeyword();

            assertThat(result.keySet()).containsExactlyInAnyOrder(KeywordType.values());
        }

        @Test
        @DisplayName("전부 soft delete 된 타입은 active가 비고 inactive에만 값이 있다")
        void allDeleted_activeEmptyInactiveFull() {
            SearchKeyword deleted1 = new SearchKeyword(KeywordType.GENRE, "MUSICAL");
            SearchKeyword deleted2 = new SearchKeyword(KeywordType.GENRE, "PLAY");
            deleted1.softDelete();
            deleted2.softDelete();

            for (KeywordType type : KeywordType.values()) {
                when(searchKeywordPort.findAllByKeywordType(type)).thenReturn(List.of());
            }
            when(searchKeywordPort.findAllByKeywordType(KeywordType.GENRE))
                    .thenReturn(List.of(deleted1, deleted2));

            Map<KeywordType, KeywordStatusDto> result = adminService.getKeyword();

            KeywordStatusDto genreStatus = result.get(KeywordType.GENRE);
            assertThat(genreStatus.getActive()).isEmpty();
            assertThat(genreStatus.getInactive()).containsExactlyInAnyOrder("MUSICAL", "PLAY");
        }

        @Test
        @DisplayName("Redis는 조회하지 않고 DB에서만 데이터를 가져온다")
        void doesNotTouchRedis() {
            for (KeywordType type : KeywordType.values()) {
                when(searchKeywordPort.findAllByKeywordType(type)).thenReturn(List.of());
            }

            adminService.getKeyword();

            verifyNoInteractions(applicationEventPublisher);
        }
    }

    // ────────────────────────────────────────────────────────────────
    // 헬퍼
    // ────────────────────────────────────────────────────────────────
    private AdminUpdateSearchKeyword buildRequest(Map<KeywordType, List<String>> keywords) {
        AdminUpdateSearchKeyword req = new AdminUpdateSearchKeyword();
        ReflectionTestUtils.setField(req, "keywords", keywords);
        return req;
    }
}
