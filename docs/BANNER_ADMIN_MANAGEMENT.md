# 홈 프로모 배너

> 파일 위치: `docs/BANNER_ADMIN_MANAGEMENT.md`
> 설계 배경(별도 정렬 인덱스를 안 두는 이유, soft delete인 이유, 등록 시에만 노출기간을 검증하는
> 이유)은 `Banner`/`BannerService`의 클래스·메서드 주석과 `db/changelog/changes/066-add-banner-table.sql` 참고.

## 개요

| 항목 | 값 |
|---|---|
| 테이블 | `banner` |
| 저장소 접근 | `BannerService` → `BannerPort`(out port) → `BannerPersistenceAdapter` → `BannerRepository`(JPA) |
| 정렬 기준 | `exposureEndDate` 오름차순 고정(곧 끝나는 배너 우선). 관리자 지정 순번 필드 없음 |
| 삭제 방식 | soft delete(`deleted` 플래그) + 연결 이미지 `S3File`도 soft-delete |
| 노출기간 검증 시점 | 등록(`save`) 시에만. 수정(`update`)은 검증 없음 |

## 1. 관리자 CRUD

```
POST /admin/banner  { imageUrl, linkUrl?, exposureStartDate, exposureEndDate, title, content }
        │
        ▼
BannerService.save(request)
        │
        ▼
validateExposurePeriod(exposureStartDate, exposureEndDate)
  ├─ !exposureStartDate.isAfter(now) → IllegalArgumentException(400)
  └─ !exposureEndDate.isAfter(exposureStartDate) → IllegalArgumentException(400)
        │
        ▼
bannerPort.save(new Banner(writer, ...))   ← writer = memberService.securityMemberRead()
        │
        ▼
200 (본문 없음)


GET /admin/banner                                 GET /admin/banner/{id}
        │                                                  │
        ▼                                                  ▼
BannerService.getAdminList()                      BannerService.getDetail(id)
        │                                                  │
        ▼                                                  ▼
bannerPort.findAllByDeletedFalse                  findByIdOrThrow(id)
  OrderByExposureEndDateAsc()                        └─ bannerPort.findByIdAndDeletedFalse(id)
        │                                                  │        없음 → ResourceNotFoundException(404)
        ▼                                                  ▼
BannerListResponse                                 BannerResponse


PATCH /admin/banner/{id}  { imageUrl, linkUrl?, exposureStartDate, exposureEndDate, title?, content? }
        │
        ▼
BannerService.update(id, request)
        │
        ▼
findByIdOrThrow(id)   ← 노출기간 검증 없음
        │
        ▼
Banner.update(imageUrl, linkUrl, exposureStartDate, exposureEndDate, title, content)
  ├─ imageUrl/linkUrl/exposureStartDate/exposureEndDate → 전량 교체(그대로 덮어씀)
  └─ title/content → null이면 기존 값 유지, 값이 있으면 교체(빈 문자열도 교체값으로 반영)
        │
        ▼
200 (본문 없음)


DELETE /admin/banner/{id}
        │
        ▼
BannerService.delete(id)
        │
        ▼
bannerPort.findByIdAndDeletedFalse(id)
  없음 → 아무 동작 없이 종료(예외 없음)
        │
        ▼
Banner.markDeleted()  +  S3Service.deleteS3File(imageUrl)
        │
        ▼
200 (본문 없음)
```

| 입력 필드 | 등록(`BannerCreateRequest`) | 수정(`BannerUpdateRequest`) |
|---|---|---|
| `imageUrl` | `@NotBlank` | `@NotBlank` |
| `linkUrl` | 선택 | 선택 |
| `exposureStartDate`, `exposureEndDate` | `@NotNull` | `@NotNull` |
| `title`, `content` | `@NotBlank`(필수) | 선택, null=변경 없음 |

**관련 컴포넌트**
- `BannerService` — 등록/조회/수정/soft delete 오케스트레이션, `BannerPort`만 의존
- `Banner` — 이미지URL·클릭링크(선택)·제목·내용·노출시작/종료일시·`deleted` 플래그·작성자(`Member`, 선택)를 갖는 엔티티
- `BannerPort`/`BannerPersistenceAdapter` — out port와 JPA 구현(`BannerRepository` 위임)
- `AdminController` — `POST`/`GET`/`PATCH`/`DELETE /admin/banner`
- `S3Service.deleteS3File` — 배너 삭제 시 연결된 이미지의 `S3File`도 soft-delete

## 2. 공개 목록 조회

```
GET /banner   [인증 불필요]
        │
        ▼
BannerService.getPublicList()
        │
        ▼
bannerPort.findByDeletedFalseAndExposureStartDateLessThanEqualAnd
  ExposureEndDateGreaterThanEqualOrderByExposureEndDateAsc(now, now)
  현재 시각이 노출기간에 걸리는 배너만, 노출 종료 일시 오름차순
        │
        ▼
BannerListResponse (해당 없으면 빈 배열, 에러 아님)
```

**관련 컴포넌트**
- `BannerController`(`app` 모듈) — `GET /banner`, 인증 불필요

## 데이터 모델 — `banner`

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK | |
| `image_url` | string | `S3RefType.BANNER_IMAGE`로 presign 발급받은 CDN URL |
| `link_url` | string, nullable | 배너 클릭 시 이동 링크(선택) |
| `title` | string, nullable | 등록 시 필수(컬럼은 083 이전 데이터 호환을 위해 nullable) |
| `content` | text, nullable | 등록 시 필수(컬럼은 083 이전 데이터 호환을 위해 nullable) |
| `exposure_start_date` / `exposure_end_date` | timestamp | 노출 기간 |
| `deleted` | boolean | soft delete 플래그 |
| `writer_id` | FK(`member`), nullable | 등록한 관리자, FK 제약 없음(`ConstraintMode.NO_CONSTRAINT`) |
| `create_date` / `update_date` | timestamp | `BaseTime` 자동 관리 |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `banner/Banner.java` | 엔티티 |
| `banner/BannerService.java` | save/getAdminList/getDetail/update/delete |
| `banner/BannerRepository.java` | JPA, `deleted=false` 필터 조회 메서드들 |
| `banner/port/BannerPort.java` | out port |
| `banner/adapter/BannerPersistenceAdapter.java` | out port 구현(`BannerRepository` 위임) |
| `banner/dto/BannerCreateRequest.java`, `BannerUpdateRequest.java`, `BannerResponse.java`, `BannerListResponse.java` | 요청/응답 DTO |
| `app/.../banner/BannerController.java` | `GET /banner`(공개, `app` 모듈) |
| `app/.../admin/AdminController.java` | `POST/GET/PATCH/DELETE /admin/banner` |
| `s3file/domain/S3RefType.java` | `BANNER_IMAGE` — 배너 이미지 presign 타입 |
| `exception/ResourceNotFoundException.java` | 배너 미존재 시 404 매핑 |
| `db/changelog/changes/066-add-banner-table.sql` | `banner` 테이블 생성 |
| `db/changelog/changes/083-add-title-content-to-banner.sql` | `title`/`content` 컬럼 추가 |
