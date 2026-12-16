package com.yeogong.demo.performance.overseas.repository;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.performance.overseas.dto.OverseaPerformanceListDto;
import com.yeogong.demo.performance.overseas.dto.OverseaResponseDto;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 해외 공연 목록이 응답으로 다음 페이지용 커서(cursorId/cursorStartDate)를 내려주고, 그 값을 그대로 다시
 * 보내면 겹침/누락 없이 이어지는지 확인한다. keyword로 이 테스트가 만든 공연만 걸러낸다.
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
@Transactional
class OverseaAdvanceRepositoryCursorTest {

    private static final String KEYWORD = "OverseaCursorTestShow";

    @MockBean private KopisScheduler kopisScheduler;

    @Autowired private OverseaPerformanceGroupRepository overseaPerformanceGroupRepository;
    @Autowired private OverseaAdvanceRepository overseaAdvanceRepository;

    private OverseaPerformanceGroup save(int index, LocalDate startDate) {
        return overseaPerformanceGroupRepository.save(OverseaPerformanceGroup.builder()
                .groupKey("E:tm-cursor-" + index + "-" + startDate)
                .ticketmasterId("tm-cursor-" + index + "-" + startDate)
                .name(KEYWORD + " " + index)
                .genreId("genre")
                .url("https://example.com")
                .imageUrl("https://example.com/img.png")
                .city("Seoul")
                .startDate(startDate)
                .eventCount(1)
                .build());
    }

    private OverseaPageRequest request(Long cursorId, LocalDate cursorStartDate) {
        OverseaPageRequest request = new OverseaPageRequest();
        request.setKeyword(KEYWORD);
        request.setCursorId(cursorId);
        request.setCursorStartDate(cursorStartDate);
        return request;
    }

    private List<Long> ids(OverseaResponseDto dto) {
        return dto.getPerformances().stream().map(OverseaPerformanceListDto::getId).toList();
    }

    @Test
    @DisplayName("응답의 cursorId/cursorStartDate는 마지막 항목의 값이다")
    void response_carriesLastItemCursor() {
        LocalDate base = LocalDate.of(2031, 1, 1);
        OverseaPerformanceGroup older = save(1, base);
        OverseaPerformanceGroup newer = save(2, base.plusDays(5));

        OverseaResponseDto result = overseaAdvanceRepository.getPerformances(request(0L, null), null);

        // 시작일 내림차순이라 마지막 항목은 더 이른 공연
        assertThat(ids(result)).containsExactly(newer.getId(), older.getId());
        assertThat(result.getCursorId()).isEqualTo(older.getId());
        assertThat(result.getCursorStartDate()).isEqualTo(base);
    }

    @Test
    @DisplayName("응답 커서를 그대로 다시 보내면 12건이 겹침/누락 없이 시작일 내림차순으로 이어진다")
    void responseCursor_pagesWithoutOverlap() {
        List<Long> expected = new ArrayList<>();
        // 같은 시작일 3건(동점) 포함 — id 내림차순으로 이어져야 한다
        LocalDate base = LocalDate.of(2032, 1, 1);
        List<OverseaPerformanceGroup> saved = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            saved.add(save(i, base.plusDays(i / 3)));
        }
        saved.sort((a, b) -> {
            int byDate = b.getStartDate().compareTo(a.getStartDate());
            return byDate != 0 ? byDate : Long.compare(b.getId(), a.getId());
        });
        saved.forEach(p -> expected.add(p.getId()));

        OverseaResponseDto first = overseaAdvanceRepository.getPerformances(request(0L, null), null);
        assertThat(first.getHasNext()).isTrue();
        assertThat(ids(first)).hasSize(10);

        OverseaResponseDto second = overseaAdvanceRepository.getPerformances(
                request(first.getCursorId(), first.getCursorStartDate()), null);
        assertThat(second.getHasNext()).isFalse();

        List<Long> all = new ArrayList<>(ids(first));
        all.addAll(ids(second));
        assertThat(all).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("결과가 비어 있으면 커서는 둘 다 null이다")
    void emptyResult_cursorsAreNull() {
        OverseaPageRequest request = new OverseaPageRequest();
        request.setKeyword("no-such-oversea-performance-keyword-" + System.nanoTime());

        OverseaResponseDto result = overseaAdvanceRepository.getPerformances(request, null);

        assertThat(result.getPerformances()).isEmpty();
        assertThat(result.getCursorId()).isNull();
        assertThat(result.getCursorStartDate()).isNull();
    }
}
