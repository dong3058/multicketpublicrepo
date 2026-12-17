# 공연 공유 카드 (Share Card)

> 파일 위치: `docs/SHARE_CARD_FLOW_DEV.md`
> 관련 코드: `com.yeogong.demo.share.*`
> 설계 이유(JSON이 아닌 HTML 직접 렌더링, `/api/v1`·JWT·`GlobalExceptionHandler` 전부 제외)는 `ShareController`/`ApiVersionPathConfig` 클래스 주석에 있다.

## 개요

| 항목 | 값 |
|---|---|
| 엔드포인트 | `GET /p/{id}?s=` (쿼리 파라미터명은 `s`, 응답 컨텍스트 변수명은 `source`) |
| 인증 | 없음 — `SecurityConfig.freePath "/p/*"`, `JwtAuthPathPolicy.FREE_PASS_PATH "/p"` |
| API 버저닝 | `/api/v1` 프리픽스 대상 제외 — `ApiVersionPathConfig`가 `ShareController` 타입 자체를 제외 |
| 응답 | `text/html;charset=UTF-8`, Thymeleaf 템플릿(`og:*` 메타태그 채움). JSON 아님 → `GlobalExceptionHandler` 미적용, 예외는 컨트롤러 안에서 HTML로 직접 변환 |
| 이미지 | 사전 생성·동적 렌더링 없음 — `Performance.posterUrl`(이미 저장된 포스터 URL)을 `og:image`로 그대로 노출 |
| 캐싱 | 없음 — 매 요청 DB 조회(크롤러 반복 호출 전제, `PERFORMANCE_SEARCH_FLOW.md` §해당 행 참고) |

## 1. 공유 카드 조회

진입점: `GET /p/{id}?s=`

```
GET /p/{id}?s=
        │
        ▼
ShareController.performanceSharePage(id, source)
        │
        ▼
parseId(id) — Long 파싱 실패
  └─ 예 → 200 아님, 404 + share/not-found.html (컨텍스트 없음)
        │ 아니오
        ▼
PerformanceService.getPerformanceForShare(performanceId)
        │
        ├─ AdvancePerformanceRepository.isVisible(id)
        │     deleted=false AND CollectedGenrePolicy.notHiddenKopis(performance)
        │     └─ false → ResourceNotFoundException
        │                 └─ 404 + share/not-found.html (컨텍스트 없음)
        │
        └─ true → AdvancePerformanceRepository.findPerformanceById(id)
        │
        ▼
buildPerformanceContext(performance, id, source)
        │
        ▼
200 + share/performance.html

(그 외 런타임 예외) → log.error → 503 + share/unavailable.html (id, source만 채움)
```

| 컨텍스트 변수 | 생성 규칙 |
|---|---|
| `title` | `performance.title` 그대로 |
| `description` | `synopsis` 앞 100자(초과 시 `"..."` 덧붙임), 비어 있으면 `"멀티켓에서 공연을 확인하세요"` |
| `posterUrl` | `performance.posterUrl` 그대로(null 가능) |
| `venue` | `venue_name`, 공백이면 `null` |
| `period` | 오픈런 → `"오픈런"` / `end_date` 없음·시작일=종료일 → `"yyyy.MM.dd"` / 그 외 `"시작 ~ 종료"` |
| `vendors` | `ticketLinks` 각 URL을 `ShareVendorNames.resolve(url)`로 이름 부여한 `(name, url)` 목록 |
| `primaryLabel` | `vendors` 비어 있으면 `"공연 보기"`, 있으면 `"예매하기"` |

**관련 컴포넌트**
- `ShareController` — 엔드포인트, 예외를 HTML 응답으로 직접 변환(`ResourceNotFoundException`→404, 그 외→503)
- `ShareVendorNames.resolve` — 예매처 URL 호스트를 한글 이름으로 매핑(`KNOWN_VENDORS`에 없으면 `www.` 뗀 호스트명)
- `KopisTicketLinkPolicy.host` — URL에서 호스트 추출(`ShareVendorNames`가 재사용, 스킴 없는 URL도 처리)
- `PerformanceService.getPerformanceForShare` — 공개 노출 가능한 공연만 조회
- `AdvancePerformanceRepository.isVisible` — 삭제·비수집 장르 KOPIS 공연 제외 조건(다른 공개 조회 쿼리와 동일 조건 재사용)

## 2. 응답 템플릿 3종

| 템플릿 | 상태 코드 | 호출 조건 | `og:image` | `window.LANDING` |
|---|---|---|---|---|
| `share/performance.html` | 200 | 공연 조회 성공 | `posterUrl != null`일 때만 포함 | `{showId: id, source}` |
| `share/not-found.html` | 404 | id 파싱 실패 또는 `ResourceNotFoundException` | 없음(정적 멀티켓 로고) | `{notFound: true}` |
| `share/unavailable.html` | 503 | 그 외 예외(렌더링 실패) | 없음 | `{showId: id, source}` |

| 결정 | 내용 |
|---|---|
| 앱 딥링크 | `performance.html`의 "앱이 있다면" 탭이 `multicket://p/{id}`로 연결, 없으면 스토어 링크(`App Store`/`Google Play`) 노출 |
| 공유 URL 고정값 | `og:url`/`canonical` = `https://share.multicket.co.kr/p/{id}`(실제 서빙 호스트와 분리된 공유 전용 도메인) |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `app/.../share/controller/ShareController.java` | `GET /p/{id}` 공유 카드 렌더링(§1) |
| `app/.../share/ShareVendorNames.java` | 예매처 이름 매핑(§1) |
| `app/.../performance/batch/KopisTicketLinkPolicy.java` (`host`) | URL → 호스트 파싱, `ShareVendorNames`가 재사용 |
| `app/src/main/resources/templates/share/performance.html` | 정상 카드 템플릿(§2) |
| `app/src/main/resources/templates/share/not-found.html` | 없는/숨김 공연 템플릿(§2) |
| `app/src/main/resources/templates/share/unavailable.html` | 렌더링 실패 대체 템플릿(§2) |
| `app/.../config/web/ApiVersionPathConfig.java` | `ShareController` 타입을 `/api/v1` 프리픽스 대상에서 제외 |
| `app/.../config/web/SecurityConfig.java` (`freePath`) | `/p/*` 인증 제외 |
| `app/.../security/filter/JwtAuthPathPolicy.java` (`FREE_PASS_PATH`) | `/p` JWT 필터 통과 |
| `domain/.../performance/service/PerformanceService.java` (`getPerformanceForShare`) | 공개 노출 조건 확인 후 조회(§1) |
| `domain/.../performance/repository/AdvancePerformanceRepository.java` (`isVisible`) | 삭제·비수집 장르 제외 조건(§1) |
| `domain/.../performance/CollectedGenrePolicy.java` (`notHiddenKopis`) | `isVisible`이 재사용하는 숨김 장르 조건 |
