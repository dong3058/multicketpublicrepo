package com.yeogong.demo.holiday.port;

import com.yeogong.demo.holiday.Holiday;
import com.yeogong.demo.holiday.HolidayYearSync;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** holiday 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.holiday.adapter.HolidayPersistenceAdapter}가 맡는다. */
public interface HolidayPort {

    Optional<Holiday> findByHolidayDate(LocalDate holidayDate);

    List<Holiday> findByHolidayDateBetweenOrderByHolidayDateAsc(LocalDate start, LocalDate end);

    List<Holiday> saveAll(Iterable<Holiday> entities);

    boolean existsBySyncYear(int syncYear);

    HolidayYearSync save(HolidayYearSync entity);
}
