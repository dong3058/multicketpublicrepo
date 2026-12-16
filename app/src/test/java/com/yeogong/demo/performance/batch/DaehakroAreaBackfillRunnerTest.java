package com.yeogong.demo.performance.batch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DaehakroAreaBackfillRunnerTest {

    @Mock private JdbcTemplate jdbcTemplate;
    @Mock private RestTemplate restTemplate;
    @Mock private KopisApiRateLimiter kopisApiRateLimiter;

    @InjectMocks private DaehakroAreaBackfillRunner runner;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(runner, "serviceKey", "key");
        ReflectionTestUtils.setField(runner, "baseUrl", "http://kopis");
    }

    /** id → kopisId 목록을 SELECT 결과로 돌려준다(RowMapper를 실제 ResultSet mock에 적용). */
    @SuppressWarnings("unchecked")
    private void givenTargets(Object[]... rows) throws Exception {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq("DAEHAKRO"), eq("DAEHAKRO")))
                .thenAnswer(invocation -> {
                    RowMapper<Object> mapper = invocation.getArgument(1);
                    List<Object> result = new ArrayList<>();
                    for (Object[] row : rows) {
                        ResultSet rs = mock(ResultSet.class);
                        when(rs.getLong("id")).thenReturn((Long) row[0]);
                        when(rs.getString("kopis_id")).thenReturn((String) row[1]);
                        result.add(mapper.mapRow(rs, 0));
                    }
                    return result;
                });
    }

    private void givenKopisArea(String kopisId, String area) {
        String xml = "<dbs><db><area>" + area + "</area></db></dbs>";
        when(restTemplate.getForEntity(contains("/pblprfr/" + kopisId), eq(byte[].class)))
                .thenReturn(ResponseEntity.ok(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private void verifyUpdated(long id, String area, String region) {
        verify(jdbcTemplate).update(contains("UPDATE performance"), eq(area), eq(region), eq(id));
    }

    @Test
    @DisplayName("KOPIS 공연은 상세 API의 지역명으로 area/region을 다시 채운다")
    void kopisPerformance_filledFromDetail() throws Exception {
        givenTargets(new Object[]{1L, "PF1"}, new Object[]{2L, "PF2"});
        givenKopisArea("PF1", "서울특별시");
        givenKopisArea("PF2", "전라남도");

        runner.run(null);

        verifyUpdated(1L, "SEOUL", "SEOUL");
        verifyUpdated(2L, "JEONNAM", "GWANGJU_JEONNAM");
    }

    @Test
    @DisplayName("창작자 공연(kopis_id 없음)은 KOPIS를 호출하지 않고 서울로 채운다")
    void creatorPerformance_filledWithSeoul() throws Exception {
        givenTargets(new Object[]{3L, null});

        runner.run(null);

        verifyUpdated(3L, "SEOUL", "SEOUL");
        verify(restTemplate, never()).getForEntity(anyString(), eq(byte[].class));
    }

    @Test
    @DisplayName("KOPIS 상세 조회가 실패하면 ETC로 둔다")
    void kopisFailure_fallsBackToEtc() throws Exception {
        givenTargets(new Object[]{4L, "PF4"});
        when(restTemplate.getForEntity(anyString(), eq(byte[].class)))
                .thenThrow(new ResourceAccessException("timeout"));

        runner.run(null);

        verifyUpdated(4L, "ETC", "ETC");
    }

    @Test
    @DisplayName("대상이 없으면 아무것도 갱신하지 않는다")
    void noTargets_doesNothing() throws Exception {
        givenTargets();

        runner.run(null);

        verify(jdbcTemplate, never()).update(anyString(), any(), any(), any());
        verify(kopisApiRateLimiter, never()).acquire();
    }
}
