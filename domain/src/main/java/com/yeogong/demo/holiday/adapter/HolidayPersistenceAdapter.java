package com.yeogong.demo.holiday.adapter;

import com.yeogong.demo.holiday.Holiday;
import com.yeogong.demo.holiday.HolidayRepository;
import com.yeogong.demo.holiday.HolidayYearSync;
import com.yeogong.demo.holiday.HolidayYearSyncRepository;
import com.yeogong.demo.holiday.port.HolidayPort;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link HolidayPort}의 JPA/QueryDSL 구현 — {@link HolidayRepository}, {@link HolidayYearSyncRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class HolidayPersistenceAdapter implements HolidayPort {

    private final HolidayRepository holidayRepository;
    private final HolidayYearSyncRepository holidayYearSyncRepository;

    @Override
    public Optional<Holiday> findByHolidayDate(LocalDate holidayDate) {
        return holidayRepository.findByHolidayDate(holidayDate);
    }

    @Override
    public List<Holiday> findByHolidayDateBetweenOrderByHolidayDateAsc(LocalDate start, LocalDate end) {
        return holidayRepository.findByHolidayDateBetweenOrderByHolidayDateAsc(start, end);
    }

    @Override
    public List<Holiday> saveAll(Iterable<Holiday> entities) {
        return holidayRepository.saveAll(entities);
    }

    @Override
    public boolean existsBySyncYear(int syncYear) {
        return holidayYearSyncRepository.existsBySyncYear(syncYear);
    }

    @Override
    public HolidayYearSync save(HolidayYearSync entity) {
        return holidayYearSyncRepository.save(entity);
    }
}
