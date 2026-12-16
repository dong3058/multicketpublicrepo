package com.yeogong.demo.performance.batch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KopisTicketLinkBackfillRunnerTest {

    @Mock private JdbcTemplate jdbcTemplate;
    @Mock private RestTemplate restTemplate;
    @Mock private KopisApiRateLimiter kopisApiRateLimiter;

    @InjectMocks private KopisTicketLinkBackfillRunner runner;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(runner, "serviceKey", "key");
        ReflectionTestUtils.setField(runner, "baseUrl", "http://kopis");
        ReflectionTestUtils.setField(runner, "executor", (Executor) Runnable::run);
        // 이미 채워진 링크 정리는 이 테스트 묶음의 주 관심사가 아니므로 기본은 대상 없음으로 둔다.
        givenSavedLinks();
    }

    /**
     * id → ticket_links 목록을 SELECT 결과로 돌려준다(RowMapper를 실제 ResultSet mock에 적용).
     * setUp()의 기본 호출(대상 없음)을 개별 테스트가 다시 불러 덮어쓰면 기본 스텁은 더 이상
     * 호출되지 않는다 — lenient로 그 경우의 "미사용 스텁" 엄격 검사만 비켜간다.
     */
    @SuppressWarnings("unchecked")
    private void givenSavedLinks(Object[]... rows) {
        lenient().when(jdbcTemplate.query(contains("ticket_links IS NOT NULL"), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    RowMapper<Object> mapper = invocation.getArgument(1);
                    List<Object> result = new ArrayList<>();
                    for (Object[] row : rows) {
                        ResultSet rs = mock(ResultSet.class);
                        when(rs.getLong("id")).thenReturn((Long) row[0]);
                        Array array = mock(Array.class);
                        when(array.getArray()).thenReturn((String[]) row[1]);
                        when(rs.getArray("ticket_links")).thenReturn(array);
                        result.add(mapper.mapRow(rs, 0));
                    }
                    return result;
                });
    }

    /** id → kopisId 목록을 SELECT 결과로 돌려준다(RowMapper를 실제 ResultSet mock에 적용). */
    @SuppressWarnings("unchecked")
    private void givenTargets(Object[]... rows) {
        when(jdbcTemplate.query(contains("ticket_links IS NULL"), any(RowMapper.class)))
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

    private void givenKopisRelates(String kopisId, String... urls) {
        StringBuilder relates = new StringBuilder();
        for (String url : urls) {
            relates.append("<relate><relatenm>n</relatenm><relateurl>").append(url).append("</relateurl></relate>");
        }
        String xml = "<dbs><db><relates>" + relates + "</relates></db></dbs>";
        when(restTemplate.getForEntity(contains("/pblprfr/" + kopisId), eq(byte[].class)))
                .thenReturn(ResponseEntity.ok(xml.getBytes(StandardCharsets.UTF_8)));
    }

    /** UPDATE에 넘긴 PreparedStatementSetter를 실제로 돌려 (배열 값, id)를 꺼낸다. */
    private List<Object[]> capturedUpdates(int count) throws Exception {
        ArgumentCaptor<PreparedStatementSetter> captor = ArgumentCaptor.forClass(PreparedStatementSetter.class);
        verify(jdbcTemplate, times(count)).update(contains("UPDATE performance"), captor.capture());
        List<Object[]> result = new ArrayList<>();
        for (PreparedStatementSetter setter : captor.getAllValues()) {
            PreparedStatement ps = mock(PreparedStatement.class);
            Connection connection = mock(Connection.class);
            when(ps.getConnection()).thenReturn(connection);
            ArgumentCaptor<Object[]> values = ArgumentCaptor.forClass(Object[].class);
            when(connection.createArrayOf(eq("text"), values.capture())).thenReturn(mock(Array.class));
            ArgumentCaptor<Long> id = ArgumentCaptor.forClass(Long.class);
            setter.setValues(ps);
            verify(ps).setLong(eq(2), id.capture());
            result.add(new Object[]{values.getValue(), id.getValue()});
        }
        return result;
    }

    @Test
    @DisplayName("KOPIS 상세의 예매처를 제외·우선순위 규칙대로 정리해 채운다")
    void fillsArrangedLinks() throws Exception {
        givenTargets(new Object[]{1L, "PF1"});
        givenKopisRelates("PF1",
                "https://tickets.interpark.com/1",
                "https://www.tmon.co.kr/2",
                "https://www.timeticket.co.kr/3",
                "https://www.sejongpac.or.kr/4");

        runner.run(null);

        List<Object[]> updates = capturedUpdates(1);
        assertThat((Object[]) updates.getFirst()[0]).containsExactly(
                "https://www.sejongpac.or.kr/4",
                "https://www.timeticket.co.kr/3",
                "https://tickets.interpark.com/1");
        assertThat(updates.getFirst()[1]).isEqualTo(1L);
    }

    @Test
    @DisplayName("상세 응답이 비어 있으면 빈 배열로 채운다")
    void emptyDetail_filledWithEmptyArray() throws Exception {
        givenTargets(new Object[]{2L, "PF2"});
        when(restTemplate.getForEntity(contains("/pblprfr/PF2"), eq(byte[].class)))
                .thenReturn(ResponseEntity.ok("<dbs></dbs>".getBytes(StandardCharsets.UTF_8)));

        runner.run(null);

        List<Object[]> updates = capturedUpdates(1);
        assertThat((Object[]) updates.getFirst()[0]).isEmpty();
    }

    @Test
    @DisplayName("상세 조회가 실패한 공연은 건드리지 않고 다음 공연을 계속 채운다")
    void failure_skipsAndContinues() throws Exception {
        givenTargets(new Object[]{3L, "PF3"}, new Object[]{4L, "PF4"});
        when(restTemplate.getForEntity(contains("/pblprfr/PF3"), eq(byte[].class)))
                .thenThrow(new ResourceAccessException("timeout"));
        givenKopisRelates("PF4", "https://ticket.yes24.com/1");

        runner.run(null);

        List<Object[]> updates = capturedUpdates(1);
        assertThat(updates.getFirst()[1]).isEqualTo(4L);
    }

    @Test
    @DisplayName("이미 채워진 ticket_links에서 제외 목록에 새로 걸린 링크만 KOPIS 재조회 없이 걷어낸다")
    void removesExcludedFromAlreadySavedLinks() throws Exception {
        givenTargets();
        givenSavedLinks(
                new Object[]{5L, new String[]{"https://www.gongki.com/1", "https://tickets.interpark.com/2"}},
                new Object[]{6L, new String[]{"https://ticket.yes24.com/3"}});

        runner.run(null);

        List<Object[]> updates = capturedUpdates(1);
        assertThat((Object[]) updates.getFirst()[0]).containsExactly("https://tickets.interpark.com/2");
        assertThat(updates.getFirst()[1]).isEqualTo(5L);
        verify(kopisApiRateLimiter, never()).acquire();
    }

    @Test
    @DisplayName("대상이 없으면 KOPIS를 호출하지도, 갱신하지도 않는다")
    void noTargets_doesNothing() throws Exception {
        givenTargets();

        runner.run(null);

        verify(jdbcTemplate, never()).update(anyString(), any(PreparedStatementSetter.class));
        verify(kopisApiRateLimiter, never()).acquire();
    }
}
