package com.yeogong.demo.admin;

import com.yeogong.demo.admin.dto.KeywordType;
import com.yeogong.demo.admin.repository.SearchKeywordRepository;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.ApplicationArguments;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SearchKeywordInitializerTest {

    @Mock private SearchKeywordRepository searchKeywordRepository;
    @Mock private ApplicationArguments applicationArguments;

    @InjectMocks private SearchKeywordInitializer searchKeywordInitializer;

    @BeforeEach
    void defaultStub() {
        // 기본: DB에 아무것도 없음 → 항상 save 진행
        when(searchKeywordRepository.findByKeywordTypeAndKeyword(any(), any()))
                .thenReturn(Optional.empty());
        when(searchKeywordRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // ────────────────────────────────────────────────────────────────
    // run — 전체 플로우
    // ────────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("run — 전체 초기화 플로우")
    class Run {

        @Test
        @DisplayName("run 호출 시 GENRE·FREE·OVERSEA 모든 타입에 대해 저장 시도가 발생한다")
        void run_attemptsAllKeywordTypes() throws Exception {
            searchKeywordInitializer.run(applicationArguments);

            verify(searchKeywordRepository, atLeastOnce())
                    .findByKeywordTypeAndKeyword(eq(KeywordType.GENRE), any());
            verify(searchKeywordRepository, atLeastOnce())
                    .findByKeywordTypeAndKeyword(eq(KeywordType.FREE), any());
            verify(searchKeywordRepository, atLeastOnce())
                    .findByKeywordTypeAndKeyword(eq(KeywordType.OVERSEA), any());
        }
    }

    // ────────────────────────────────────────────────────────────────
    // initGenre
    // ────────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("initGenre — 장르 키워드 초기화")
    class InitGenre {

        @Test
        @DisplayName("비수집 장르(클래식/국악/대중음악/무용/서커스·마술/복합)와 실험창작극을 뺀 장르만 저장 시도된다")
        void allGenreTypes_attempted() throws Exception {
            searchKeywordInitializer.run(applicationArguments);

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(searchKeywordRepository, times(GenreType.values().length - 7))
                    .findByKeywordTypeAndKeyword(eq(KeywordType.GENRE), captor.capture());

            assertThat(captor.getAllValues()).containsExactlyInAnyOrder(
                    "PLAY", "MUSICAL", "CHILDREN_FAMILY", "SCHOOL", "FESTIVAL", "FREE", "DAEHAKRO");
            assertThat(captor.getAllValues()).doesNotContain(
                    "CLASSICAL", "KOREAN_TRADITIONAL", "POPULAR_MUSIC", "DANCE", "CIRCUS_MAGIC", "COMPLEX", "EXPERIMENTAL");
        }

        @Test
        @DisplayName("이미 존재하는 장르 키워드는 save를 호출하지 않는다")
        void existingGenre_doesNotSave() throws Exception {
            SearchKeyword existing = new SearchKeyword(KeywordType.GENRE, "MUSICAL");
            when(searchKeywordRepository.findByKeywordTypeAndKeyword(KeywordType.GENRE, "MUSICAL"))
                    .thenReturn(Optional.of(existing));

            searchKeywordInitializer.run(applicationArguments);

            ArgumentCaptor<SearchKeyword> saveCaptor = ArgumentCaptor.forClass(SearchKeyword.class);
            verify(searchKeywordRepository, atLeast(1)).save(saveCaptor.capture());
            assertThat(saveCaptor.getAllValues()).extracting(SearchKeyword::getKeyword)
                    .doesNotContain("MUSICAL");
        }
    }

    // ────────────────────────────────────────────────────────────────
    // 대학로 — GENRE 키워드로 통합
    // ────────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("대학로 키워드 — 별도 타입 없이 GENRE 키워드로 저장")
    class DaeHakRoAsGenre {

        @Test
        @DisplayName("GENRE / 'DAEHAKRO' 로 저장 시도된다")
        void daehakro_savedAsGenre() throws Exception {
            searchKeywordInitializer.run(applicationArguments);

            verify(searchKeywordRepository)
                    .findByKeywordTypeAndKeyword(KeywordType.GENRE, GenreType.DAEHAKRO.name());
        }
    }

    // ────────────────────────────────────────────────────────────────
    // initFree
    // ────────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("initFree — 무료 키워드 초기화")
    class InitFree {

        @Test
        @DisplayName("KeywordType.FREE / '무료' 로 저장 시도된다")
        void free_savedCorrectly() throws Exception {
            searchKeywordInitializer.run(applicationArguments);

            verify(searchKeywordRepository)
                    .findByKeywordTypeAndKeyword(KeywordType.FREE, "무료");
        }
    }

    // ────────────────────────────────────────────────────────────────
    // initOversea
    // ────────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("initOversea — 해외 국가 키워드 초기화")
    class InitOversea {

        @Test
        @DisplayName("US·GB·EU·ETC 4개국이 OVERSEA 타입으로 저장 시도된다")
        void fourCountries_attempted() throws Exception {
            searchKeywordInitializer.run(applicationArguments);

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(searchKeywordRepository, times(4))
                    .findByKeywordTypeAndKeyword(eq(KeywordType.OVERSEA), captor.capture());

            assertThat(captor.getAllValues()).containsExactlyInAnyOrder(
                    CountryTag.US.name(),
                    CountryTag.GB.name(),
                    CountryTag.EU.name(),
                    CountryTag.ETC.name()
            );
        }

        @Test
        @DisplayName("ETC(기타) 키워드가 OVERSEA 목록에 포함된다")
        void etc_includedInOversea() throws Exception {
            searchKeywordInitializer.run(applicationArguments);

            verify(searchKeywordRepository)
                    .findByKeywordTypeAndKeyword(KeywordType.OVERSEA, CountryTag.ETC.name());
        }

        @Test
        @DisplayName("이미 존재하는 OVERSEA 키워드는 save를 호출하지 않는다")
        void existingOversea_doesNotSave() throws Exception {
            String usName = CountryTag.US.name();
            when(searchKeywordRepository.findByKeywordTypeAndKeyword(KeywordType.OVERSEA, usName))
                    .thenReturn(Optional.of(new SearchKeyword(KeywordType.OVERSEA, usName)));

            searchKeywordInitializer.run(applicationArguments);

            ArgumentCaptor<SearchKeyword> captor = ArgumentCaptor.forClass(SearchKeyword.class);
            verify(searchKeywordRepository, atLeast(1)).save(captor.capture());
            assertThat(captor.getAllValues().stream()
                    .filter(k -> k.getKeywordType() == KeywordType.OVERSEA)
                    .map(SearchKeyword::getKeyword)
                    .toList())
                    .doesNotContain(usName);
        }
    }

    // ────────────────────────────────────────────────────────────────
    // saveIfAbsent — soft-delete 포함 중복 방지
    // ────────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("saveIfAbsent — deleted 여부 무관 중복 저장 방지")
    class SaveIfAbsent {

        @Test
        @DisplayName("soft-delete된 항목이 존재해도 save를 호출하지 않는다")
        void softDeletedExists_doesNotSave() throws Exception {
            SearchKeyword deleted = new SearchKeyword(KeywordType.FREE, "무료");
            deleted.softDelete();
            when(searchKeywordRepository.findByKeywordTypeAndKeyword(KeywordType.FREE, "무료"))
                    .thenReturn(Optional.of(deleted));

            searchKeywordInitializer.run(applicationArguments);

            ArgumentCaptor<SearchKeyword> captor = ArgumentCaptor.forClass(SearchKeyword.class);
            verify(searchKeywordRepository, atLeast(1)).save(captor.capture());
            assertThat(captor.getAllValues().stream()
                    .filter(k -> k.getKeywordType() == KeywordType.FREE)
                    .map(SearchKeyword::getKeyword)
                    .toList())
                    .doesNotContain("무료");
        }

        @Test
        @DisplayName("DB에 없는 키워드는 새 SearchKeyword 엔티티를 save한다")
        void notExists_savesNewKeyword() throws Exception {
            searchKeywordInitializer.run(applicationArguments);

            ArgumentCaptor<SearchKeyword> captor = ArgumentCaptor.forClass(SearchKeyword.class);
            verify(searchKeywordRepository, atLeast(1)).save(captor.capture());

            List<String> savedKeywords = captor.getAllValues().stream()
                    .map(SearchKeyword::getKeyword).toList();
            assertThat(savedKeywords).contains("MUSICAL", "무료", "DAEHAKRO", "US");
        }
    }
}
