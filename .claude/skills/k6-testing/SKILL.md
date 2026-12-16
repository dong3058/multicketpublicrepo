1.k6테스트 대상은 dev 서버뿐이다. 주소는 저장소에 두지 않고 로컬 `PERF_LOOP_HOME/.env`의 `PERF_LOOP_K6_BASE_URL`에 둔다 — 실행 시 `BASE_URL` 환경변수로 넘긴다

2.k6테스트 시 계정은 test@test.com 창작자 계정으로 로그인후 해당 토큰을 사용. 비밀번호는 저장소에 두지 않고 `.env`의 `PERF_LOOP_K6_PASSWORD`에 둔다 — 실행 시 `PASSWORD` 환경변수로 넘긴다

3.k6테스트시 portone,kg이니시스 호출이 될수있는 경로는 제외한다.

4.주 목적은 tps허용량 및 각종 커넥션,스레드 적절제한선을 탐색하는것

5.스크립트는 재사용가능하게 만들며, 저장후 추후에 저장하고 나중에 쓸수있도록 skill.md에 추가 해둔다.



현재 서버의 주요자원

  ## 현재 자원 설정

  | 자원 | 현재 값 | 비고 |

  |---|---|---|

  | DB 커넥션 풀(Hikari) | 최대 30개, 대기 30초 | dev 서버 `.env`의 `HIKARI_MAX_POOL=30`(→ `docker-compose.yml`의 `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE`, 생략 시 Hikari 기본 10개). 대기 시간은 `HIKARI_CONN_TIMEOUT`. 가장 먼저 병목이 될 후보 — 2026-12-02 서버 로그 `HikariPool-1 (total=30)`로 확인 |

  | 톰캣 스레드 | 기본값: 최대 200개, 대기열 100 | `server.tomcat` 설정 없음 |

  | Redis 연결(Jedis) | 최대 15개, 유휴 최대 7개, 대기 3초 | `RedisConfig` |

  | Redisson | 기본값 | 분산락·요청 제한 버킷에 쓰임 |

  | DB 접속 | 커넥션 풀러`DATABASE_URL`) 경유 | 앱 풀을 늘려도 풀러 한도에 막힐 수 있음 |

  | 요청 제한 | 티켓 구매: 서버 전체 합산 초당 100건 | `RateLimitPolicy.TICKET_PURCHASE` |

  | 요청 제한 | 창작자 대시보드·예매 요약·CSV: 회원당 분당 10건 | `RateLimitPolicy` |

  | 메트릭 | `:9091/actuator/prometheus` | 톰캣 스레드 메트릭은 `server.tomcat.mbeanregistry.enabled:

  true`를 켜야 나옴 |

## 저장된 스크립트 (`k6/`)

### 공통 주의사항
- 모든 API는 `/api/v1` 접두사로 서빙된다(`ApiVersionPathConfig`). 스크립트의 `BASE_URL`에는 호스트만 넣고 접두사는 스크립트가 붙인다.
- 비로그인 허용 경로는 `JwtAuthPathPolicy`(FREE_PASS_PATH, isOptionalAuthPath)가 기준이다. 예: `GET /notice`(최신 공지)는 토큰이 필요하다.
- 로그인 요청 본문의 이메일 필드명은 `email`이 아니라 **`mail`**이다(`{"mail": "...", "password": "..."}`, `LoginFilter`). `email`로 보내면 이메일이 비어 `MEMBER_NOT_FOUND`(401)가 난다.
- access 토큰은 응답 `Authorization` 헤더, refresh 토큰은 쿠키로 온다. `test@test.com`은 CREATOR·COMPLETE·본인인증 완료 계정이다.
- 같은 계정 5회 로그인 실패 시 동결·메일 발송이 일어나므로 로그인은 스크립트 setup에서 한 번만 한다.
- `GET /notice`는 `performanceId` 또는 `type=SETTLEMENT_GUIDE` 쿼리가 필수다(없으면 400).
  - 2026-11-30 기준 dev에는 `CANCEL_REFUND_PAID`·`SETTLEMENT_GUIDE` 공고가 없어 항상 404다. 스크립트는 이 경로만 404도 정상으로 센다(조회 쿼리는 실행됨). 공고를 등록하면 200으로 바뀐다.
- 메트릭 포트(9091)는 외부에서 막혀 있다. Hikari·톰캣 지표는 서버 안에서 `curl localhost:9091/actuator/prometheus`로 본다.

### `k6/stage1-public-read.js` — 1단계 비로그인 조회 최대 TPS
`ramping-arrival-rate`로 초당 START_RATE부터 STEP씩 올린다. 오류율 1%·p95 1초를 한계로 보고, ABORT_ERROR(기본 5%)를 넘으면 자동 중단한다.

```bash
# 주소·비밀번호는 로컬 .env에서 읽어 환경변수로 넘긴다(k6는 시스템 환경변수도 __ENV로 읽는다)
H="${PERF_LOOP_HOME:-C:/Users/dong3/mulTicket-perf-loop}"
export BASE_URL="$(grep '^PERF_LOOP_K6_BASE_URL=' "$H/.env" | cut -d= -f2-)" PASSWORD="$(grep '^PERF_LOOP_K6_PASSWORD=' "$H/.env" | cut -d= -f2-)"
k6 run k6/stage1-public-read.js                              # 전체 경로 섞어서 50→300 TPS
k6 run -e GROUP=db k6/stage1-public-read.js                  # DB 경로만 (목록·상세·임박·해외·공지목록)
k6 run -e GROUP=redis k6/stage1-public-read.js               # Redis 경로만 (메인배너·자동완성·약관)
k6 run -e GROUP=light k6/stage1-public-read.js               # 가벼운 조회만 (환불정책·배너·앱버전)
k6 run -e START_RATE=100 -e STEP=100 -e STEPS=5 -e STEP_DURATION=1m k6/stage1-public-read.js
k6 run -e LOGIN=0 k6/stage1-public-read.js                   # 로그인 없이 (GET /notice 제외)
k6 run --summary-export out.json --out csv=out.csv k6/stage1-public-read.js   # 결과 저장
```

| 환경변수 | 기본값 | 설명 |
|---|---|---|
| BASE_URL | (필수) | 대상 서버 — dev 서버만. `.env`의 `PERF_LOOP_K6_BASE_URL` |
| GROUP | all | all / db / redis / light |
| START_RATE / STEP / STEPS | 50 / 50 / 6 | 초당 요청 수 단계 |
| STEP_DURATION | 1m | 단계별 유지 시간 |
| MAX_VUS | 400 | 최대 VU |
| ABORT_ERROR | 0.05 | 중단 오류율 |
| LOGIN | 1 | 1이면 setup에서 한 번 로그인해 토큰 필요 경로(GET /notice)에만 사용 |
| MAIL / PASSWORD | test@test.com / (필수) | 로그인 계정 — 비밀번호는 `.env`의 `PERF_LOOP_K6_PASSWORD` |
| TOKEN | (없음) | 직접 넣으면 로그인 대신 이 토큰 사용 |

경로별 지연은 `dur_<이름>` 지표로 나뉘어 출력된다.
