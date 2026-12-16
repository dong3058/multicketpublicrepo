package com.yeogong.demo.keyword;

import com.yeogong.demo.admin.dto.KeywordType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SearchKeywordServiceTest {

    @Mock private SearchKeywordCacheService searchKeywordCacheService;
    @InjectMocks private SearchKeywordService searchKeywordService;

    private Map<KeywordType, List<String>> redisResult() {
        Map<KeywordType, List<String>> map = new EnumMap<>(KeywordType.class);
        map.put(KeywordType.GENRE, List.of("뮤지컬", "연극"));
        map.put(KeywordType.FREE,  List.of("무료"));
        return map;
    }

    private Map<KeywordType, List<String>> redisResultWithOversea() {
        Map<KeywordType, List<String>> map = redisResult();
        map.put(KeywordType.OVERSEA, List.of("United States Of America", "Great Britain", "Mexico", "etc"));
        return map;
    }

    @Nested
    @DisplayName("getAllKeywords — L1 캐시 위임")
    class Delegation {

        @Test
        @DisplayName("Redis 결과를 그대로 반환한다")
        void delegatesToRedis() {
            Map<KeywordType, List<String>> expected = redisResult();
            when(searchKeywordCacheService.getAllKeywords()).thenReturn(expected);

            assertThat(searchKeywordService.getAllKeywords()).isEqualTo(expected);
        }

        @Test
        @DisplayName("Redis에 OVERSEA가 포함되어 있으면 그대로 반환한다")
        void overseaFromRedis_returnedAsIs() {
            when(searchKeywordCacheService.getAllKeywords()).thenReturn(redisResultWithOversea());

            Map<KeywordType, List<String>> result = searchKeywordService.getAllKeywords();

            assertThat(result).containsKey(KeywordType.OVERSEA);
            assertThat(result.get(KeywordType.OVERSEA))
                    .containsExactly("United States Of America","Great Britain", "Mexico", "etc");
        }

        @Test
        @DisplayName("Redis에 OVERSEA가 없으면 결과에도 OVERSEA가 없다")
        void noOverseaInRedis_notInResult() {
            when(searchKeywordCacheService.getAllKeywords()).thenReturn(redisResult());

            assertThat(searchKeywordService.getAllKeywords()).doesNotContainKey(KeywordType.OVERSEA);
        }

        @Test
        @DisplayName("Redis가 빈 결과를 반환하면 빈 map을 반환한다")
        void emptyRedis_returnsEmptyMap() {
            when(searchKeywordCacheService.getAllKeywords()).thenReturn(new EnumMap<>(KeywordType.class));

            assertThat(searchKeywordService.getAllKeywords()).isEmpty();
        }
    }

    @Nested
    @DisplayName("getAllKeywords — Redis 결과 포함 검증")
    class KeywordPreservation {

        @Test
        @DisplayName("Redis에서 가져온 GENRE·FREE 키워드가 그대로 유지된다")
        void redisKeywordsPreserved() {
            when(searchKeywordCacheService.getAllKeywords()).thenReturn(redisResultWithOversea());

            Map<KeywordType, List<String>> result = searchKeywordService.getAllKeywords();

            assertThat(result.get(KeywordType.GENRE)).containsExactly("뮤지컬", "연극");
            assertThat(result.get(KeywordType.FREE)).containsExactly("무료");
        }

        @Test
        @DisplayName("OVERSEA 목록의 마지막은 etc이다")
        void overseaLastItemIsEtc() {
            when(searchKeywordCacheService.getAllKeywords()).thenReturn(redisResultWithOversea());

            List<String> oversea = searchKeywordService.getAllKeywords().get(KeywordType.OVERSEA);

            assertThat(oversea.get(oversea.size() - 1)).isEqualTo("etc");
        }
    }
}
