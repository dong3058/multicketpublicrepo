package com.yeogong.demo.redis;

import com.redis.om.spring.client.RedisModulesClient;
import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.AutoCompleteRedisRepo;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.redis.service.AutoCompleteRedisService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import redis.clients.jedis.search.RediSearchCommands;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * 앱이 떠 있는 동안 redis 컨테이너만 새로 만들어져 autoCompleteDataIdx가 사라진 상황에서,
 * 자정 배치(uploadAutoCompleteData) 한 번으로 인덱스가 WITHSUFFIXTRIE 포함으로 다시 생기고
 * 적재한 데이터가 검색되는지 확인한다. 실제 로컬 Redis(RediSearch) 필요.
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
class AutoCompleteIndexSelfHealTest {

    private static final String INDEX_NAME = "autoCompleteDataIdx";

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private AutoCompleteRedisService autoCompleteRedisService;
    @Autowired private AutoCompleteRedisRepo autoCompleteRedisRepo;
    @Autowired private RedisModulesClient redisModulesClient;

    @Test
    void midnightBatch_recreatesMissingIndexWithSuffixTrie() throws InterruptedException {
        RediSearchCommands search = redisModulesClient.clientForSearch();
        search.ftDropIndex(INDEX_NAME);
        assertThat(search.ftList()).doesNotContain(INDEX_NAME);

        when(advancePerformanceRepository.findAllForAutoComplete()).thenReturn(List.of(
                new AutoCompleteData("1", "라이온 킹", "샤롯데씨어터", PerformanceType.PERFORMANCE)));
        when(overseaAdvanceRepository.findAllForAutoComplete()).thenReturn(List.of());

        autoCompleteRedisService.uploadAutoCompleteData();
        Thread.sleep(1000);

        assertThat(search.ftList()).contains(INDEX_NAME);
        assertThat(search.ftInfo(INDEX_NAME).get("attributes").toString()).contains("WITHSUFFIXTRIE");
        assertThat(autoCompleteRedisRepo.findByTitleTextSearch("라이온킹")).hasSize(1);
    }
}
