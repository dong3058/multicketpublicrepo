package com.yeogong.demo.redis;

import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.repository.AutoCompleteDocument;
import com.yeogong.demo.performance.repository.AutoCompleteRedisRepo;
import com.yeogong.demo.redis.service.AutoCompleteRedisService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import redis.clients.jedis.exceptions.JedisDataException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AutoCompleteRedisService#search} — 저장소 분기와 RediSearch 쿼리 오류 처리.
 *
 * <p>원래 {@code PerformanceServiceTest}에 있던 Redis 예외 처리 테스트다. 멀티 모듈 분리로 자동완성 검색의 Redis
 * 호출과 예외 처리가 domain의 {@code PerformanceService}에서 infra의 이 서비스로 옮겨 오면서 함께 옮겼다.</p>
 */
@ExtendWith(MockitoExtension.class)
class AutoCompleteRedisServiceSearchTest {

    @Mock private AutoCompleteRedisRepo autoCompleteRedisRepo;
    @InjectMocks private AutoCompleteRedisService autoCompleteRedisService;

    @Test
    @DisplayName("performanceType이 없으면 국내·해외 전체 검색 메서드를 호출하고 문서를 도메인 값으로 바꿔 돌려준다")
    void withoutPerformanceType_searchesAllAndMapsToData() {
        AutoCompleteDocument doc = AutoCompleteDocument.from(
                new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE));
        when(autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("레미", "레미")).thenReturn(List.of(doc));

        List<AutoCompleteData> result = autoCompleteRedisService.search("레미", null);

        assertThat(result).extracting(AutoCompleteData::getRefId, AutoCompleteData::getTitle)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("1", "레미제라블"));
        verify(autoCompleteRedisRepo, never())
                .findByTitleTextSearchOrVenueTextSearchAndPerformanceType(anyString(), anyString(), eq(PerformanceType.PERFORMANCE));
    }

    @Test
    @DisplayName("performanceType이 지정되면 분기 전용 repository 메서드를 호출한다")
    void withPerformanceType_callsFilteredRepositoryMethod() {
        when(autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearchAndPerformanceType(
                "레미", "레미", PerformanceType.OVERSEA)).thenReturn(List.of());

        autoCompleteRedisService.search("레미", PerformanceType.OVERSEA);

        verify(autoCompleteRedisRepo, never()).findByTitleTextSearchOrVenueTextSearch(anyString(), anyString());
    }

    @Test
    @DisplayName("RediSearch 예약 문자 등으로 쿼리 문법이 깨지면(Syntax error) 빈 리스트를 반환한다")
    void redisSyntaxError_returnsEmptyList() {
        when(autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch(anyString(), anyString()))
                .thenThrow(new JedisDataException("Syntax error at offset 5 near '('"));

        assertThat(autoCompleteRedisService.search("레미(", null)).isEmpty();
    }

    @Test
    @DisplayName("Syntax error가 아닌 JedisDataException(ACL/BUSY 등)은 그대로 전파한다")
    void redisNonSyntaxDataException_isRethrown() {
        when(autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch(anyString(), anyString()))
                .thenThrow(new JedisDataException("BUSY Redis is busy running a script"));

        assertThatThrownBy(() -> autoCompleteRedisService.search("레미", null))
                .isInstanceOf(JedisDataException.class)
                .hasMessageContaining("BUSY");
    }

    @Test
    @DisplayName("레포지토리 프록시가 Syntax error를 InvalidDataAccessApiUsageException으로 감싸도 빈 리스트를 반환한다")
    void redisSyntaxErrorWrappedBySpring_returnsEmptyList() {
        when(autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch(anyString(), anyString()))
                .thenThrow(new InvalidDataAccessApiUsageException("Syntax error at offset 37 near 채",
                        new JedisDataException("Syntax error at offset 37 near 채")));

        assertThat(autoCompleteRedisService.search("채(", null)).isEmpty();
    }

    @Test
    @DisplayName("Spring 예외로 감싸진 Syntax error가 아닌 Redis 예외는 그대로 전파한다")
    void redisNonSyntaxWrappedBySpring_isRethrown() {
        when(autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch(anyString(), anyString()))
                .thenThrow(new InvalidDataAccessApiUsageException("BUSY Redis is busy running a script",
                        new JedisDataException("BUSY Redis is busy running a script")));

        assertThatThrownBy(() -> autoCompleteRedisService.search("레미", null))
                .isInstanceOf(InvalidDataAccessApiUsageException.class)
                .hasMessageContaining("BUSY");
    }
}
