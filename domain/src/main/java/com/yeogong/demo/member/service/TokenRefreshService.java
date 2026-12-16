package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.exception.RefreshTokenInvalidException;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberStatusMessages;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.port.MemberAuthStore;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.TokenEnum;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * refresh 토큰으로 access 토큰만 새로 발급한다 — JwtAuthFilter가 만료된 access를 만나면
 * 더 이상 스스로 재발급하지 않고 클라이언트에게 이 엔드포인트를 호출하라고 401을 돌려주는 것으로
 * 역할이 바뀌었다. refresh 자체는 고정(회전 없음, 30일 유지)이라 성공 경로에서 Redis 쓰기가 없다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenRefreshService {

    private final JwtUtility jwtUtility;
    private final MemberAuthStore redisUserInfoService;
    private final MemberPort memberPort;

    public String reissueAccessToken(String refreshToken) {
        if (!jwtUtility.validToken(refreshToken)) {
            throw new RefreshTokenInvalidException("유효하지 않은 refresh 토큰입니다. 다시 로그인해주세요");
        }
        if (jwtUtility.isExpire(refreshToken)) {
            throw new RefreshTokenInvalidException("refresh 토큰이 만료되었습니다. 다시 로그인해주세요");
        }
        if (!jwtUtility.isCategory(refreshToken, TokenEnum.REFRESH)) {
            // access 토큰을 이 자리에 잘못 넣어 보낸 경우 등 — category 클레임 없이는 서명만 맞으면
            // 통과해버리는 구멍이라 명시적으로 막는다.
            throw new RefreshTokenInvalidException("refresh 토큰이 아닙니다");
        }

        Claims claims = jwtUtility.getClaims(refreshToken);
        Long memberId = claims.get("id", Long.class);

        // 기기 구분은 더 이상 OS(DeviceType)가 아니라 refresh 토큰 자체다 — 요청 토큰이
        // 그 회원의 세션 FIFO 리스트에 여전히 살아있는지만 확인한다.
        if (!redisUserInfoService.isActiveSession(memberId, refreshToken)) {
            // 로그아웃했거나, 최대 기기 수 초과로 밀려났거나, 서버가 재시작 전 발급했던 예전 세션이거나 —
            // 원인과 무관하게 클라이언트가 할 일은 재로그인뿐이라 예외 타입/상태코드는 하나로 묶는다.
            // 다만 메시지에는 있을 수 있는 원인을 짧게 다 나열한다 — "로그아웃한 적 없는데 로그인이
            // 풀렸다"는 사용자가 다른 기기에서 로그인해 밀려난 경우일 수 있다는 걸 알 수 있어야
            // 문의가 줄어든다(원인별로 메시지를 분기하려면 Redis에 "밀려난 세션" 마커를 별도로 남겨야
            // 해서 그 정도 구조 변경 없이, 메시지 문구 하나로 가능한 원인을 다 전달하는 선에서 그친다).
            throw new RefreshTokenInvalidException(
                    "세션이 만료되었거나, 로그아웃되었거나, 다른 기기에서 로그인하여 최대 동시 로그인 " +
                            "기기 수(3대)를 초과해 로그아웃된 기기입니다. 다시 로그인해주세요");
        }

        Member member = memberPort.findById(memberId)
                .filter(m -> !m.isDeleted())
                .orElseThrow(() -> new RefreshTokenInvalidException("존재하지 않는 회원입니다"));
        if (member.getMemberStatus() != MemberStatus.COMPLETE) {
            // BANNED만 403 — JwtAuthFilter(§5)가 이미 모든 non-COMPLETE 상태를 403으로 응답하고
            // 있어 그쪽과 맞춘다. 여기서 나머지(PENDING/FROZEN)까지 403으로 바꾸지 않는 이유는
            // 로컬 로그인(LoginFilter)이 그 두 상태는 여전히 401로 응답해 그쪽과 어긋나기
            // 때문이다 — BANNED만 두 경로(로컬 로그인/재발급) 모두에서 이미 403으로 통일했다.
            HttpStatus status = member.getMemberStatus() == MemberStatus.BANNED
                    ? HttpStatus.FORBIDDEN : HttpStatus.UNAUTHORIZED;
            throw new RefreshTokenInvalidException(MemberStatusMessages.resolve(member.getMemberStatus()), status);
        }

        log.info("memberId:{}에 대한 access 토큰이 refresh 기반으로 재발급되었습니다", memberId);
        return jwtUtility.genAccessToken(memberId);
    }
}
