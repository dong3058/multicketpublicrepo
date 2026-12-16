package com.yeogong.demo.banner.adapter;

import com.yeogong.demo.banner.Banner;
import com.yeogong.demo.banner.BannerRepository;
import com.yeogong.demo.banner.port.BannerPort;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link BannerPort}의 JPA/QueryDSL 구현 — {@link BannerRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class BannerPersistenceAdapter implements BannerPort {

    private final BannerRepository bannerRepository;

    @Override
    public List<Banner> findAllByDeletedFalseOrderByExposureEndDateAsc() {
        return bannerRepository.findAllByDeletedFalseOrderByExposureEndDateAsc();
    }

    @Override
    public List<Banner> findByDeletedFalseAndExposureStartDateLessThanEqualAndExposureEndDateGreaterThanEqualOrderByExposureEndDateAsc(LocalDateTime exposureStartDateBefore, LocalDateTime exposureEndDateAfter) {
        return bannerRepository.findByDeletedFalseAndExposureStartDateLessThanEqualAndExposureEndDateGreaterThanEqualOrderByExposureEndDateAsc(exposureStartDateBefore, exposureEndDateAfter);
    }

    @Override
    public Optional<Banner> findByIdAndDeletedFalse(Long id) {
        return bannerRepository.findByIdAndDeletedFalse(id);
    }

    @Override
    public Banner save(Banner entity) {
        return bannerRepository.save(entity);
    }
}
