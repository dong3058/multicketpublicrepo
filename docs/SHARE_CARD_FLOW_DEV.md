# 공연 공유 카드 흐름

## 1. 개요

메신저(카카오톡 등)로 공유한 공연 링크의 미리보기 카드를 서버가 HTML로 렌더링한다. 응답은 `og:*`
메타태그를 채운 Thymeleaf 템플릿이며, JSON API가 아니라서 `/api/v1` 프리픽스·JWT 인증·
`GlobalExceptionHandler`를 모두 거치지 않는다.

## 2. 공유 카드 조회 (`GET /p/{id}?source=`)

```
GET /p/{id}?source=   [인증 없음 — SecurityConfig.freePath "/p/*", JwtAuthPathPolicy.FREE_PASS_PATH "/p"]
                      [/api/v1 프리픽스 제외 — ApiVersionPathConfig]
        │
        ▼
ShareController.parseId(id)
  └─ 숫자가 아님 → 404 + share/not-found.html
        │
        ▼
PerformanceService.getPerformanceForShare(performanceId)
  ├─ AdvancePerformanceRepository.isVisible(id)
  │     deleted = false AND CollectedGenrePolicy.notHiddenKopis(performance)
  │     └─ false → ResourceNotFoundException → 404 + share/not-found.html
  └─ AdvancePerformanceRepository.findPerformanceById(id)
        │
        ▼
ShareController.buildPerformanceContext(performance, id, source)
  ├─ title, posterUrl
  ├─ description  ← synopsis 앞 100자(+ "..."), 비어 있으면 "멀티켓에서 공연을 확인하세요"
  ├─ venue        ← venue_name (공백이면 null)
  ├─ period       ← 오픈런이면 "오픈런" / 종료일 없음·하루짜리면 "yyyy.MM.dd" / 그 외 "시작 ~ 종료"
  ├─ vendors      ← ticketLinks 각각 ShareVendorNames.resolve(url)로 예매처 이름 부여
  └─ primaryLabel ← vendors 비어 있으면 "공연 보기", 있으면 "예매하기"
        │
        ▼
200 + share/performance.html (text/html;charset=UTF-8)

그 외 예외 → 로그 ERROR → 503 + share/unavailable.html (id, source만 채움)
```

**관련 컴포넌트**
- `ShareController` — 공유 카드 엔드포인트, 예외를 HTML 응답으로 직접 변환
- `ShareVendorNames` — 예매처 URL 호스트를 표시용 이름으로 매핑(모르는 호스트는 `www.` 뗀 호스트명)
- `KopisTicketLinkPolicy.host` — URL에서 호스트 추출(`ShareVendorNames`가 재사용)
- `PerformanceService.getPerformanceForShare` — 공개 노출 가능한 공연만 조회
- `AdvancePerformanceRepository.isVisible` — 삭제·비수집 장르 KOPIS 공연 제외 조건

## 3. 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `app/.../share/controller/ShareController.java` | `GET /p/{id}` 공유 카드 렌더링 |
| `app/.../share/ShareVendorNames.java` | 예매처 이름 매핑 |
| `app/src/main/resources/templates/share/performance.html` | 정상 카드 템플릿(og 메타태그) |
| `app/src/main/resources/templates/share/not-found.html` | 없는/숨김 공연 템플릿 |
| `app/src/main/resources/templates/share/unavailable.html` | 렌더링 실패 대체 템플릿 |
| `app/.../config/web/ApiVersionPathConfig.java` | `/api/v1` 프리픽스 제외 대상에 `ShareController` 등록 |
| `app/.../config/web/SecurityConfig.java` | `/p/*` 인증 제외 |
| `app/.../security/filter/JwtAuthPathPolicy.java` | `/p` JWT 필터 통과 |
| `domain/.../performance/service/PerformanceService.java` | `getPerformanceForShare` |
| `domain/.../performance/repository/AdvancePerformanceRepository.java` | `isVisible` |
