package com.yeogong.demo.banner.port;

import com.yeogong.demo.banner.Banner;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** banner 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.banner.adapter.BannerPersistenceAdapter}가 맡는다. */
public interface BannerPort {

    List<Banner> findAllByDeletedFalseOrderByExposureEndDateAsc();

    List<Banner> findByDeletedFalseAndExposureStartDateLessThanEqualAndExposureEndDateGreaterThanEqualOrderByExposureEndDateAsc(LocalDateTime exposureStartDateBefore, LocalDateTime exposureEndDateAfter);

    Optional<Banner> findByIdAndDeletedFalse(Long id);

    Banner save(Banner entity);
}
