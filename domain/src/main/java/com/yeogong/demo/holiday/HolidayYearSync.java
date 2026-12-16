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
import lombok.Getter;
import lombok.NoArgsConstructor;

// 연 단위 공휴일 적재 완료 표시. 행이 있으면 그 해의 holiday 적재가 끝났다는 뜻이다.
@Entity
@Table(name = "holiday_year_sync",
        uniqueConstraints = @UniqueConstraint(name = "uq_holiday_year_sync_sync_year", columnNames = "sync_year"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class HolidayYearSync extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "sync_year", nullable = false)
    private int syncYear;

    public static HolidayYearSync of(int syncYear) {
        HolidayYearSync sync = new HolidayYearSync();
        sync.syncYear = syncYear;
        return sync;
    }
}
