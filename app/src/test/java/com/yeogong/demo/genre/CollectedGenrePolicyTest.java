package com.yeogong.demo.genre;

import com.yeogong.demo.performance.Performance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CollectedGenrePolicyTest {

    private Performance performance(String kopisId, GenreType... types) {
        Performance performance = Performance.builder().kopisId(kopisId).title("t").build();
        performance.replaceGenres(java.util.Arrays.stream(types).map(GenreEntity::of).toList());
        return performance;
    }

    @Test
    @DisplayName("비수집 장르는 KOPIS 수집을 중단한 6개와 카테고리에서 뺀 실험창작극이고 null은 비수집이 아니다")
    void nonCollectedSet() {
        assertThat(CollectedGenrePolicy.NON_COLLECTED).containsExactlyInAnyOrder(
                GenreType.CLASSICAL, GenreType.KOREAN_TRADITIONAL, GenreType.POPULAR_MUSIC,
                GenreType.DANCE, GenreType.CIRCUS_MAGIC, GenreType.COMPLEX, GenreType.EXPERIMENTAL);
        assertThat(CollectedGenrePolicy.isNonCollected(GenreType.DANCE)).isTrue();
        assertThat(CollectedGenrePolicy.isNonCollected(GenreType.EXPERIMENTAL)).isTrue();
        assertThat(CollectedGenrePolicy.isNonCollected(GenreType.PLAY)).isFalse();
        assertThat(CollectedGenrePolicy.isNonCollected(null)).isFalse();
    }

    @Test
    @DisplayName("assertFreeNotSelected - FREE가 있으면 IllegalArgumentException, 없거나 null이면 통과")
    void assertFreeNotSelected() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> CollectedGenrePolicy.assertFreeNotSelected(List.of(GenreType.PLAY, GenreType.FREE)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("FREE");
        org.assertj.core.api.Assertions.assertThatCode(
                        () -> CollectedGenrePolicy.assertFreeNotSelected(List.of(GenreType.PLAY, GenreType.DAEHAKRO)))
                .doesNotThrowAnyException();
        org.assertj.core.api.Assertions.assertThatCode(() -> CollectedGenrePolicy.assertFreeNotSelected(null))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("syncFreeGenre - 최저가 0원이면 FREE를 붙이고(중복 없이), 아니면 떼며, 가격을 모르면 붙이지 않는다")
    void syncFreeGenre() {
        GenreEntity play = GenreEntity.of(GenreType.PLAY);
        GenreEntity free = GenreEntity.of(GenreType.FREE);

        assertThat(CollectedGenrePolicy.syncFreeGenre(List.of(play), 0L, () -> free)).containsExactly(play, free);
        assertThat(CollectedGenrePolicy.syncFreeGenre(List.of(play, free), 0L, () -> free)).containsExactly(play, free);
        assertThat(CollectedGenrePolicy.syncFreeGenre(List.of(play, free), 5000L, () -> free)).containsExactly(play);
        assertThat(CollectedGenrePolicy.syncFreeGenre(List.of(play, free), null, () -> free)).containsExactly(play);
    }

    @Test
    @DisplayName("collectedOnly — 비수집 장르를 뺀다")
    void collectedOnly() {
        assertThat(CollectedGenrePolicy.collectedOnly(List.of(GenreType.CLASSICAL, GenreType.MUSICAL, GenreType.COMPLEX)))
                .containsExactly(GenreType.MUSICAL);
    }

    @Test
    @DisplayName("assertSelectable - 비수집 장르가 하나라도 있으면 IllegalArgumentException, 수집 장르/빈 값/null은 통과")
    void assertSelectable() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> CollectedGenrePolicy.assertSelectable(List.of(GenreType.PLAY, GenreType.DANCE, GenreType.DANCE)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DANCE");
        org.assertj.core.api.Assertions.assertThatCode(
                        () -> CollectedGenrePolicy.assertSelectable(List.of(GenreType.PLAY, GenreType.FESTIVAL, GenreType.FREE)))
                .doesNotThrowAnyException();
        org.assertj.core.api.Assertions.assertThatCode(() -> CollectedGenrePolicy.assertSelectable(List.of()))
                .doesNotThrowAnyException();
        org.assertj.core.api.Assertions.assertThatCode(() -> CollectedGenrePolicy.assertSelectable(null))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("연결 저장 시 비수집 장르는 blocked=true, 수집 장르는 false로 들어간다")
    void blockedFlag_setByGenreType() {
        Performance performance = performance("K-1", GenreType.POPULAR_MUSIC, GenreType.FESTIVAL);

        assertThat(performance.getGenreAssociations())
                .extracting(ga -> ga.getGenre().getGenreType(), ga -> ga.isBlocked())
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(GenreType.POPULAR_MUSIC, true),
                        org.assertj.core.groups.Tuple.tuple(GenreType.FESTIVAL, false));
    }

    @Test
    @DisplayName("visibleGenres — blocked가 아닌 연결만 돌려준다 (KOPIS/창작자 공연 모두)")
    void visibleGenres() {
        assertThat(CollectedGenrePolicy.visibleGenres(performance("K-1", GenreType.POPULAR_MUSIC, GenreType.FESTIVAL)))
                .containsExactly(GenreType.FESTIVAL);
        assertThat(CollectedGenrePolicy.visibleGenres(performance("K-2", GenreType.CLASSICAL))).isEmpty();
        assertThat(CollectedGenrePolicy.visibleGenres(performance(null, GenreType.CLASSICAL, GenreType.PLAY)))
                .containsExactly(GenreType.PLAY);
    }

    @Test
    @DisplayName("FREE/DAEHAKRO도 다른 수집 장르와 똑같이 취급한다 - 다른 장르 유무와 무관하게 blocked=false")
    void freeAndDaehakro_treatedLikeCollected() {
        assertThat(CollectedGenrePolicy.visibleGenres(performance("K-1", GenreType.CLASSICAL, GenreType.FREE)))
                .containsExactly(GenreType.FREE);
        assertThat(CollectedGenrePolicy.visibleGenres(performance("K-2", GenreType.PLAY, GenreType.FREE)))
                .containsExactly(GenreType.PLAY, GenreType.FREE);
        assertThat(CollectedGenrePolicy.visibleGenres(performance(null, GenreType.CLASSICAL, GenreType.DAEHAKRO)))
                .containsExactly(GenreType.DAEHAKRO);
    }

    @Test
    @DisplayName("isDaeHakRo - 지역과 무관하게 장르에 DAEHAKRO가 있으면 대학로 공연이다")
    void isDaeHakRo_followsGenre() {
        assertThat(performance("PF1", GenreType.PLAY, GenreType.DAEHAKRO).isDaeHakRo()).isTrue();
        assertThat(performance(null, GenreType.DAEHAKRO).isDaeHakRo()).isTrue();
        assertThat(performance("PF1", GenreType.PLAY).isDaeHakRo()).isFalse();
    }
}
