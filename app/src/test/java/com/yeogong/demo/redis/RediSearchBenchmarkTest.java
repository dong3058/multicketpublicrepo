package com.yeogong.demo.redis;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.repository.AutoCompleteDocument;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.AutoCompleteRedisRepo;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.LongStream;

/**
 * RediSearch 1,000건 기준 검색 성능 벤치마크.
 * 실행 전제: application-test.yaml 기준 Redis Stack이 localhost:6379에서 실행 중이어야 합니다.
 *
 * 결과는 @AfterAll 에서 표로 일괄 출력됩니다.
 *
 *
 * 벤치 마킹 테스트 결과
 *
 * 대충 suffix가 이기는게 맞긴한대 검색 패턴이  중간자도 포함될수있다고 판단되서 그냥 fts로 두기로함.
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RediSearchBenchmarkTest {

    private static final int SAMPLE_SIZE = 1_000;
    private static final int WARMUP      = 10;
    private static final int ITERATIONS  = 100;

    @MockBean private KopisScheduler               kopisScheduler;
    @MockBean private AdvancePerformanceRepository  advancePerformanceRepository;
    @Autowired private AutoCompleteRedisRepo        autoCompleteRedisRepo;

    /** 각 @Test 결과를 누적하여 @AfterAll 에서 표로 일괄 출력 */
    private final List<Row> rows = new ArrayList<>();

    // ── 샘플 데이터 ──────────────────────────────────────────────────────────

    private static final String[] BASE_TITLES = {
        "레미제라블", "캣츠", "위키드", "오페라의유령", "맘마미아",
        "시카고", "해밀턴", "라이온킹", "빌리엘리어트", "노트르담의꼽추",
        "엘리자벳", "모차르트", "드라큘라", "명성황후", "젠틀맨스가이드",
        "스웨니토드", "인투더우즈", "선셋대로", "렌트", "미스사이공"
    };
    private static final String[] VENUES = {
        "예술의전당", "블루스퀘어", "샤롯데씨어터", "LG아트센터", "세종문화회관",
        "국립극장", "충무아트센터", "두산아트센터", "광림아트센터", "드림아트센터"
    };

    // ── 생애주기 ──────────────────────────────────────────────────────────────

    @BeforeAll
    void seedData() throws InterruptedException {
        autoCompleteRedisRepo.deleteAll();
        List<AutoCompleteData> data = new ArrayList<>(SAMPLE_SIZE);
        for (int i = 0; i < SAMPLE_SIZE; i++) {
            String title = BASE_TITLES[i % BASE_TITLES.length] + (i / BASE_TITLES.length + 1);
            String venue = VENUES[i % VENUES.length];
            data.add(new AutoCompleteData(String.valueOf(i + 1), title, venue, PerformanceType.PERFORMANCE));
        }
        autoCompleteRedisRepo.saveAll(data.stream().map(AutoCompleteDocument::from).toList());
        System.out.printf("[Benchmark] %d건 저장 완료 — RediSearch 인덱싱 대기(2s)...%n", SAMPLE_SIZE);
        Thread.sleep(2_000);
    }

    @AfterAll
    void printResultsAndCleanup() {
        printTable();
        autoCompleteRedisRepo.deleteAll();
    }

    // ── 벤치마크 케이스 ───────────────────────────────────────────────────────

    @Test @Order(1) @DisplayName("title prefix '레미' (~50건)")
    void t1() { rows.add(bench("title '레미'",
            () -> autoCompleteRedisRepo.findByTitleTextSearch("레미"))); }

    @Test @Order(2) @DisplayName("venue prefix '예술' (~100건)")
    void t2() { rows.add(bench("venue '예술'",
            () -> autoCompleteRedisRepo.findByVenueTextSearch("예술"))); }

    @Test @Order(3) @DisplayName("title OR venue '레' (대량)")
    void t3() { rows.add(bench("OR '레'",
            () -> autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("레", "레"))); }

    @Test @Order(4) @DisplayName("miss — 0건")
    void t4() { rows.add(bench("miss",
            () -> autoCompleteRedisRepo.findByTitleTextSearch("ZZZZZ없는공연"))); }

    @Test @Order(5) @DisplayName("exact '위키드1' (단건)")
    void t5() { rows.add(bench("exact '위키드1'",
            () -> autoCompleteRedisRepo.findByTitleTextSearch("위키드1"))); }

    @Test @Order(6) @DisplayName("1글자 prefix '가'")
    void t6() { rows.add(bench("prefix '가'",
            () -> autoCompleteRedisRepo.findByTitleTextSearch("가"))); }

    @Test @Order(7) @DisplayName("count() — 총 건수 검증")
    void t7() {
        long count = autoCompleteRedisRepo.count();
        rows.add(Row.countRow(count));
        Assertions.assertEquals(SAMPLE_SIZE, count);
    }

    // ── 측정 ─────────────────────────────────────────────────────────────────

    private Row bench(String label, Supplier<List<?>> query) {
        for (int i = 0; i < WARMUP; i++) query.get();

        long[] ms = new long[ITERATIONS];
        int hits = 0;
        for (int i = 0; i < ITERATIONS; i++) {
            long t = System.nanoTime();
            List<?> r = query.get();
            ms[i] = (System.nanoTime() - t) / 1_000_000;
            if (i == 0) hits = r.size();
        }
        Arrays.sort(ms);
        double avg = (double) LongStream.of(ms).sum() / ITERATIONS;
        int n = ITERATIONS;
        return new Row(label, hits, ms[0], avg,
                ms[(int)(n * 0.50)], ms[(int)(n * 0.95)], ms[(int)(n * 0.99)], ms[n - 1]);
    }

    // ── 결과 레코드 ───────────────────────────────────────────────────────────

    private record Row(String label, long hits,
                       long min, double avg, long p50, long p95, long p99, long max) {
        static Row countRow(long total) {
            return new Row("count()", total, -1, -1, -1, -1, -1, -1);
        }
        boolean isCount() { return min < 0; }
    }

    // ── 표 출력 ───────────────────────────────────────────────────────────────

    /**
     * 한글은 터미널에서 2칸 너비이므로 String.format("%-Ns",…) 만으로는 정렬이 틀어진다.
     * codePoint 기반으로 실제 표시 너비를 계산해 패딩한다.
     *
     * 열 구성 (셀 내부 콘텐츠 너비, 좌우 공백 각 1칸 포함):
     *   label  : labelW + 2
     *   hits   : 7   (" %5d "  → 1+5+1)
     *   min    : 9   (" %5dms " → 1+5+2+1)
     *   avg    : 11  (" %7.1fms " → 1+7+2+1)
     *   p50    : 9
     *   p95    : 9
     *   max    : 9
     *
     * 예상 출력:
     * ┌────────────────────┬───────┬─────────┬───────────┬─────────┬─────────┬─────────┐
     * │ RediSearch 벤치마크 결과 ...                                                     │
     * ├────────────────────┼───────┼─────────┼───────────┼─────────┼─────────┼─────────┤
     * │ 케이스             │  hits │     min │       avg │     p50 │     p95 │     max │
     * ├────────────────────┼───────┼─────────┼───────────┼─────────┼─────────┼─────────┤
     * │ title '레미'       │    10 │    2ms  │    3.5ms  │    3ms  │    6ms  │   12ms  │
     * │ ...                │   ... │   ...   │    ...    │   ...   │   ...   │   ...   │
     * └────────────────────┴───────┴─────────┴───────────┴─────────┴─────────┴─────────┘
     */
    private void printTable() {
        // 레이블 열의 최대 표시 너비 결정
        int labelW = rows.stream()
                .mapToInt(r -> dw(r.label()))
                .max().orElse(8) + 2;

        // 각 열의 셀 내부 콘텐츠 너비 (좌우 공백 포함, 테두리 │ 제외)
        int CW_LABEL = labelW + 2;  // " " + label + " "
        int CW_HITS  = 7;           // " %5d "
        int CW_MS    = 9;           // " %5dms "  (= 1+5+2+1)
        int CW_AVG   = 11;          // " %7.1fms " (= 1+7+2+1)

        // 구분선 조각
        String hl = "─".repeat(CW_LABEL);
        String hh = "─".repeat(CW_HITS);
        String hm = "─".repeat(CW_MS);
        String ha = "─".repeat(CW_AVG);

        String top = "┌" + hl + "┬" + hh + "┬" + hm + "┬" + ha + "┬" + hm + "┬" + hm + "┬" + hm + "┐";
        String mid = "├" + hl + "┼" + hh + "┼" + hm + "┼" + ha + "┼" + hm + "┼" + hm + "┼" + hm + "┤";
        String bot = "└" + hl + "┴" + hh + "┴" + hm + "┴" + ha + "┴" + hm + "┴" + hm + "┴" + hm + "┘";

        // 타이틀 셀 내부 너비 = top의 Java 문자 수 - 2 (││) - 2 (양쪽 공백) = top.length() - 4
        // ─ 나 ┌ 같은 박스 문자는 Java에서 모두 char 1개이고 터미널에서 1칸 표시
        int titleW = top.length() - 4;  // "│ %s │" 에서 %s 가 채울 Java 문자 수

        System.out.println();
        System.out.println(top);

        // 타이틀 행 (ASCII only → %-Ns 패딩 안전)
        String title = String.format(
                "RediSearch 1,000건 벤치마크  |  샘플 %,d건  |  워밍업 %d회  |  측정 %d회",
                SAMPLE_SIZE, WARMUP, ITERATIONS);
        System.out.printf("│ %-" + titleW + "s │%n", title);

        System.out.println(mid);

        // 헤더 행 (숫자 열 이름은 ASCII only → %Ns 패딩 안전)
        System.out.printf("│ %s │ %5s │ %7s │ %9s │ %7s │ %7s │ %7s │%n",
                pad("케이스", labelW), "hits", "min", "avg", "p50", "p95", "max");

        System.out.println(mid);

        // 데이터 행
        for (Row r : rows) {
            String lbl = pad(r.label(), labelW);
            if (r.isCount()) {
                System.out.printf("│ %s │ %5d │ %7s │ %9s │ %7s │ %7s │ %7s │%n",
                        lbl, r.hits(), "-", "-", "-", "-", "-");
            } else {
                System.out.printf("│ %s │ %5d │ %5dms │ %7.1fms │ %5dms │ %5dms │ %5dms │%n",
                        lbl, r.hits(),
                        r.min(), r.avg(), r.p50(), r.p95(), r.max());
            }
        }

        System.out.println(bot);
        System.out.println();
    }

    // ── 한글 너비 보정 유틸 ───────────────────────────────────────────────────

    /** 문자열의 터미널 표시 너비 (한글·한자 = 2, 나머지 = 1) */
    private static int dw(String s) {
        return s.codePoints().map(cp -> isWide(cp) ? 2 : 1).sum();
    }

    /** 표시 너비 targetW 가 되도록 오른쪽에 공백 패딩 */
    private static String pad(String s, int targetW) {
        int spaces = targetW - dw(s);
        return s + " ".repeat(Math.max(0, spaces));
    }

    private static boolean isWide(int cp) {
        return (cp >= 0x1100 && cp <= 0x115F)   // Hangul Jamo
            || (cp >= 0xAC00 && cp <= 0xD7A3)   // Hangul Syllables
            || (cp >= 0x3000 && cp <= 0x303F)   // CJK Symbols
            || (cp >= 0x4E00 && cp <= 0x9FFF)   // CJK Unified Ideographs
            || (cp >= 0xFF00 && cp <= 0xFFEF);  // Fullwidth Forms
    }
}
