package com.yeogong.demo.appversion.repository;

import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.AppVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AppVersionRepository extends JpaRepository<AppVersion, Long> {

    // 플랫폼별 "현재 버전" = appliedDate가 가장 최근인(동률이면 id가 가장 큰) 행.
    // 등록 시점(create_date)이 아니라 appliedDate 기준인 이유: 관리자가 실제 스토어 반영일보다
    // 먼저(또는 나중에) 시스템에 등록하는 상황을 허용하기 위해서다 — "등록 순서 = 적용 순서"를
    // 가정하지 않는다.
    Optional<AppVersion> findFirstByPlatformOrderByAppliedDateDescIdDesc(AppPlatform platform);

    // 같은 플랫폼 안에서 동일한 semver 등록을 막기 위한
    // 사전 검증. DB unique 제약(platform, version_major, version_minor, version_patch)이 최종
    // 방어선이고, 이 메서드는 그 전에 사용자 친화적인 400 메시지를 주기 위한 것이다.
    boolean existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(
            AppPlatform platform, int versionMajor, int versionMinor, int versionPatch);

    List<AppVersion> findByPlatformOrderByAppliedDateDescIdDesc(AppPlatform platform);

    List<AppVersion> findAllByOrderByAppliedDateDescIdDesc();
}
