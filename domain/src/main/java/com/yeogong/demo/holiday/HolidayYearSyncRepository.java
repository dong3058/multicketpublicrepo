package com.yeogong.demo.holiday;

import org.springframework.data.jpa.repository.JpaRepository;

public interface HolidayYearSyncRepository extends JpaRepository<HolidayYearSync, Long> {

    boolean existsBySyncYear(int syncYear);
}
