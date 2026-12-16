package com.yeogong.demo.security.filter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.shaded.gson.JsonParseException;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.MemberStatusMessages;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import com.yeogong.demo.util.ApiResponseUtil;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.TokenEnum;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;


import java.io.IOException;
import java.util.Optional;

public class JwtAuthFilter extends OncePerRequestFilter{
    public JwtAuthFilter(RedisUserInfoService redisUserInfoService, JwtUtility jwtUtility, MemberAdvanceRepository memberRepository, ObjectMapper objectMapper) {
        this.redisUserInfoService = redisUserInfoService;
        this.jwtUtility = jwtUtility;
        this.memberRepository=memberRepository;
        this.objectMapper=objectMapper;
    }

    private RedisUserInfoService redisUserInfoService;
    private JwtUtility jwtUtility;
    private MemberAdvanceRepository memberRepository;

    private ObjectMapper objectMapper;


    // 경로 예외 규칙은 JwtAuthPathPolicy에 모아두고 Swagger 문서 생성기와 공유한다.

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) throws ServletException {
        return JwtAuthPathPolicy.isFreePassPath(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {


        // Bug 1 수정: "Bearer " 접두사 제거 후 순수 토큰만 추출
        String token = jwtUtility.getTokenFromHeader(request.getHeader("Authorization"));

        // 이메일 찾기(EMAIL_FIND)는 로그인 없이 호출돼야 하므로, 토큰 자체를 안 보낸 경우에 한해
        // 익명으로 통과시킨다 — 토큰을 보냈다면(IDENTITY 등 기존 로그인 플로우) 아래에서 그대로 검증한다.
        if (token == null && JwtAuthPathPolicy.isOptionalAuthPath(request.getRequestURI())) {
            filterChain.doFilter(request, response);
            return;
        }

        if (token == null || !jwtUtility.validToken(token)) {
            sendErrorResponse(response, HttpStatus.BAD_REQUEST, "토큰이 없거나 유효하지 않는 토큰입니다");
            return;
        }

        // category 클레임 검증 — access/refresh 토큰은 구조가 동일해서(id, exp만 다름) 이 체크가
        // 없으면 refresh 토큰을 그대로 Authorization 헤더에 넣어도 서명 검증만 통과하면 인증돼버린다.
        if (!jwtUtility.isCategory(token, TokenEnum.ACCESS)) {
            sendErrorResponse(response, HttpStatus.BAD_REQUEST, "access 토큰이 아닙니다");
            return;
        }

        // task.md 8번 — 만료 시 이 필터가 조용히 재발급해주던 로직을 제거했다. 이제 만료된 access는
        // 그냥 401로 돌려주고, 클라이언트가 POST /api/member/token/refresh(TokenRefreshService)를
        // 명시적으로 호출해 재발급받아야 한다 — OS별 refresh 세션 구분(User-Agent 기반, DeviceTypeResolver)이
        // 생기면서 "memberId만으로 refresh 존재 여부 확인" 방식으로는 어느 OS의 세션인지 알 수 없어 이 필터
        // 내부에서 조용히 재발급하는 방식 자체가 더 이상 성립하지 않는다.
        if (jwtUtility.isExpire(token)) {
            sendErrorResponse(response, HttpStatus.UNAUTHORIZED,
                    "토큰이 만료되었습니다. /api/member/token/refresh로 재발급받거나 다시 로그인해주세요");
            return;
        }

        Claims claims = jwtUtility.getClaims(token);
        Long memberId = claims.get("id", Long.class);

        Optional<Member> member = getMemberInfo(memberId);
        if (member.isEmpty()) {
            sendErrorResponse(response, HttpStatus.BAD_REQUEST, "없는 회원입니다");
            return;
        }

        MemberStatus status = member.get().getMemberStatus();
        if (status != MemberStatus.COMPLETE) {
            // task.md 4-1 — PENDING/FROZEN/BANNED가 전부 같은 문구("계정 상태를 확인해 주세요" 부류) 하나로
            // 뭉뚱그려져 클라이언트가 안내 화면을 나눌 수 없었다. data에 memberStatus를 그대로 실어준다.
            sendErrorResponse(response, HttpStatus.FORBIDDEN, MemberStatusMessages.resolve(status), status.name());
            return;
        }


        //본인 인증 안되었으면서  본인인증 외의 페이지 조회시(jwt가 요구 되는 케이스에만)
        // 관객(AUDIENCE)은 authCheck 값은 그대로 남기되 이 게이트만 적용하지 않는다 — 본인인증 없이
        // 이름/휴대폰 직접 입력(PATCH /api/member/me)으로 이용하는 기간이다. 창작자 등은 기존대로 막는다.
        if (member.get().getMemberType() != MemberType.AUDIENCE
                && !Boolean.TRUE.equals(member.get().getAuthCheck())
                && !JwtAuthPathPolicy.isAuthCheckExempt(request.getRequestURI(), request.getMethod())) {
            sendErrorResponse(response, HttpStatus.PRECONDITION_REQUIRED, "본인인증이 필요합니다. 본인인증을 먼저 진행해주세요");
            return;
        }

        CustomUserDetail customUserDetail = new CustomUserDetail(member.get());
        Authentication auth = new UsernamePasswordAuthenticationToken(
                customUserDetail, null, customUserDetail.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);
        filterChain.doFilter(request, response);

    }


    private Optional<Member> getMemberInfo(Long memberId){
        try {
            String memberInfo = redisUserInfoService.getUserInfo(memberId);
            if (memberInfo == null) {
                Optional<Member> data = memberRepository.findById(memberId);
                if (data.isEmpty()||data.get().isDeleted()) {
                    return Optional.empty();
                }
                redisUserInfoService.setRedisUserInfo(memberId, objectMapper.writeValueAsString(data.get()));
                return data;
            } else {
                return Optional.of(objectMapper.readValue(memberInfo, Member.class));
            }
        }
        catch (JsonProcessingException e){
            return Optional.empty();
        }
    }

    private void sendErrorResponse(HttpServletResponse response, HttpStatus httpStatus, String message) throws
            IOException {
        sendErrorResponse(response, httpStatus, message, null);
    }

    private void sendErrorResponse(HttpServletResponse response, HttpStatus httpStatus, String message, String code) throws
            IOException {
        response.setStatus(httpStatus.value());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        ApiResponseUtil<String> body = code != null
                ? ApiResponseUtil.FailApiResponse(message, code)
                : ApiResponseUtil.FailApiResponse(message);
        objectMapper.writeValue(response.getWriter(), body);
    }
}
