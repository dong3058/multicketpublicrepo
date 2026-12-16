package com.yeogong.demo.holiday;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

// 공공데이터포털 특일 정보로 받은 법정공휴일. 공휴일인 날짜만 행으로 남기고 평일/주말은 저장하지 않는다
// (토·일은 PublicHolidayCalendar가 요일로 직접 판정). 그 해를 이미 적재했는지는 이 테이블이 아니라
// HolidayYearSync로 구분한다 — 행 없음이 "공휴일 아님"과 "아직 적재 전"을 둘 다 뜻할 수 있기 때문이다.
@Entity
@Table(name = "holiday", uniqueConstraints = @UniqueConstraint(name = "uq_holiday_holiday_date", columnNames = "holiday_date"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Holiday extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "holiday_date", nullable = false)
    private LocalDate holidayDate;

    @Column(name = "holiday_name", nullable = false)
    private String holidayName;

    @Builder
    private Holiday(LocalDate holidayDate, String holidayName) {
        this.holidayDate = holidayDate;
        this.holidayName = holidayName;
    }
}
