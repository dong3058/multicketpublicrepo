package com.yeogong.demo.appversion;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 플랫폼별 앱 버전 이력. append-only — 새 버전을 등록할 뿐 platform/version/appliedDate(이력의
 * 정체성)를 바꾸는 기능은 두지 않는다(등록 이력 자체가 감사 기록이어야 하므로). 다만
 * updateNote(업데이트 내역)만은 등록 후 오타 등을 바로잡을 수 있게 수정을 허용한다. "현재 버전"은
 * 별도 상태 컬럼이 아니라 플랫폼별로 appliedDate가 가장 최근인(동률이면 id가 가장 큰) 행으로
 * 정의한다({@link AppVersionRepository#findCurrentVersion}).
 */
@Entity
@Table(name = "app_version", uniqueConstraints = @UniqueConstraint(
        name = "uq_app_version_platform_semver",
        columnNames = {"platform", "version_major", "version_minor", "version_patch"}))
@Getter
@NoArgsConstructor
public class AppVersion extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AppPlatform platform;

    // 관리자가 직접 입력하는 semver(MAJOR.MINOR.PATCH)를 문자열이 아니라 세 자리 정수로 나눠
    // 저장한다(SemVer 참고). 문자열로 저장하면 "2.9.0" vs "2.10.0"처럼 자릿수가 다른 버전의
    // 대소 비교·정렬이 사전식 비교로 어긋난다. 같은 platform 안에서 이 세 값의 조합은 유일해야
    // 한다(DB unique 제약 + AppVersionService의 existsBy 사전 검증).
    @Column(name = "version_major", nullable = false)
    private int versionMajor;

    @Column(name = "version_minor", nullable = false)
    private int versionMinor;

    @Column(name = "version_patch", nullable = false)
    private int versionPatch;

    @Column(nullable = false)
    private LocalDate appliedDate;

    @Column(columnDefinition = "TEXT")
    private String updateNote;

    public AppVersion(AppPlatform platform, int versionMajor, int versionMinor, int versionPatch,
                       LocalDate appliedDate, String updateNote) {
        this.platform = platform;
        this.versionMajor = versionMajor;
        this.versionMinor = versionMinor;
        this.versionPatch = versionPatch;
        this.appliedDate = appliedDate;
        this.updateNote = updateNote;
    }

    /** 화면 표시/응답용 "MAJOR.MINOR.PATCH" 문자열. */
    public String getVersionString() {
        return new SemVer(versionMajor, versionMinor, versionPatch).toString();
    }

    public void updateNote(String updateNote) {
        this.updateNote = updateNote;
    }
}
