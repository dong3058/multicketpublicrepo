# Changelog

이 파일은 **클라이언트 개발자가 알아야 하는 사용자 체감 변경사항**만 기록합니다. 내부 리팩토링,
쿼리/배치 최적화, 테스트 추가, outbox/CDC 전환처럼 API 요청/응답 계약이 그대로인 변경은 여기
적지 않습니다 — 그런 변경은 각 PR의 커밋 메시지와 `docs/`에만 남습니다.

형식은 [Keep a Changelog](https://keepachangelog.com/ko/1.1.0/)를 참고하되, 분류는 `Added`
(신규 기능)/`Fixed`(수정) 두 가지만 씁니다. 버전 번호는 [Semantic Versioning](https://semver.org/lang/ko/)을
따릅니다. 기록 방식과 릴리즈 시점의 버전 올림 규칙은 `changelog` 스킬(`.claude/skills/changelog/SKILL.md`)을 참고하세요.

## [Unreleased]

### Added
- 공연 등록 v2(`POST /api/v2/creator`)에 KOPIS 전송 필드(`kopisSendEnabled`·`prfOriginator`·`singleSale`·`awards`) 추가 (v2, v1은 기존 동작 유지)
- 내 알림 이력 조회(`GET /api/v1/alarm/history`) 추가 — 로그인 회원이 받은 푸시 알림(결제·예매 알림, 공연 공지 알림)을 최신순 커서 페이지네이션(`cursorId`, 20개씩)으로 조회. 응답 항목은 제목(`subject`)·내용(`body`)·출처 종류(`sourceType`: ORDER/PERFORMANCE_NOTICE)·출처 id(`sourceId`: 주문 id 또는 공지 id)·읽음 여부(`read`)·생성 시각(`createdAt`)으로 구성
- 알림 읽음 여부 조회(`GET /api/v1/alarm/{alarmId}/read`)·읽음 처리(`PATCH /api/v1/alarm/{alarmId}/read`) 추가 — 기기가 푸시를 띄우기 전에 읽음 여부를 확인해, 서버가 같은 알림을 재전송해도 이미 읽었으면 다시 띄우지 않도록 함
- 정산 지급요청 재시도(`POST /api/v1/admin/settlement/{id}/transfer-retry`) 추가 — 실패(FAILED)한 정산을 새 X-Request-ID로 다시 지급요청
- 정산 지급요청 결과 정정(`PATCH /api/v1/admin/settlement/{id}/transfer-result`) 추가 — 관리자가 KG이니시스 송금결과와 대조해 정산을 REQUESTED(성공)/FAILED(실패)로 바로잡음
- 관리자 정산 목록/상세(`GET /api/v1/admin/settlement/list`, `GET /api/v1/admin/settlement/{id}`)의 상태값에 FAILED(지급요청 실패 — 이니시스 확인요망) 추가 — 지급요청이 거절되거나 통신 오류가 나면 기존처럼 PENDING으로 자동 복구되지 않고 FAILED로 남아, 관리자가 재시도 또는 결과 정정으로 처리해야 함
- 연극제·축제 탭 카드 목록(`GET /api/v1/festivals`) 추가. KOPIS 축제 공연을 같은 축제·같은 연도끼리 카드 한 장으로 묶어 페이지 없이 전체를 시작일 순으로 반환. 항목은 `groupId`, `label`(회차가 있으면 "제N회 축제명", 없으면 "연도 축제명"), `name`, `roundNo`(없으면 null), `year`, `startDate`, `endDate`, `posterUrl`, `performanceCount`, `singlePerformanceId`. 끝나지 않은 카드만 나오며, 공연이 1편뿐이면 `singlePerformanceId`에 그 공연 id가 들어오니 카드 대신 공연으로 보여주면 됨
- 축제 카드 안 공연 목록(`GET /api/v1/festivals/{groupId}/performances?cursorStartAt&cursorId&size`) 추가. 끝나지 않은 공연을 공연중(`ONGOING`) → 공연예정(`UPCOMING`) 순, 각각 시작일 순으로 반환. 응답은 `items`(`performanceId`, `title`, `venueName`, `startDate`, `endDate`, `posterUrl`, `status`), `hasNext`, `nextCursorId`, `nextCursorStartAt`. 다음 페이지는 `nextCursorStartAt`·`nextCursorId`를 그대로 넘기면 됨. 숨긴 카드는 404
- 공연 카테고리(`GET /api/v1/keyword`)에 연극제·축제(`FESTIVAL`)가 항상 포함되고 실험창작극(`EXPERIMENTAL`)은 빠짐. 관리자 카테고리(`GET /api/v1/admin/keyword`)에서도 `EXPERIMENTAL` 제외, 공연 목록(`GET /api/v1/performances`)의 `genre=EXPERIMENTAL` 필터는 적용되지 않음. 창작자 공연 등록·수정(`POST /api/v1/creator`, `POST /api/v2/creator`, `PUT /api/v1/creator/update`)에서 `genre`에 `EXPERIMENTAL`을 보내면 400
- 관리자 축제 카드 목록(`GET /api/v1/admin/festivals?cursorId&size`, 숨긴 카드 포함 id 내림차순 커서)과 숨기기/다시 보이기(`PATCH /api/v1/admin/festivals/{groupId}/hidden`, body `hidden`) 추가. 숨긴 카드는 사용자 탭에서 빠지고 매일 재계산 뒤에도 유지
- 관리자 축제 공연 소속 변경(`POST /api/v1/admin/festivals/performances/{performanceId}/move`, body `targetGroupId`) 추가. 옮기면 공연명의 축제명·회차도 대상 카드 것으로 바뀌며(카드 이름이 묶음 키와 다르면 공연명 유지), 응답은 `performanceId`, `festivalGroupId`, `title`. 이미 그 카드 소속이거나 바뀐 공연명이 255자를 넘으면 400, 축제 공연이 아니면 404, 동시 변경이면 409. 되돌리기 엔드포인트는 없고 원래 카드로 다시 옮기면 됨
- 관리자 축제 카드 합치기(`POST /api/v1/admin/festivals/{groupId}/merge`, body `targetGroupId`) 추가. `{groupId}` 카드의 공연을 모두 대상 카드로 옮기며, 옮겨지는 공연의 공연명도 소속 변경과 같은 기준으로 대상 카드의 축제명·회차로 바뀜(카드 이름이 묶음 키와 다르면 공연명 유지). 같은 카드끼리 합치거나 바뀐 공연명이 255자를 넘으면 400. 공연이 모두 빠진 카드는 목록에서 사라지고, 옮긴 공연은 위 소속 변경으로 한 편씩 되돌릴 수 있음
- 공연 수정 v2(`PUT /api/v2/creator/update`) 추가 — `seasonId`로 고칠 시즌을 고르고, 회차(`ticketDates`)·티켓 종류(`ticketInfos`)·할인(`discounts`)은 바뀌는 항목만 담는 diff 형식으로 보냄. `seasonId` 없이 티켓 값을 보내면 오픈런 공연에 다음 시즌을 추가. 응답은 v2 창작자 상세와 같은 모양 (v2, v1은 기존 요청 모양 유지)
- 공연 상세(`GET /api/v1/performances/{id}`, `GET /api/v1/creator/detail/{id}`, `GET /api/v1/admin/performance/detail`), 창작자 대시보드(`GET /api/v1/creator/dashboard/{performanceId}`), 관리자 공연 통계(`GET /api/v1/admin/performance/{performanceId}/statistics`)에 조회할 시즌을 고르는 `seasonId` 쿼리 파라미터(선택) 추가
- 상세·통계 응답에 시즌 목록(`seasons`)과 선택된 시즌(`selectedSeasonId`), 회차 항목(`TicketDateDto`)에 `seasonId`, 주문 목록 항목에 `seasonId`·`seasonNo` 필드 추가
- 주문 목록·주문 상세 조회 응답의 티켓 종류별 항목(`ticketInfoDtosList[]`)에 그 항목에 적용된 할인 종류(`discountType`)·값(`discountValue`)·이름(`discountName`)·금액(`discountAmount`) 필드 추가 — 티켓마다 다른 할인이 섞인 주문(v3)은 주문 전체 할인 필드(`discountName` 등)만으로 구분이 안 되므로 항목 단위로 확인. 할인 미적용 항목은 `discountType`/`discountValue`/`discountName`이 null, `discountAmount`는 0(기록이 없는 과거 주문만 null)
- 티켓 구매 v3(`POST /api/v3/ticket/purchase`) 추가 — 할인을 주문 전체(`discountId`)가 아니라 구매 항목별(`ticketItems[].discountId`)로 선택. 티켓 한 장에는 할인 하나만 적용되므로 할인별로 매수를 나눠 보내야 함(예: 서로 다른 할인 3개면 `count:1`인 항목 3개). 결제 금액(`purchaseAmount`)은 할인 적용 후 금액의 합계이며, 취소·결제 확인은 v1과 동일한 엔드포인트(`POST /api/v1/order/ticket/confirm` 등) 사용. v1(`POST /api/v1/ticket/purchase`)은 기존처럼 주문 전체에 할인 하나만 적용하는 동작을 그대로 유지하며, 요청 수 제한은 v1·v3이 버킷 하나를 공유함
- 창작자 예매 내역 CSV(`GET /api/v1/creator/reservations/export/{performanceId}/{ticketDateId}`, `GET /api/v1/creator/reservations/export/{performanceId}`)에 마지막 열로 "할인명" 컬럼 추가 — 할인명 뒤에 매수를 붙여(예: `국가유공자2 / 학생1`) 적용된 할인별로 몇 장인지 보여주며, 할인이 없으면 공란
- 창작자 예매자 리스트 조회(`GET /api/v1/creator/reservations/{performanceId}/{ticketDateId}/list/{cursorId}`, `GET /api/v1/creator/reservations/{performanceId}/list/{cursorId}`) 응답 항목에 위와 같은 규칙의 `discountSummary` 필드 추가(할인 없으면 null)

### Fixed
- 소셜 로그인(`GET /oauth2/authorization/{google|kakao|naver|apple}`, `POST /api/v1/member/oauth2/login`)에서 이메일은 같지만 가입 당시와 다른 소셜 제공자로 로그인을 시도하면 404로 거부 — 이메일만 같으면 다른 제공자로 가입된 계정에 로그인되던 문제 수정
- SDK 토큰 로그인(`POST /api/v1/member/oauth2/login`)의 카카오/네이버 `providerToken`이 실제로 우리 앱에 발급된 토큰인지 검증 — 다른 앱에 발급된 토큰이면 404. **(호환성 변경, breaking) 네이버는 `providerRefreshToken`이 선택값에서 필수값으로 바뀜** — 생략하면 400이므로, 네이버 앱 로그인을 쓰는 클라이언트는 반드시 `providerRefreshToken`을 함께 보내야 함
- 주문 목록·주문 상세 조회 응답의 주문 전체 할인명(`discountName`) — 종류·값·이름이 모두 같은 할인을 서로 다른 항목에 섞어 쓴 주문은 중복 없이 한 번만 표시
- 결제 확인(`POST /ticket/confirm`) 금액 불일치 자동 취소, 결제 취소(`POST /ticket/cancel`), 관리자 환불(`PATCH /admin/order/{orderId}/refund`) 중 PG사 자체 오류가 나면 원인 불명 오류 대신 "결제 취소중 PG사 오류가 발생했습니다" 메시지로 응답
- v2 presign(`POST /api/v2/s3/presignurl`) 요청을 파일 업로드(multipart)에서 JSON으로 변경 — 이제 파일을 보내지 않고 `checksumSha256`(파일 전체 SHA-256을 Base64로, 클라이언트가 미리 계산)·`fileType`(image/jpeg·image/png·image/webp)·`contentLength`(바이트, 5MB까지)·`s3RefType`을 보내면 그 값으로 presigned URL을 서명함(체크섬 형식 오류·5MB 초과·0 이하 크기는 400). 실제로 이미지가 맞는지와 해상도(한 변 8000px 또는 전체 2400만 픽셀 초과) 확인은 업로드 완료 뒤 서버가 비동기로 수행하며, 위반 시 요청은 이미 200으로 끝난 뒤 실패로만 남음(즉시 400 응답 아님)
- 소셜 로그인(`GET /oauth2/authorization/{google|kakao|naver|apple}`) 완료 후 리다이렉트에서 access 토큰을 담은 `?token=` 쿼리스트링 제거. refresh 쿠키만 내려가며, 프론트는 도착 페이지에서 `POST /api/v1/member/token/refresh`를 쿠키 포함 호출해 `Authorization` 응답 헤더로 access 토큰을 받아야 함
- 관리자가 축제 공연을 다른 카드로 옮기며 바뀐 공연명이 다음 KOPIS 수집 때 원래 공연명으로 되돌아가던 문제 수정. 수집은 기존 공연의 공연명을 더 이상 덮어쓰지 않음
- 오픈런 가격정책 변경 대기 목록 조회(`GET /api/v1/creator/{performanceId}/open-run/price-change/pending`) 삭제 — 다음 시즌 정보는 상세·통계 응답의 `seasons`로 확인
- 공연 상세 회차와 통계를 `seasonId` 없이 부르면 대표 시즌(아직 끝나지 않은 가장 앞 시즌, 모두 끝났으면 마지막 시즌) 기준으로 응답
- 공연 수정 v1(`PUT /api/v1/creator/update`)은 요청 모양은 그대로이되 티켓 값(`amount`·`enableDates`·`ticketInfos`·`discounts`·`ticketOpenDate`)을 대표 시즌에 반영 — 현재 값과 같으면 변경 없음, 다르면 보낸 목록으로 대표 시즌을 교체하고 대표 시즌 예매가 이미 열렸으면 400. `startDate`·`schedules`·`openRunEffectiveFrom`은 무시되고, 오픈런 가격 변경 예약(다음 달 적용)은 더 이상 만들어지지 않음
- 공연 등록(`POST /api/v1/creator`, `POST /api/v2/creator`)의 `startDate`·`schedules`는 무시 — 공연 시작일·종료일은 회차(`enableDates`)의 가장 이른·늦은 날짜로 서버가 정함
- 정산 내역이 회차가 지난 다음 날 자정에 회차마다 생성됨
- 일반 공연 등록·수정 시 `현재 시각 ≤ ticketOpenDate < 대표 시즌 첫 회차`가 아니면 400 (`ticketOpenDate`가 과거이거나 첫 회차와 같거나 늦으면 거부)
- 일반 공연은 대표 시즌 예매가 이미 열렸으면(저장된 `ticketOpenDate`가 지나면) `ticketOpenDate`·`enableDates`·`amount`·`ticketInfos`·`discounts`·KOPIS 전송 부가 정보(`prfOriginator`·`singleSale`·`awards`) 변경을 400으로 거부(기존 기준은 공연 시작일). `kopisSendEnabled` 자체는 판매 이력(결제 확정 주문)이 있으면 거부
- 예매(`POST /api/v1/ticket/purchase`)를 `ticketOpenDate` 전에는 거부
- 공연 등록·수정(v1)에서 `amount`·`ageLimit`·`limitTime`·`ticketInfos[].price`가 음수이거나, `ticketInfos`에 같은 `ticketType`이 두 번 있거나, `enableDates`에 완전히 같은 일시가 두 번 있으면 400
- `maxReservationPerPerson`: 등록(v1·v2)에서 `null`을 보내면 400(필드를 빼면 기본 1), 수정에서 1 미만(0·음수)이면 400 (기존: 등록 null은 제한 없음으로 저장, 수정 0·음수는 그대로 저장돼 모든 예매 거부)
- 공연 수정(`PUT /api/v1/creator/update`, v2 포함)에서 `limitTime`·`inquiryContent`·`organizer`·`precautions`·`maxReservationPerPerson`을 빼고 보내면 기존값 유지(기존에는 null로 지워짐). 비우려면 `organizer`·`precautions`는 빈 문자열, `limitTime`은 0(회차 시작까지 예매)
- 공연 수정에서 `amount`만 바꿔도 기존 회차 잔여석이 같은 차이만큼 함께 조정됨(기존에는 회차 잔여석이 예전 값에 머묾)
- KOPIS 전송을 켜고 `singleSale`을 비우면 `false`(N)로 저장되어 상세 조회에도 `false`로 내려감(기존 `null`)
- 주문 취소·결제 실패 처리로 회차 잔여석(`amountLeft`)을 복원할 때, 상한을 공연의 대표 시즌이 아니라 그 회차가 속한 시즌의 좌석 수로 계산(기존: 대표 시즌과 좌석 수가 다른 시즌의 회차를 취소하면 잔여석이 잘못 제한되어 복원됨)
- 취소 예상 금액 조회(`GET /order/ticket/{paymentId}/cancel-amount`)의 `expectedRefundAmount`와 관리자 환불(`PATCH /admin/order/{orderId}/refund`)의 환불 비율 계산에서, 결제액×환불비율이 원 단위로 나누어떨어지지 않으면 원 미만을 버리지 않고 올림(기존에는 버려서 그만큼 적게 환불됨)
- 할인 스냅샷이 없는 과거 주문(주문 목록·주문 상세 `discountAmount`)의 정률 할인 역산을 반올림에서 올림으로 변경 — 값이 1원 안팎으로 바뀔 수 있음

## [1.2.0] - 2026-11-13

### Added
- 공연 공유 링크(`GET /p/{id}`) 추가 — 메신저 공유 시 미리보기 카드와 앱 딥링크(`multicket://p/{id}`)/스토어 이동 버튼이 있는 랜딩 HTML을 반환. 인증 불필요. 존재하지 않거나 비공개 공연은 404, 조회 중 오류는 503 (#304)

## [1.1.0] - 2026-11-08

### Added
- 해외 공연 목록(`GET /api/v1/overseas/performances`)을 같은 공연·같은 공연장의 여러 회차를 묶은 카드 단위로 응답. 응답 필드는 그대로이며 `id`는 묶음 id, `url`·`ticketmasterId`는 오늘 이후 가장 가까운 회차, `startDate`는 그 회차의 날짜, `endDate`는 마지막 회차 날짜(하루짜리 공연은 `startDate`와 같음). 정렬·기간 필터도 `startDate` 기준이라 다음 회차 날짜로 동작 (#293, #298)
- 해외 공연 즐겨찾기(`POST`/`DELETE /api/v1/favorites/OVERSEA/{refId}`, `GET /api/v1/favorites`)와 통합 자동완성(`GET /api/v1/performances/autoComplete/{keyword}`)의 해외 항목 id도 묶음 id 기준. 기존에 저장한 즐겨찾기는 묶음 id로 자동 변환되어 그대로 유효 (#293)

### Fixed
- 해외 공연 목록(`GET /api/v1/overseas/performances`)에서 날짜가 정해지지 않은 공연을 제외. 최신순 정렬에서 목록 맨 앞에 날짜 없는 카드가 먼저 나오던 문제 (#298)
- 해외 공연 수집 대상을 미국·영국·유럽 7개국(독일·아일랜드·덴마크·벨기에·폴란드·체코·오스트리아)의 앞으로 6개월 공연으로 변경(기존: 전체 국가, 앞으로 1년) — 그 외 국가(`countryTag=ETC`) 공연은 새로 수집되지 않아 기존 공연이 끝나면 목록에서 사라짐 (#293)

## [1.0.0] - 2026-11-06

### Added
- 티켓 예매(`POST /api/v1/ticket/purchase`) 시 같은 회차라도 인당 최대 예매 수량 안에서는 추가 예매 가능(기존: 회차당 진행 중/완료 주문 1건만 허용). 이미 예매한 매수와 이번 요청 매수의 합이 한도를 넘으면 400 응답이며, 기존 메시지 "이미 해당 회차에 대한 예매 내역이 있습니다."는 더 이상 내려가지 않음 (#280)
- 로그인 비밀번호 불일치 응답(`POST /api/v1/member/request/login`)의 `data`에 남은 시도 횟수(`remainingAttempts`) 추가 (#258)
- 관객도 본인인증(`POST /api/v1/member/auth/request`, `POST /api/v1/member/auth/check`) 호출 가능(기존 403) (#258)
- 비밀번호 변경(`PATCH /api/v1/member/password`) 요청에 현재 기기 `refreshToken` 필드 추가, 현재 비밀번호를 1시간 안에 5회 틀리면 그 기기만 로그아웃하고 401 `PASSWORD_CHANGE_ATTEMPTS_EXCEEDED` 응답 (#258)

### Fixed
- 동결 해제(`POST /api/v1/mail/unFrozen`)와 회원가입 인증(`POST /api/v1/mail/verify`, `forPasswordReset=false`) 코드를 5회 틀리면 코드를 폐기하고 재요청을 안내하도록 변경 (#258)
- 동결 계정 인증메일을 유효 코드(10분)가 있으면 보내지 않고 1시간에 5통으로 제한, 보내지 않아도 응답은 200 (#258)
- 공연 구매(`POST /api/v1/ticket/purchase`) 연령 확인을 `ageLimit >= 19` 공연의 본인인증 출생연도 기준 연 나이로 변경. 미인증은 관객·창작자 모두 428 `IDENTITY_VERIFICATION_REQUIRED`, 나이 미달은 모두 400 `AGE_RESTRICTED`이며 `BIRTH_DATE_REQUIRED`와 창작자 403은 삭제 (#258)
- 해외 공연 목록(`GET /api/v1/overseas/performances`)에서 끝난 공연 제외, 종료일이 없으면 시작일 기준으로 판단 (#258)
- 해외 공연 목록의 시각 미정 공연은 `startDate`, `endDate`를 현지 날짜 대신 `null`로 응답 (#258)
- 해외 공연 수집 대상을 과거 30일에서 앞으로 1년의 공연으로 변경, 목록에 예정 공연이 노출됨 (#258)
- KOPIS 공연 수집 대상을 과거 30일에서 오늘~앞으로 31일의 공연으로 변경, 목록에 아직 개막 전인 예정 공연이 노출됨 (#273)
- 공연 상세(`GET /api/v2/performances/{id}`), 창작자 공연 상세(`GET /api/v2/creator/detail/{id}`), 관리자 공연 상세(`GET /api/v2/admin/performance/detail`) 응답과 공연 등록 요청(`POST /api/v2/creator`)의 지역 필드를 `area`에서 `region`으로 통일 — 시/도 단위 값이며 광주광역시+전라남도는 `GWANGJU_JEONNAM`으로 통합. **v2 전용**, 같은 `/api/v1/...` 경로는 기존 `area` 응답을 그대로 유지 (#138, #271)
- 창작자 대시보드(`GET /api/v2/creator/dashboard/{performanceId}`) 응답의 `ddayDistribution`을 구간 묶음(`D-30+`, `D-7~13` 등) 대신 D-Day 값별 건수로 변경 — 구간화는 클라이언트 몫. **v2 전용**, `/api/v1/creator/dashboard/{performanceId}`는 기존 구간 묶음 응답을 그대로 유지 (#154, #271)
