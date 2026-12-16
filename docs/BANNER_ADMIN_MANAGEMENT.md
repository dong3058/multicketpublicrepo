# 홈 프로모 배너

> 파일 위치: `docs/BANNER_ADMIN_MANAGEMENT.md`
> 설계 배경(왜 별도 정렬 인덱스를 안 만드는지, 왜 soft delete인지, 왜 등록 시에만 노출기간을
> 검증하는지 등)은 문서가 아니라 `Banner`/`BannerService`/`BannerRepository`의 클래스·메서드 주석과
> `db/changelog/changes/066-add-banner-table.sql` 참고.

홈 하단 배너 캐러셀에 노출할 배너를 관리자가 CRUD하고, 공개 API가 현재 노출 기간에 걸리는 배너만
반환한다.

## 1. 관리자 CRUD

```
POST /admin/banner  { imageUrl, linkUrl?, exposureStartDate, exposureEndDate, title, content }
        │
        ▼
BannerService.save(request)
        │
        ▼
validateExposurePeriod(exposureStartDate, exposureEndDate)
  ├─ exposureStartDate가 현재 시각보다 늦지 않음 → IllegalArgumentException(400)
  └─ exposureEndDate가 exposureStartDate보다 늦지 않음 → IllegalArgumentException(400)
        │
        ▼
Banner 저장 (writer = 현재 로그인한 관리자)
        │
        ▼
200 (본문 없음)


GET /admin/banner                                 GET /admin/banner/{id}
        │                                                  │
        ▼                                                  ▼
BannerService.getAdminList()                      BannerService.getDetail(id)
        │                                                  │
        ▼                                                  ▼
BannerRepository.findAllByDeletedFalse            BannerRepository.findByIdAndDeletedFalse(id)
  OrderByExposureEndDateAsc()                        └─ 없음 → RuntimeException("존재하지 않는 배너")
        │                                                  │
        ▼                                                  ▼
BannerListResponse                                 BannerResponse


PATCH /admin/banner/{id}  { imageUrl, linkUrl?, exposureStartDate, exposureEndDate, title?, content? }
        │
        ▼
BannerService.update(id, request)
        │
        ▼
findByIdOrThrow(id)   ← 노출기간 검증 없음(등록 시에만 검증)
        │
        ▼
Banner.update(imageUrl, linkUrl, exposureStartDate, exposureEndDate, title, content)
  ├─ imageUrl/linkUrl/exposureStartDate/exposureEndDate → 전량 교체(null도 그대로 반영)
  └─ title/content → null이면 기존 값 유지, 값이 있으면 교체(빈 문자열이면 빈 문자열로 교체)
        │
        ▼
200 (본문 없음)


DELETE /admin/banner/{id}
        │
        ▼
BannerService.delete(id)
        │
        ▼
bannerRepository.findByIdAndDeletedFalse(id)
        │
        ▼
Banner.markDeleted()  +  S3Service.deleteS3File(imageUrl)   ← soft delete
        │
        ▼
200 (본문 없음)
```

**관련 컴포넌트**
- `BannerService` — 등록/조회/수정/soft delete 오케스트레이션
- `Banner` — 이미지URL·클릭링크(선택)·제목·내용(등록 시 필수)·노출시작/종료일시·`deleted` 플래그·
  작성자(`Member`, 선택)를 갖는 엔티티. `update()`가 title/content만 null=변경없음으로 처리
- `BannerRepository` — `deleted=false` 필터가 걸린 조회 메서드들
- `S3Service.deleteS3File` — 배너 삭제 시 연결된 이미지의 `S3File`도 soft-delete

---

## 2. 공개 목록 조회

```
GET /banner   [인증 불필요]
        │
        ▼
BannerService.getPublicList()
        │
        ▼
BannerRepository.findByDeletedFalseAndExposureStartDateLessThanEqualAnd
  ExposureEndDateGreaterThanEqualOrderByExposureEndDateAsc(now, now)
  현재 시각이 노출기간에 걸리는 배너만, 노출 종료 일시 오름차순(곧 끝나는 배너 우선)
        │
        ▼
BannerListResponse (해당 없으면 빈 배열, 에러 아님)
```

**관련 컴포넌트**
- `BannerController` — `GET /banner`, 인증 불필요

---

## 데이터 모델 (`banner` 테이블)

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK | |
| `image_url` | string | `S3RefType.BANNER_IMAGE`로 presign 발급받은 CDN URL |
| `link_url` | string, nullable | 배너 클릭 시 이동 링크(선택) |
| `title` | string, nullable | 배너 제목(등록 시 필수, 컬럼은 구 데이터 호환을 위해 nullable) |
| `content` | text, nullable | 배너 내용(등록 시 필수, 컬럼은 구 데이터 호환을 위해 nullable) |
| `exposure_start_date` / `exposure_end_date` | timestamp | 노출 기간 |
| `deleted` | boolean | soft delete 플래그 |
| `writer_id` | FK(`member`), nullable | 등록한 관리자 |
| `create_date` / `update_date` | timestamp | `BaseTime` 자동 관리 |

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `banner/Banner.java` | 엔티티 |
| `banner/BannerRepository.java` | `deleted=false` 필터 조회 메서드들 |
| `banner/BannerService.java` | save/getAdminList/getDetail/update/delete |
| `banner/BannerController.java` | `GET /banner`(공개) |
| `banner/dto/BannerCreateRequest.java`, `BannerUpdateRequest.java`, `BannerResponse.java`, `BannerListResponse.java` | 요청/응답 DTO |
| `admin/AdminController.java` | `POST/GET/PATCH/DELETE /admin/banner` |
| `s3file/domain/S3RefType.java` | `BANNER_IMAGE` — 배너 이미지 presign 타입 |
| `db/changelog/changes/066-add-banner-table.sql` | `banner` 테이블 생성 |
| `db/changelog/changes/083-add-title-content-to-banner.sql` | `title`/`content` 컬럼 추가(task.md 2번) |
