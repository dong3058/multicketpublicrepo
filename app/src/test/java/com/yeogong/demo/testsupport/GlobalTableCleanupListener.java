package com.yeogong.demo.testsupport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

import javax.sql.DataSource;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 테스트 클래스가 끝날 때마다 도메인 테이블을 전부 비운다.
 *
 * <p>test 프로파일은 스키마 drop 레이스(컨텍스트 캐시 evict → create-drop이 DROP → 같은 물리 DB를 보는
 * 다른 컨텍스트가 relation does not exist로 깨짐)를 막으려고 {@code ddl-auto: update}로 바꿔, 어떤
 * 컨텍스트가 닫혀도 스키마가 사라지지 않는다. 그 대가로 "컨텍스트가 바뀌면 테이블도 항상 비어있다"는
 * 예전 암묵적 가정이 깨진다 — {@code @Transactional} 롤백 없이 실제로 커밋하는 {@code @SpringBootTest}가
 * 남긴 행이 스위트 끝까지 쌓여, 뒤에 도는 다른 클래스의 "테이블 전체" 집계·블랑킷 삭제를 깨뜨렸다
 * (performance/orders FK 위반, genre_type·email 유니크 충돌, COUNT(*) 불일치 등).
 *
 * <p>클래스 하나가 끝날 때마다 도메인 테이블을 전부 TRUNCATE해 그 가정을 데이터 레벨에서 되살린다.
 * {@code META-INF/spring.factories}로 등록해 Spring이 모든 테스트 클래스에 자동으로 적용하므로,
 * 테스트 파일 하나하나에 cleanup을 손으로 넣을 필요가 없다.
 */
public class GlobalTableCleanupListener implements TestExecutionListener, Ordered {

    private static final Logger log = LoggerFactory.getLogger(GlobalTableCleanupListener.class);

    // genre는 GenreInitializer가 앱 기동 시 채우는 고정 카탈로그라 비우지 않는다 — 다시 채워주는 주체가
    // 없으면 캐시된 컨텍스트를 재사용하는 다음 클래스가 장르 없이 시작하게 된다.
    private static final List<String> EXCLUDED_TABLES = List.of("genre");

    // batch_*는 Spring Batch 메타 테이블(KopisDailyJobRestartIntegrationTest가 직접 생성), 이 작업과
    // 무관한 별개 이슈(BatchJobAdminServiceIntegrationTest)가 걸려있어 건드리지 않는다.
    private static final List<String> EXCLUDED_PREFIXES = List.of("batch_", "databasechangelog");

    @Override
    public void afterTestClass(TestContext testContext) {
        // JUnit5은 @Nested 클래스마다 afterAll(afterTestClass)을 따로 부른다 — 같은 컨텍스트를 공유하는
        // 중첩 클래스 수만큼 TRUNCATE가 중복 실행되면 느려지므로(이 TRUNCATE 자체가 테이블이 많아 수 초
        // 걸린다), 최상위 클래스가 끝났을 때 딱 한 번만 정리한다.
        if (testContext.getTestClass().getEnclosingClass() != null) {
            return;
        }

        DataSource dataSource;
        try {
            dataSource = testContext.getApplicationContext().getBean(DataSource.class);
        } catch (Exception e) {
            return; // DataSource가 없는 컨텍스트(순수 단위테스트 등)는 정리할 것이 없다.
        }

        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        List<String> tables = jdbcTemplate.queryForList(
                        "SELECT table_name FROM information_schema.tables "
                                + "WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'",
                        String.class).stream()
                .filter(name -> !EXCLUDED_TABLES.contains(name))
                .filter(name -> EXCLUDED_PREFIXES.stream().noneMatch(name::startsWith))
                .collect(Collectors.toList());

        if (tables.isEmpty()) {
            return;
        }

        try {
            jdbcTemplate.execute("TRUNCATE TABLE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE");
        } catch (Exception e) {
            log.warn("테스트 클래스 종료 후 테이블 정리 실패 — 다음 클래스에서 leftover 데이터로 인한 " +
                    "실패가 날 수 있음: {}", e.getMessage());
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
