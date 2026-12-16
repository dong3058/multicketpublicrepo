package com.yeogong.demo.performance.repository;

import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.favorite.repository.FavoriteRepositoryAdvance;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.PerformanceSort;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AdvancePerformanceRepository#getPerformances}의 정렬(sort)·키셋 커서 동작을 검증한다.
 * keyword로 이 테스트가 만든 공연만 걸러 다른 데이터와 섞이지 않게 한다.
 */
@DataJpaTest
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvancePerformanceRepository.class, FavoriteRepositoryAdvance.class, BlockRepositoryAdvance.class,
        PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("AdvancePerformanceRepository — 목록 정렬/커서")
class AdvancePerformanceRepositorySortTest {

    private static final String KEYWORD = "정렬검증공연";

    @Autowired
    private TestEntityManager em;

    @Autowired
    private AdvancePerformanceRepository repository;

    @Test
    @DisplayName("sort를 안 보내면 시작일 가까운 순(IMMINENT)이다 - 등록 순서와 무관")
    void defaultSort_isImminent() {
        Performance late = persist("늦음", 30, null);
        Performance soon = persist("빠름", 2, null);
        Performance middle = persist("중간", 10, null);
        em.flush();
        em.clear();

        ResponsePerformanceDto result = repository.getPerformances(req(null, 0L, null, null), null);

        assertThat(ids(result)).containsExactly(soon.getId(), middle.getId(), late.getId());
        assertThat(result.getAppliedSort()).isEqualTo(PerformanceSort.IMMINENT);
    }

    @Test
    @DisplayName("IMMINENT - 응답의 cursorId/cursorStartDate로 다음 페이지를 이어 받으면 겹침 없이 끝까지 간다")
    void imminent_cursorPaging() {
        List<Long> expected = new ArrayList<>();
        for (int i = 1; i <= 12; i++) expected.add(persist("공연" + i, i, null).getId());
        em.flush();
        em.clear();

        ResponsePerformanceDto first = repository.getPerformances(req(PerformanceSort.IMMINENT, 0L, null, null), null);
        assertThat(first.getHasNext()).isTrue();
        assertThat(ids(first)).hasSize(10);

        ResponsePerformanceDto second = repository.getPerformances(
                req(PerformanceSort.IMMINENT, first.getCursorId(), first.getCursorStartDate(), null), null);
        assertThat(second.getHasNext()).isFalse();

        List<Long> all = new ArrayList<>(ids(first));
        all.addAll(ids(second));
        assertThat(all).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("IMMINENT - 시작일이 같은 공연은 id 오름차순으로 이어지고 커서 경계에서 빠지거나 겹치지 않는다")
    void imminent_sameStartDate_tieBrokenById() {
        LocalDateTime sameStart = LocalDateTime.now().plusDays(5).withNano(0);
        List<Long> expected = new ArrayList<>();
        for (int i = 0; i < 12; i++) expected.add(persistAt("동시" + i, sameStart, null).getId());
        em.flush();
        em.clear();

        ResponsePerformanceDto first = repository.getPerformances(req(PerformanceSort.IMMINENT, 0L, null, null), null);
        ResponsePerformanceDto second = repository.getPerformances(
                req(PerformanceSort.IMMINENT, first.getCursorId(), first.getCursorStartDate(), null), null);

        List<Long> all = new ArrayList<>(ids(first));
        all.addAll(ids(second));
        assertThat(all).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("LATEST - id 내림차순이고 cursorId로 이어진다")
    void latest_idDescWithCursor() {
        List<Long> created = new ArrayList<>();
        for (int i = 1; i <= 12; i++) created.add(persist("공연" + i, i, null).getId());
        em.flush();
        em.clear();

        ResponsePerformanceDto first = repository.getPerformances(req(PerformanceSort.LATEST, 0L, null, null), null);
        ResponsePerformanceDto second = repository.getPerformances(
                req(PerformanceSort.LATEST, first.getCursorId(), null, null), null);

        List<Long> all = new ArrayList<>(ids(first));
        all.addAll(ids(second));
        List<Long> expected = new ArrayList<>(created);
        Collections.reverse(expected);
        assertThat(all).containsExactlyElementsOf(expected);
        assertThat(first.getAppliedSort()).isEqualTo(PerformanceSort.LATEST);
    }

    @Test
    @DisplayName("PRICE_ASC - 가격 오름차순(가격 없음은 0원), 같은 가격은 id 오름차순")
    void priceAsc_ordersByPriceThenId() {
        Performance expensive = persist("비쌈", 1, 50_000L);
        Performance noPrice = persist("가격없음", 2, null);
        Performance cheap1 = persist("싼1", 3, 10_000L);
        Performance cheap2 = persist("싼2", 4, 10_000L);
        em.flush();
        em.clear();

        ResponsePerformanceDto result = repository.getPerformances(req(PerformanceSort.PRICE_ASC, 0L, null, null), null);

        assertThat(ids(result)).containsExactly(
                noPrice.getId(), cheap1.getId(), cheap2.getId(), expensive.getId());
    }

    @Test
    @DisplayName("PRICE_ASC - 응답의 cursorId/cursorPrice로 이어 받으면 같은 가격이 페이지 경계에 걸려도 겹침/누락이 없다")
    void priceAsc_cursorPaging_withTies() {
        List<Long> expected = new ArrayList<>();
        // 가격 5000이 8개, 20000이 4개 - 10번째 항목이 20000 묶음 안쪽에 걸린다
        for (int i = 0; i < 8; i++) expected.add(persist("싼" + i, 1 + i, 5_000L).getId());
        for (int i = 0; i < 4; i++) expected.add(persist("비싼" + i, 10 + i, 20_000L).getId());
        em.flush();
        em.clear();

        ResponsePerformanceDto first = repository.getPerformances(req(PerformanceSort.PRICE_ASC, 0L, null, null), null);
        assertThat(first.getCursorPrice()).isEqualTo(20_000L);
        ResponsePerformanceDto second = repository.getPerformances(
                req(PerformanceSort.PRICE_ASC, first.getCursorId(), null, first.getCursorPrice()), null);

        List<Long> all = new ArrayList<>(ids(first));
        all.addAll(ids(second));
        assertThat(all).containsExactlyElementsOf(expected);
        assertThat(second.getHasNext()).isFalse();
    }

    // ── 헬퍼 ────────────────────────────────────────────────────────────

    private Performance persist(String title, int startsInDays, Long price) {
        return persistAt(title, LocalDateTime.now().plusDays(startsInDays), price);
    }

    private Performance persistAt(String title, LocalDateTime start, Long price) {
        return em.persist(Performance.builder()
                .title(KEYWORD + " " + title)
                .venue_name("테스트 공연장")
                .area("서울특별시")
                .start_date(start)
                .end_date(start.plusDays(60))
                .isOpenRun(false)
                .price(price)
                .build());
    }

    private PerformancePageRequest req(PerformanceSort sort, Long cursorId, LocalDateTime cursorStartDate,
                                       Long cursorPrice) {
        PerformancePageRequest req = new PerformancePageRequest();
        if (sort != null) ReflectionTestUtils.setField(req, "sort", sort);
        ReflectionTestUtils.setField(req, "cursorId", cursorId);
        ReflectionTestUtils.setField(req, "cursorStartDate", cursorStartDate);
        ReflectionTestUtils.setField(req, "cursorPrice", cursorPrice);
        ReflectionTestUtils.setField(req, "keyword", KEYWORD);
        return req;
    }

    private List<Long> ids(ResponsePerformanceDto dto) {
        return dto.getPerformanceListDtoList().stream().map(PerformanceListDto::getId).toList();
    }
}
