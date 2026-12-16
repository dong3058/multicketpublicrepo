# 앱 버전 관리

> 파일 위치: `docs/APP_VERSION_FLOW.md`
> 설계 배경(왜 필요한지, `AppPlatform`이 `DeviceType`과 별개인 이유, append-only인 이유)은
> `AppVersionService`/`AppVersionRepository`/`AppPlatform`의 클래스·메서드 주석 참고.

## 1. 관리자 등록/수정/조회

```
POST /admin/app-version  { platform, version(semver 문자열), appliedDate, updateNote }
        │
        ▼
AppVersionService.registerVersion(request)
        │
        ▼
SemVer.parse(request.getVersion())
  └─ 형식 불일치(MAJOR.MINOR.PATCH 아님) → IllegalArgumentException(400)
        │
        ▼
AppVersionRepository.existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(...)
  └─ 이미 등록됨 → IllegalArgumentException("이미 등록된 버전입니다...")
        │
        ▼
AppVersion 저장 (append-only, versionMajor/versionMinor/versionPatch 3개 정수 컬럼으로 분리 저장)
        │
        ▼
200 (본문 없음)


PATCH /admin/app-version/{id}  { updateNote }
        │
        ▼
AppVersionService.updateNote(id, request)
        │
        ▼
appVersionRepository.findById(id)
  └─ 없음 → RuntimeException("존재하지 않는 버전 이력입니다...")
        │
        ▼
AppVersion.updateNote(String)   ← platform/version/appliedDate는 변경 불가, updateNote만 예외적으로 수정 가능
        │
        ▼
200 (본문 없음)


GET /admin/app-version?platform=
        │
        ▼
AppVersionService.getHistory(platform)
  platform 필터 선택적 — 생략 시 전체 플랫폼을 appliedDate 최신순으로 반환
        │
        ▼
List<AppVersionResponse>
```

**관련 컴포넌트**
- `AppVersionService` — 등록/수정/조회 4개 메서드를 가지며, append-only 정책을 서비스 레이어에서 강제
- `AppVersion` — `platform`/`versionMajor`/`versionMinor`/`versionPatch`/`appliedDate`/`updateNote`를 갖는 append-only 엔티티
- `SemVer` — `MAJOR.MINOR.PATCH` 문자열을 파싱해 정수 3개로 분해하는 레코드

---

## 2. 현재 버전 조회 (공개)

```
GET /app-version/current?platform=   [인증 불필요]
        │
        ▼
AppVersionService.getCurrentVersion(platform)
        │
        ▼
AppVersionRepository.findFirstByPlatformOrderByAppliedDateDescIdDesc(platform)
  "현재 버전" = 그 플랫폼에서 appliedDate가 가장 최근인(동률이면 id가 가장 큰) 행
  └─ 없음 → AppVersionNotFoundException("등록된 버전이 없습니다...")(404)
        │
        ▼
AppVersionResponse 반환
```

**관련 컴포넌트**
- `AppVersionRepository.findFirstByPlatformOrderByAppliedDateDescIdDesc` — "현재 버전" 정의 자체를
  구현하는 파생 쿼리 메서드
- `AppVersionNotFoundException` / `GlobalExceptionHandler.handleAppVersionNotFoundException` — 미등록
  플랫폼 조회 시 404 매핑
- `SecurityConfig.freePath` / `JwtAuthPathPolicy.FREE_PASS_PATH` — `/app-version/current` 인증 우회 등록

---

## 데이터 모델 (`app_version` 테이블)

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK | |
| `platform` | enum string | `AppPlatform`(IOS/ANDROID) |
| `version_major` | int | semver MAJOR |
| `version_minor` | int | semver MINOR |
| `version_patch` | int | semver PATCH — `(platform, version_major, version_minor, version_patch)` 유니크 |
| `applied_date` | date | "현재 버전" 판정 기준(등록일이 아님) |
| `update_note` | text | 업데이트 내역 — 유일하게 수정 가능한 필드 |
| `create_date` | timestamp | `BaseTime` 자동 관리 |

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `appversion/AppVersion.java` | 엔티티 |
| `appversion/SemVer.java` | `MAJOR.MINOR.PATCH` 파싱/검증 레코드 |
| `appversion/AppVersionRepository.java` | `findFirstByPlatformOrderByAppliedDateDescIdDesc`, `existsByPlatform...` 중복 검증 |
| `appversion/AppVersionService.java` | registerVersion/updateNote/getHistory/getCurrentVersion |
| `appversion/AppVersionController.java` | `GET /app-version/current` |
| `exception/AppVersionNotFoundException.java`, `exception/GlobalExceptionHandler.java` | "현재 버전" 미등록 시 404 매핑 |
| `appversion/dto/AppVersionCreateRequest.java`, `AppVersionUpdateRequest.java`, `AppVersionResponse.java` | 요청/응답 DTO |
| `admin/AdminController.java` | `POST /admin/app-version`, `PATCH /admin/app-version/{id}`, `GET /admin/app-version` |
| `config/SecurityConfig.java`, `security/filter/JwtAuthPathPolicy.java` | `GET /app-version/current` 인증 우회 등록 |
| `db/changelog/changes/052-add-app-version-table.sql` | `app_version` 테이블 생성(당시 `version`은 문자열) |
| `db/changelog/changes/078-app-version-semver.sql` | `version`을 `version_major`/`version_minor`/`version_patch` 3개 정수 컬럼 + 유니크 제약으로 교체 |
| `notice/Notice.java` | `appVersion` FK로 이 엔티티를 필수 참조(`NOTICE_URGENT_POLLING_FLOW.md` 참고) |
