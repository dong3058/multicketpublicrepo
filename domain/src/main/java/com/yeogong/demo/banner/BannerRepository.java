package com.yeogong.demo.banner;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface BannerRepository extends JpaRepository<Banner, Long> {

    // 관리자 목록도 soft-delete된 배너는 제외한다 — 삭제된 배너를 "고치는" 흐름은 없고, 실수로 지운
    // 경우는 DB에서 직접 복구해야 한다(별도 복구 API 요청 없음).
    // displayOrder를 두지 않고 노출 종료 일시(exposureEndDate) 오름차순(곧 끝나는 배너 우선)으로
    // 정렬한다.
    List<Banner> findAllByDeletedFalseOrderByExposureEndDateAsc();

    List<Banner> findByDeletedFalseAndExposureStartDateLessThanEqualAndExposureEndDateGreaterThanEqualOrderByExposureEndDateAsc(
            LocalDateTime exposureStartDateBefore, LocalDateTime exposureEndDateAfter);

    Optional<Banner> findByIdAndDeletedFalse(Long id);
}
