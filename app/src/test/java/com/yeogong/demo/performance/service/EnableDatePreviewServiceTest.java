package com.yeogong.demo.performance.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yeogong.demo.holiday.HolidayInfo;
import com.yeogong.demo.holiday.PublicHolidayCalendar;
import com.yeogong.demo.performance.dto.request.EnableDatePreviewRequest;
import com.yeogong.demo.performance.dto.response.EnableDatePreviewItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("EnableDatePreviewService — 기간·요일·시각으로 회차 후보와 휴일 여부 계산")
class EnableDatePreviewServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    @Mock
    private PublicHolidayCalendar publicHolidayCalendar;

    @InjectMocks
    private EnableDatePreviewService service;

    private static EnableDatePreviewRequest request(String startDate, String endDate, String schedulesJson) throws Exception {
        String json = "{\"startDate\":\"" + startDate + "\",\"endDate\":\"" + endDate + "\",\"schedules\":" + schedulesJson + "}";
        return MAPPER.readValue(json, EnableDatePreviewRequest.class);
    }

    @Test
    @DisplayName("한 요일에 회차가 둘이면 같은 날짜에 시각별로 둘 다 나오고, 일시 오름차순이며 휴일 정보가 붙는다")
    void multipleTimesPerWeekday_areSortedAndAnnotated() throws Exception {
        // 2026-10-05(월)~2026-10-11(일), 월(1)+토(32) 19:30, 월(1) 14:00
        EnableDatePreviewRequest req = request("2026-10-05", "2026-10-11",
                "[{\"dayMask\":33,\"time\":\"19:30:00\"},{\"dayMask\":1,\"time\":\"14:00:00\"}]");
        when(publicHolidayCalendar.check(any(LocalDate.class))).thenAnswer(inv -> {
            LocalDate d = inv.getArgument(0);
            return d.equals(LocalDate.of(2026, 10, 10)) ? new HolidayInfo(true, "주말") : new HolidayInfo(false, null);
        });

        List<EnableDatePreviewItem> result = service.preview(req);

        assertThat(result).extracting(EnableDatePreviewItem::enableDate).containsExactly(
                LocalDateTime.of(2026, 10, 5, 14, 0),
                LocalDateTime.of(2026, 10, 5, 19, 30),
                LocalDateTime.of(2026, 10, 10, 19, 30));
        assertThat(result.get(0).isHoliday()).isFalse();
        assertThat(result.get(2).isHoliday()).isTrue();
        assertThat(result.get(2).holidayName()).isEqualTo("주말");
    }

    @Test
    @DisplayName("종료일이 시작일보다 앞이면 예외")
    void endBeforeStart_throws() throws Exception {
        EnableDatePreviewRequest req = request("2026-10-11", "2026-10-05", "[{\"dayMask\":1,\"time\":\"19:30:00\"}]");

        assertThatThrownBy(() -> service.preview(req)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("기간이 366일을 넘으면 예외")
    void rangeTooLong_throws() throws Exception {
        EnableDatePreviewRequest req = request("2026-01-01", "2027-01-03", "[{\"dayMask\":1,\"time\":\"19:30:00\"}]");

        assertThatThrownBy(() -> service.preview(req)).isInstanceOf(IllegalArgumentException.class);
    }
}
