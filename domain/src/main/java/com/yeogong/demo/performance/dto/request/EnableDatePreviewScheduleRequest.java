package com.yeogong.demo.performance.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalTime;

// 회차 후보 미리보기(POST /creator/enable-dates/preview) 전용 요일·시각 입력. 아무것도 저장하지 않는
// 계산 입력이며, 일반 공연·오픈런 시즌 모두 이 결과에서 회차를 골라 enableDates로 등록한다.
@Getter
@NoArgsConstructor
@Schema(description = "회차 후보 미리보기 요일·시각 스케줄 항목")
public class EnableDatePreviewScheduleRequest implements WeekdaySchedule {

    // 요일 7개(MON~SUN) 비트를 전부 합한 값이 127(=1+2+4+8+16+32+64)이라 1~127만 유효하다.
    @NotNull
    @Min(1)
    @Max(127)
    @Schema(description = "이 시간이 적용되는 요일 bitmask. MON=1,TUE=2,WED=4,THU=8,FRI=16,SAT=32,SUN=64 (예: 화+목=10). 1~127만 유효",
            example = "10")
    private Integer dayMask;

    // 문자열("19:30:00"/"19:30") 외에 {hour,minute,second,nano} 객체 형태도 허용한다
    // (LenientLocalTimeDeserializer, 전역 등록: UtilityConfig 참고).
    @NotNull
    @Schema(description = "공연 시작 시각 — \"19:30:00\" 같은 문자열 또는 {hour,minute,second,nano} 객체 둘 다 허용",
            example = "19:30:00")
    private LocalTime time;
}
