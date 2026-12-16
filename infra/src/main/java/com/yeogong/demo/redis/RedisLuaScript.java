package com.yeogong.demo.redis;

public class RedisLuaScript {

    // 로그인 세션 저장 — 회원 정보 캐시(모든 기기 공유) + 회원별 refresh 세션 리스트를 한 번에 원자적으로
    // 세팅한다(multilogin 1·2번). 기기 구분은 더 이상 OS(DeviceType) 단위가 아니라 refresh 토큰 자체다 —
    // RPUSH로 세션 리스트 맨 뒤에 새 로그인을 쌓고 LTRIM으로 최근 N개(ARGV[4])만 남기면, N+1번째 로그인
    // 시 가장 오래된(맨 앞) 세션이 자동으로 밀려나는 자연스러운 FIFO 구조가 된다 — 최대 로그인 기기 수
    // 제한(task.md 5번)과 회원별 세션 묶음을 별도 인덱스 없이 리스트 하나로 동시에 만족한다.
    // KEYS[1]=userInfoKey, KEYS[2]=세션 리스트 키(member-refresh-sessions-{memberId})
    // ARGV[1]=member json, ARGV[2]=세션 엔트리 JSON(SessionEntry 직렬화값 — fcm 토큰 세션 연동 이후
    //          refreshToken 문자열이 아니라 이 JSON이 리스트 원소가 된다, docs/FCM_TOKEN_SESSION_DEV.md
    //          참고), ARGV[3]=세션 리스트 TTL(초), ARGV[4]=최대 세션 수,
    //          ARGV[5]=회원 정보 캐시 TTL(초 — 세션 리스트와 수명이 다르다),
    //          ARGV[6]=memberId(문자열), ARGV[7]=fcm 소유권 역인덱스 키 접두사("fcm-token-owner-")
    // LTRIM으로 밀려나는 세션에 fcm 토큰이 붙어 있었다면, 그 역인덱스가 여전히 이 회원을 가리킬 때만
    // 함께 지운다 — 남겨두면 /api/fcm/token/valid가 세션이 없는 토큰에 true를 돌려준다. 이미 다른
    // 소유자로 넘어간 뒤라면 건드리지 않는다(attachFcmToken과 같은 규칙).
    public final static String setLoginUserInfo =
            "redis.call(\"set\", KEYS[1], ARGV[1], \"EX\", ARGV[5])\n" +
            "redis.call(\"rpush\", KEYS[2], ARGV[2])\n" +
            "local overflow = redis.call(\"llen\", KEYS[2]) - tonumber(ARGV[4])\n" +
            "if overflow > 0 then\n" +
            "    local evicted = redis.call(\"lrange\", KEYS[2], 0, overflow - 1)\n" +
            "    for _, json in ipairs(evicted) do\n" +
            "        local ok, entry = pcall(cjson.decode, json)\n" +
            "        if ok and type(entry.fcmToken) == \"string\" then\n" +
            "            local ownerKey = ARGV[7] .. entry.fcmToken\n" +
            "            if redis.call(\"get\", ownerKey) == ARGV[6] then\n" +
            "                redis.call(\"del\", ownerKey)\n" +
            "            end\n" +
            "        end\n" +
            "    end\n" +
            "end\n" +
            "redis.call(\"ltrim\", KEYS[2], -tonumber(ARGV[4]), -1)\n" +
            "redis.call(\"expire\", KEYS[2], ARGV[3])\n";

    // FCM 토큰 (재)등록을 원자적으로 처리한다(task.md — fcm 토큰 세션 연동, docs/FCM_TOKEN_SESSION_DEV.md
    // §3) — "역인덱스로 이전 소유 세션을 찾아 fcm 바인딩 제거 + 이번 세션에 붙이기 + 역인덱스 갱신"을
    // 하나의 Lua 스크립트 안에서 수행해, 애플리케이션 레벨로 나눠 실행할 때 생기던 read-then-write
    // 경쟁 조건(§7 알려진 한계 — LRANGE로 읽은 인덱스 기준으로 LSET하는 사이 다른 요청이 리스트를
    // 바꿔버릴 수 있는 문제)을 없앤다. cjson(Redis Lua 내장)으로 SessionEntry JSON을 그 자리에서
    // 파싱·수정·재직렬화한다.
    // KEYS[1]=fcm-token-owner-{fcmToken}
    // KEYS[2]=이번 요청 회원의 세션 리스트 키(member-refresh-sessions-{memberId})
    // ARGV[1]=fcmToken, ARGV[2]=platform(문자열), ARGV[3]=refreshToken(이번 세션), ARGV[4]=memberId(문자열)
    // ARGV[5]=TTL(초), ARGV[6]=세션 리스트 키 접두사("member-refresh-sessions-") — 이전 소유자의 세션
    //          리스트 키는 실행 시점에야 알 수 있는(GET으로 읽은) memberId로 조립해야 하므로 KEYS로
    //          미리 선언할 수 없어 접두사만 넘긴다.
    // RETURN: 비트마스크 정수 — 1=세션을 찾아 붙였음, 2=소유권 이전이 실제로 일어났음(1과 함께일 때만
    //         의미 있음). 0=세션을 못 찾음(아무 것도 갱신되지 않음)
    public final static String attachFcmToken =
            "local ownerKey = KEYS[1]\n" +
            "local newSessionKey = KEYS[2]\n" +
            "local fcmToken = ARGV[1]\n" +
            "local platform = ARGV[2]\n" +
            "local refreshToken = ARGV[3]\n" +
            "local memberId = ARGV[4]\n" +
            "local ttl = ARGV[5]\n" +
            "local sessionPrefix = ARGV[6]\n" +
            "local previousOwnerId = redis.call('GET', ownerKey)\n" +
            "local ownershipMoved = false\n" +
            "if previousOwnerId then\n" +
            "    if previousOwnerId ~= memberId then\n" +
            "        ownershipMoved = true\n" +
            "    end\n" +
            "    local prevKey = sessionPrefix .. previousOwnerId\n" +
            "    local prevList = redis.call('LRANGE', prevKey, 0, -1)\n" +
            "    for i, json in ipairs(prevList) do\n" +
            "        local ok, entry = pcall(cjson.decode, json)\n" +
            "        if ok and entry.fcmToken == fcmToken then\n" +
            "            entry.fcmToken = cjson.null\n" +
            "            entry.platform = cjson.null\n" +
            "            redis.call('LSET', prevKey, i - 1, cjson.encode(entry))\n" +
            "            break\n" +
            "        end\n" +
            "    end\n" +
            "end\n" +
            "local newList = redis.call('LRANGE', newSessionKey, 0, -1)\n" +
            "local sessionFound = false\n" +
            "for i, json in ipairs(newList) do\n" +
            "    local ok, entry = pcall(cjson.decode, json)\n" +
            "    if ok and entry.refreshToken == refreshToken then\n" +
            "        entry.fcmToken = fcmToken\n" +
            "        entry.platform = platform\n" +
            "        redis.call('LSET', newSessionKey, i - 1, cjson.encode(entry))\n" +
            "        sessionFound = true\n" +
            "        break\n" +
            "    end\n" +
            "end\n" +
            "local code = 0\n" +
            "if sessionFound then\n" +
            "    redis.call('SET', ownerKey, memberId, 'EX', ttl)\n" +
            "    code = 1\n" +
            "    if ownershipMoved then\n" +
            "        code = code + 2\n" +
            "    end\n" +
            "end\n" +
            "return code\n";

    // FCM 토큰을 현재 소유 세션에서 떼어내고 역인덱스를 지운다(전송 실패로 무효/미등록 판정된 토큰 정리,
    // docs/FCM_TOKEN_SESSION_DEV.md §6) — "현재 소유자 조회 + 그 세션에서 떼어내기 + 역인덱스 삭제"를
    // 하나의 Lua 스크립트로 묶어 attachFcmToken과 동일한 read-then-write 경쟁 조건을 없앤다.
    // KEYS[1]=fcm-token-owner-{fcmToken}
    // ARGV[1]=fcmToken, ARGV[2]=세션 리스트 키 접두사
    public final static String detachFcmToken =
            "local ownerKey = KEYS[1]\n" +
            "local fcmToken = ARGV[1]\n" +
            "local sessionPrefix = ARGV[2]\n" +
            "local ownerId = redis.call('GET', ownerKey)\n" +
            "if not ownerId then\n" +
            "    return 0\n" +
            "end\n" +
            "local sessionKey = sessionPrefix .. ownerId\n" +
            "local list = redis.call('LRANGE', sessionKey, 0, -1)\n" +
            "for i, json in ipairs(list) do\n" +
            "    local ok, entry = pcall(cjson.decode, json)\n" +
            "    if ok and entry.fcmToken == fcmToken then\n" +
            "        entry.fcmToken = cjson.null\n" +
            "        entry.platform = cjson.null\n" +
            "        redis.call('LSET', sessionKey, i - 1, cjson.encode(entry))\n" +
            "        break\n" +
            "    end\n" +
            "end\n" +
            "redis.call('DEL', ownerKey)\n" +
            "return 1\n";

    // 회원 탈퇴 등으로 그 회원의 모든 기기 세션을 한 번에 지운다 — 회원 정보 캐시·세션 리스트 키를 지우기 전에
    // 세션에 붙어 있던 fcm 토큰들의 역인덱스를, 그 역인덱스가 여전히 이 회원을 가리킬 때만 함께 지운다
    // (이미 다른 소유자로 넘어간 토큰은 건드리지 않는다 — attachFcmToken과 같은 규칙).
    // KEYS[1]=userInfoKey, KEYS[2]=세션 리스트 키
    // ARGV[1]=memberId(문자열), ARGV[2]=fcm 소유권 역인덱스 키 접두사("fcm-token-owner-")
    public final static String logOutAllDevices =
            "local sessions = redis.call('LRANGE', KEYS[2], 0, -1)\n" +
            "for _, json in ipairs(sessions) do\n" +
            "    local ok, entry = pcall(cjson.decode, json)\n" +
            "    if ok and type(entry.fcmToken) == 'string' then\n" +
            "        local ownerKey = ARGV[2] .. entry.fcmToken\n" +
            "        if redis.call('GET', ownerKey) == ARGV[1] then\n" +
            "            redis.call('DEL', ownerKey)\n" +
            "        end\n" +
            "    end\n" +
            "end\n" +
            "redis.call('DEL', KEYS[1], KEYS[2])\n" +
            "return 1\n";

    public final static String checkIdempotency =
            "local val = redis.call('GET', KEYS[1])\n" +
            "if val then\n" +
            "    return val\n" +
            "else\n" +
            "    return nil\n" +
            "end\n";

    public final static String saveIdempotency =
            "redis.call('SET', KEYS[1], ARGV[1])\n" +
            "return 1\n";


    // 인증코드 검증 + 실패 횟수 제한 + 인증완료 플래그 세팅을 원자적으로 처리
    // 코드가 틀릴 때마다 실패 횟수를 올리고, 최대 횟수에 도달하면 코드와 실패 횟수를 함께 폐기한다 —
    // 이후에는 메일로 새 코드를 다시 받아야만 시도할 수 있다.
    // KEYS[1]=authCodeKey, KEYS[2]=authCodeFailKey, KEYS[3]=인증완료 플래그 키
    // ARGV[1]=입력된 인증코드, ARGV[2]=인증완료 플래그 TTL(초), ARGV[3]=최대 실패 허용 횟수
    // RETURN: -1 = 성공 / -2 = 코드 없음(만료 또는 폐기) / 0 이상 = 실패 후 남은 시도 횟수(0이면 방금 폐기됨)
    public final static String checkAuthCodeWithAttemptLimit =
            "local authCode = redis.call('GET', KEYS[1])\n" +
            "if not authCode then\n" +
            "    return -2\n" +
            "end\n" +
            "if authCode == ARGV[1] then\n" +
            "    redis.call('DEL', KEYS[1], KEYS[2])\n" +
            "    redis.call('SET', KEYS[3], 'verified', 'EX', ARGV[2])\n" +
            "    return -1\n" +
            "end\n" +
            "local count = redis.call('INCR', KEYS[2])\n" +
            "local ttl = redis.call('TTL', KEYS[1])\n" +
            "if ttl > 0 then\n" +
            "    redis.call('EXPIRE', KEYS[2], ttl)\n" +
            "end\n" +
            "local remaining = tonumber(ARGV[3]) - count\n" +
            "if remaining <= 0 then\n" +
            "    redis.call('DEL', KEYS[1], KEYS[2])\n" +
            "    return 0\n" +
            "end\n" +
            "return remaining\n";

    // 동결 계정 인증코드 발급 — 유효한 코드가 이미 있거나 시간당 발송 한도에 도달했으면 발급하지 않는다.
    // 확인과 발급을 한 스크립트로 묶어, 동시에 들어온 재발송 요청이 한도를 함께 넘지 못하게 한다.
    // KEYS[1]=authCodeKey, KEYS[2]=발송 횟수 키, KEYS[3]=authCodeFailKey
    // ARGV[1]=새 인증코드, ARGV[2]=인증코드 TTL(초), ARGV[3]=발송 횟수 집계 구간(초), ARGV[4]=구간당 최대 발송 횟수
    // RETURN: 1 = 발급함(메일 발송 필요) / 0 = 발급하지 않음
    public final static String issueFrozenAuthCode =
            "if redis.call('EXISTS', KEYS[1]) == 1 then\n" +
            "    return 0\n" +
            "end\n" +
            "local sent = tonumber(redis.call('GET', KEYS[2]) or '0')\n" +
            "if sent >= tonumber(ARGV[4]) then\n" +
            "    return 0\n" +
            "end\n" +
            "if redis.call('INCR', KEYS[2]) == 1 then\n" +
            "    redis.call('EXPIRE', KEYS[2], ARGV[3])\n" +
            "end\n" +
            "redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2])\n" +
            "redis.call('DEL', KEYS[3])\n" +
            "return 1\n";

    // 인증완료 플래그 확인 + 삭제를 원자적으로 처리
    // KEYS[1]=verifiedEmailKey
    public final static String checkAndDeleteVerifiedEmail =
            "local value = redis.call(\"get\", KEYS[1])\n" +
                    "if not value then\n" +
                    "    return 0\n" +
                    "else\n" +
                    "    redis.call(\"del\", KEYS[1])\n" +
                    "    return 1\n" +
                    "end";

    public final static String checkAuthCodeAndDelete =
            "local authCode = redis.call(\"get\", KEYS[1])\n" +
                    "if authCode == nil or authCode ~= ARGV[1] then\n" +
                    "    return 0\n" +
                    "else\n" +
                    "    redis.call(\"del\", KEYS[1])\n" +
                    "    return 1\n" +
                    "end";

    // 구매 세션 토큰 조회 + 삭제를 원자적으로 처리
    // KEYS[1]=order:purchase:{orderId}
    // RETURN: 토큰 값(존재) / nil(없음 또는 만료)
    public final static String getAndDeletePurchaseToken =
            "local value = redis.call(\"get\", KEYS[1])\n" +
            "if not value then\n" +
            "    return nil\n" +
            "else\n" +
            "    redis.call(\"del\", KEYS[1])\n" +
            "    return value\n" +
            "end";

    // 취소 예상 금액 미리보기(cancel preview) 조회 + 삭제를 원자적으로 처리
    // KEYS[1]=order:cancel:{paymentId}
    // order:purchase:{paymentId}(getAndDeletePurchaseToken)와 동일한 패턴 — task.md 1~3번 지시사항
    // (취소 진행 시점에 GET으로 조회·캐싱해둔 예상 취소 금액을, 실제 취소 처리 시점에 1회성으로 소비한다)
    public final static String getAndDeleteCancelPreview =
            "local value = redis.call(\"get\", KEYS[1])\n" +
            "if not value then\n" +
            "    return nil\n" +
            "else\n" +
            "    redis.call(\"del\", KEYS[1])\n" +
            "    return value\n" +
            "end";

    // 계좌 인증(business-auth, KG이니시스 acctchk) 대기 세션 조회 + 삭제를 원자적으로 처리
    // KEYS[1]=businessAuth:accountVerify:{mTxid}
    // order:purchase:{paymentId}(getAndDeletePurchaseToken)와 동일한 패턴 — task.md 4번 지시사항
    public final static String getAndDeleteAccountVerificationSession =
            "local value = redis.call(\"get\", KEYS[1])\n" +
            "if not value then\n" +
            "    return nil\n" +
            "else\n" +
            "    redis.call(\"del\", KEYS[1])\n" +
            "    return value\n" +
            "end";

    // 본인인증 키 조회 + 삭제를 원자적으로 처리
    // KEYS[1]=identityVerifyKey
    public final static String getAndDeleteIdentityVerification =
            "local value = redis.call(\"get\", KEYS[1])\n" +
                    "if not value then\n" +
                    "    return nil\n" +
                    "else\n" +
                    "    redis.call(\"del\", KEYS[1])\n" +
                    "    return value\n" +
                    "end";

    // 로그인 실패 횟수 증가 (최초 실패 시 TTL 세팅)
    // KEYS[1] = loginFailKey+email
    // ARGV[1] = TTL(초) — 1시간: 3600
    // ARGV[2] = 최대 실패 허용 횟수
    // RETURN  = 증가 후 현재 횟수 / 0 = 최대 횟수 도달(계정 잠금 신호, 키 삭제 완료)
    public final static String incrementLoginFail =
            "local count = redis.call('INCR', KEYS[1])\n" +
            "if count == 1 then\n" +
            "    redis.call('EXPIRE', KEYS[1], ARGV[1])\n" +
            "end\n" +
            "if count >= tonumber(ARGV[2]) then\n" +
            "    redis.call('DEL', KEYS[1])\n" +
            "    return 0\n" +
            "end\n" +
            "return count\n";

    // 비밀번호 재설정 인증 코드 검증 + 실패 횟수 제한을 한 번에 원자적으로 처리
    // KEYS[1]=authCodeKey, KEYS[2]=passwordResetVerifiedKey, KEYS[3]=실패 카운터 키
    // ARGV[1]=입력된 인증코드, ARGV[2]=인증완료 플래그 TTL(초), ARGV[3]=실패 카운터 TTL(초), ARGV[4]=최대 실패 허용 횟수
    // RETURN  = 0: 인증 성공(인증코드 삭제 + 인증완료 플래그 세팅 + 카운터 삭제)
    //           1 이상: 불일치, 지금까지의 실패 횟수 (첫 실패 시 카운터 TTL 세팅)
    //           -1: 불일치이면서 최대 횟수 도달 — 인증코드/인증완료 플래그/카운터를 전부 지웠다(계정 동결 신호)
    public final static String checkPasswordResetAuthCode =
            "local authCode = redis.call('get', KEYS[1])\n" +
            "if authCode and authCode == ARGV[1] then\n" +
            "    redis.call('del', KEYS[1], KEYS[3])\n" +
            "    redis.call('set', KEYS[2], 'verified', 'EX', ARGV[2])\n" +
            "    return 0\n" +
            "end\n" +
            "local count = redis.call('incr', KEYS[3])\n" +
            "if count == 1 then\n" +
            "    redis.call('expire', KEYS[3], ARGV[3])\n" +
            "end\n" +
            "if count >= tonumber(ARGV[4]) then\n" +
            "    redis.call('del', KEYS[1], KEYS[2], KEYS[3])\n" +
            "    return -1\n" +
            "end\n" +
            "return count\n";

    // 약관 문서(ConsentDocument) 교체 시 "현재 문서 목록" 캐시 + 회원 정보 캐시(member-info-key-*)를
    // 함께 지우던 로직(task.md 추가 지시 2차 5번)은 예전엔 여기 evictConsentAndMemberCache Lua
    // 스크립트로 SCAN(cursor)+UNLINK를 원자적으로 처리했으나, task.md 1~6번 지시로 SCAN 커서 순회를
    // 애플리케이션 레벨로 옮기고 UNLINK는 pipeline으로 개별 발행하도록 바뀌었다 —
    // RedisUserInfoService.evictKeysByPattern 참고.
}
