package com.yeogong.demo.appversion.adapter;

import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.AppVersion;
import com.yeogong.demo.appversion.port.AppVersionPort;
import com.yeogong.demo.appversion.repository.AppVersionRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link AppVersionPort}의 JPA/QueryDSL 구현 — {@link AppVersionRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class AppVersionPersistenceAdapter implements AppVersionPort {

    private final AppVersionRepository appVersionRepository;

    @Override
    public boolean existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(AppPlatform platform, int versionMajor, int versionMinor, int versionPatch) {
        return appVersionRepository.existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(platform, versionMajor, versionMinor, versionPatch);
    }

    @Override
    public List<AppVersion> findAllByOrderByAppliedDateDescIdDesc() {
        return appVersionRepository.findAllByOrderByAppliedDateDescIdDesc();
    }

    @Override
    public Optional<AppVersion> findById(Long id) {
        return appVersionRepository.findById(id);
    }

    @Override
    public List<AppVersion> findByPlatformOrderByAppliedDateDescIdDesc(AppPlatform platform) {
        return appVersionRepository.findByPlatformOrderByAppliedDateDescIdDesc(platform);
    }

    @Override
    public Optional<AppVersion> findFirstByPlatformOrderByAppliedDateDescIdDesc(AppPlatform platform) {
        return appVersionRepository.findFirstByPlatformOrderByAppliedDateDescIdDesc(platform);
    }

    @Override
    public AppVersion save(AppVersion entity) {
        return appVersionRepository.save(entity);
    }
}
