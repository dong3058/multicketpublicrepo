package com.yeogong.demo.appversion.service;

import com.yeogong.demo.appversion.port.AppVersionPort;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.AppVersion;
import com.yeogong.demo.appversion.SemVer;
import com.yeogong.demo.appversion.dto.AppVersionCreateRequest;
import com.yeogong.demo.appversion.dto.AppVersionResponse;
import com.yeogong.demo.appversion.dto.AppVersionUpdateRequest;
import com.yeogong.demo.exception.AppVersionNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AppVersionService {

    private final AppVersionPort appVersionPort;

    // append-only라 platform/version/appliedDate를 바꾸는 수정/삭제 메서드는 두지 않는다
    // (updateNote만 별도로 수정 가능 — updateNote() 참고). semver 형식이 아니면 SemVer.parse에서
    // 바로 예외가 난다.
    @Transactional
    public void registerVersion(AppVersionCreateRequest request) {
        SemVer version = SemVer.parse(request.getVersion());
        if (appVersionPort.existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(
                request.getPlatform(), version.major(), version.minor(), version.patch())) {
            throw new IllegalArgumentException(
                    "이미 등록된 버전입니다: platform=" + request.getPlatform() + ", version=" + version);
        }
        appVersionPort.save(new AppVersion(
                request.getPlatform(), version.major(), version.minor(), version.patch(),
                request.getAppliedDate(), request.getUpdateNote()));
    }

    // append-only 원칙은 유지하되 updateNote(업데이트 내역)만 오타 등을 바로잡을 수 있게 수정 허용.
    @Transactional
    public void updateNote(Long id, AppVersionUpdateRequest request) {
        AppVersion appVersion = appVersionPort.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 버전 이력입니다. id=" + id));
        appVersion.updateNote(request.getUpdateNote());
    }

    // 공개 API. 해당 플랫폼의 "현재 버전"이 아직 하나도 등록되지 않았으면 404.
    @Transactional(readOnly = true)
    public AppVersionResponse getCurrentVersion(AppPlatform platform) {
        return appVersionPort.findFirstByPlatformOrderByAppliedDateDescIdDesc(platform)
                .map(AppVersionResponse::from)
                .orElseThrow(() -> new AppVersionNotFoundException("등록된 버전이 없습니다. platform=" + platform));
    }

    // 관리자용 등록 이력 전체 조회(적용일자 최신순). platform이 null이면 전체 플랫폼.
    @Transactional(readOnly = true)
    public List<AppVersionResponse> getHistory(AppPlatform platform) {
        List<AppVersion> versions = platform != null
                ? appVersionPort.findByPlatformOrderByAppliedDateDescIdDesc(platform)
                : appVersionPort.findAllByOrderByAppliedDateDescIdDesc();
        return versions.stream().map(AppVersionResponse::from).toList();
    }
}
