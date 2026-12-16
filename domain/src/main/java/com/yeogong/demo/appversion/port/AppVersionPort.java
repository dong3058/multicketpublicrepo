package com.yeogong.demo.appversion.port;

import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.AppVersion;
import java.util.List;
import java.util.Optional;

/** appversion 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.appversion.adapter.AppVersionPersistenceAdapter}가 맡는다. */
public interface AppVersionPort {

    boolean existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(AppPlatform platform, int versionMajor, int versionMinor, int versionPatch);

    List<AppVersion> findAllByOrderByAppliedDateDescIdDesc();

    Optional<AppVersion> findById(Long id);

    List<AppVersion> findByPlatformOrderByAppliedDateDescIdDesc(AppPlatform platform);

    Optional<AppVersion> findFirstByPlatformOrderByAppliedDateDescIdDesc(AppPlatform platform);

    AppVersion save(AppVersion entity);
}
