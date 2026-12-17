# 앱 버전 관리 (최소 지원 버전)

> 파일 위치: `docs/APP_VERSION_FLOW.md`
> 관련 코드: `com.yeogong.demo.appversion.*`
> 설계 이유(append-only인 이유, `AppPlatform`이 웹을 포함하지 않는 이유, 정수 3분할 저장 이유)는
> `AppVersion`/`AppVersionRepository`/`SemVer`/`AppPlatform`의 클래스 주석 참고.

## 개요

| 항목 | 값 |
|---|---|
| 테이블 | `app_version`, 유니크 `(platform, version_major, version_minor, version_patch)` |
| 저장 형식 | semver(`MAJOR.MINOR.PATCH`) 문자열을 파싱해 정수 3컬럼으로 분해(`SemVer`) — 응답 시 다시 문자열로 합성 |
| 이력 정책 | append-only — `updateNote`(업데이트 내역)만 수정 가능, `platform`/`version`/`appliedDate`는 불변 |
| "현재 버전" 정의 | 플랫폼별 `appliedDate` 최신(동률이면 `id` 최대) 1행 |
| 강제/권장 업데이트 판정 | 이 도메인에는 없음 — `Notice`(`NoticeType.APP_UPDATE` + `NoticeUpdatePolicy`)가 결정하고 `AppVersion`은 그 공고가 참조하는 "최소 버전" 메타데이터로만 쓰인다(§3, 전체 흐름은 `NOTICE_URGENT_POLLING_FLOW.md`) |

## 1. 관리자 등록/수정/조회

```
POST /admin/app-version  { platform, version(semver 문자열), appliedDate, updateNote }
        │
        ▼
AppVersionService.registerVersion(request)   [@Transactional]
        │
        ▼
SemVer.parse(request.getVersion())
  └─ MAJOR.MINOR.PATCH 아님(앞자리 0·음수 포함) → IllegalArgumentException(400)
        │
        ▼
appVersionPort.existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(...)
  └─ 이미 등록됨 → IllegalArgumentException("이미 등록된 버전입니다...")(400)
        │
        ▼
appVersionPort.save(new AppVersion(platform, major, minor, patch, appliedDate, updateNote))
        │
        ▼
200 (본문 없음)


PATCH /admin/app-version/{id}  { updateNote }
        │
        ▼
AppVersionService.updateNote(id, request)   [@Transactional]
        │
        ▼
appVersionPort.findById(id)
  └─ 없음 → ResourceNotFoundException("존재하지 않는 버전 이력입니다...")(404)
        │
        ▼
AppVersion.updateNote(String)   ← platform/version/appliedDate는 변경 메서드 자체가 없음
        │
        ▼
200 (본문 없음)


GET /admin/app-version?platform=
        │
        ▼
AppVersionService.getHistory(platform)   [readOnly]
  platform 생략 시 전체 플랫폼
        │
        ▼
List<AppVersionResponse>   (appliedDate 내림차순, id 내림차순)
```

**관련 컴포넌트**
- `AppVersionService` — 등록/수정/조회를 담당, append-only 정책을 서비스 레이어에서 강제
- `SemVer.parse` — `^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$` 패턴 검증 + 정수 3분해
- `ResourceNotFoundException` — `updateNote` 대상 미존재 시 404(공용 예외, `AppVersionNotFoundException`과 다름)

## 2. 현재 버전 조회 (공개)

```
GET /app-version/current?platform=   [인증 우회 — SecurityConfig.freePath / JwtAuthPathPolicy.FREE_PASS_PATH]
        │
        ▼
AppVersionService.getCurrentVersion(platform)   [readOnly]
        │
        ▼
appVersionPort.findFirstByPlatformOrderByAppliedDateDescIdDesc(platform)
  └─ 없음 → AppVersionNotFoundException("등록된 버전이 없습니다...")(404)
        │
        ▼
AppVersionResponse(id, platform, "major.minor.patch", appliedDate, updateNote, createDate)
```

**관련 컴포넌트**
- `AppVersionRepository.findFirstByPlatformOrderByAppliedDateDescIdDesc` — "현재 버전" 정의를 그대로 구현하는 파생 쿼리
- `AppVersionNotFoundException` / `GlobalExceptionHandler.handleAppVersionNotFoundException` — 순수 `RuntimeException`이면 500으로 떨어지는 것을 막기 위한 전용 404 매핑

## 3. 강제 업데이트 판정과의 관계

```
AppVersion (이 문서)                    Notice (NOTICE_URGENT_POLLING_FLOW.md)
  id, platform, version                   type = APP_UPDATE
                                           updatePolicy = RECOMMENDED | FORCED
  ◀──────────── app_version_id FK ─────── targetPlatforms ⊆ {IOS, ANDROID}  (ALL 불가)
  (모든 NoticeType 공통 필수 참조)
```

| 결정 | 내용 |
|---|---|
| 역할 분리 | `AppVersion`은 "최소 버전 값" 저장만 담당. 강제/권장 여부·대상 플랫폼은 `NoticeService.validateTypeSpecificFields`가 `NoticeType.APP_UPDATE` 등록 시에만 검증 |
| 클라이언트 판정 | `GET /notice/urgent` 응답의 `NoticeResponse.appVersion`(이 문서의 `AppVersionResponse`)과 기기 설치 버전을 클라이언트가 비교 — 서버는 비교 자체를 하지 않음 |

**관련 컴포넌트**
- `Notice.appVersion` — 모든 공고 타입이 공통으로 참조하는 `AppVersion` FK(nullable 아님)
- `NoticeService.findAppVersion` — 공고 등록/수정 시 `appVersionId` 존재 검증(없으면 `ResourceNotFoundException`)

## 데이터 모델 — `app_version`

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK | |
| `platform` | enum string | `AppPlatform`(IOS/ANDROID — 웹은 버전 개념이 없어 제외) |
| `version_major`/`version_minor`/`version_patch` | int | semver 3분해, `(platform, ...)` 유니크 |
| `applied_date` | date | "현재 버전" 판정 기준(등록일이 아니라 실제 적용일) |
| `update_note` | text | 유일하게 수정 가능한 필드 |
| `create_date` | timestamp | `BaseTime` 자동 관리 |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `appversion/AppVersion.java` | append-only 엔티티 |
| `appversion/AppPlatform.java` | `IOS`/`ANDROID` |
| `appversion/SemVer.java` | `MAJOR.MINOR.PATCH` 파싱/검증 레코드 |
| `appversion/port/AppVersionPort.java`, `appversion/adapter/AppVersionPersistenceAdapter.java` | out port·구현 |
| `appversion/repository/AppVersionRepository.java` | `findFirstByPlatformOrderByAppliedDateDescIdDesc` 등 |
| `appversion/service/AppVersionService.java` | registerVersion/updateNote/getHistory/getCurrentVersion |
| `appversion/controller/AppVersionController.java` | `GET /app-version/current` |
| `appversion/dto/AppVersionCreateRequest.java`, `AppVersionUpdateRequest.java`, `AppVersionResponse.java` | 요청/응답 DTO |
| `admin/AdminController.java` | `POST`/`PATCH`/`GET /admin/app-version` |
| `exception/AppVersionNotFoundException.java`, `exception/ResourceNotFoundException.java`, `exception/GlobalExceptionHandler.java` | 404 매핑 |
| `config/web/SecurityConfig.java`, `security/filter/JwtAuthPathPolicy.java` | `GET /app-version/current` 인증 우회 등록 |
| `notice/Notice.java` (`appVersion` FK), `notice/service/NoticeService.java` (`findAppVersion`) | 공고-앱버전 연결(§3, 전체 흐름은 `NOTICE_URGENT_POLLING_FLOW.md`) |
| `db/changelog/changes/052-add-app-version-table.sql` | `app_version` 테이블 최초 생성(당시 `version`은 문자열 컬럼) |
| `db/changelog/changes/078-app-version-semver.sql` | `version`을 `version_major`/`version_minor`/`version_patch` 3개 정수 + 유니크 제약으로 교체 |
| `db/changelog/changes/072-notice-member-type-and-app-version.sql` | `notice.app_version_id` FK 추가 |
