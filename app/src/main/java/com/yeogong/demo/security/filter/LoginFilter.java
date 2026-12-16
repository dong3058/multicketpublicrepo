package com.yeogong.demo.security.filter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.exception.LoginFailureCode;
import com.yeogong.demo.exception.MailAuthError;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.member.domain.FreezeReason;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.ApiResponseUtil;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

import static com.yeogong.demo.util.jwt.TokenEnum.TOKEN_PREFIX;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
@Slf4j
public class LoginFilter extends UsernamePasswordAuthenticationFilter {
    private AuthenticationManager authenticationManager;
    private ObjectMapper objectMapper;
    private JwtUtility jwtUtility;
    private RedisUserInfoService redisUserInfoService;
    private MemberAdvanceRepository memberRepository;
    private DeviceTypeResolver deviceTypeResolver;
    private RefreshCookieSupport refreshCookieSupport;


    public LoginFilter(AuthenticationManager authenticationManager, ObjectMapper objectMapper,
                       JwtUtility jwtUtility, RedisUserInfoService redisUserInfoService, MemberAdvanceRepository memberRepository,
                       DeviceTypeResolver deviceTypeResolver, RefreshCookieSupport refreshCookieSupport) {
        this.authenticationManager=authenticationManager;
        setFilterProcessesUrl("/api/v1/member/request/login");
        this.objectMapper=objectMapper;
        this.jwtUtility=jwtUtility;
        this.redisUserInfoService=redisUserInfoService;
        this.memberRepository=memberRepository;
        this.deviceTypeResolver=deviceTypeResolver;
        this.refreshCookieSupport=refreshCookieSupport;

    }

    @Override
    public void setFilterProcessesUrl(String filterProcessesUrl) {
        super.setFilterProcessesUrl(filterProcessesUrl);
    }

    @Override
    public Authentication attemptAuthentication(jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) throws AuthenticationException {
        // 로그인 요청이 서버까지 도달하는지 자체를 확인하기 위한 진단용 로그 — 파싱/인증 성공 여부와
        // 무관하게 요청이 이 필터에 들어온 시점에 무조건 찍힌다. 이 로그조차 없다면 요청이 WAF/로드밸런서/
        // 리버스 프록시 등 서버 앞단에서 막히고 있다는 뜻이다.
        log.info("[로그인] 요청 수신 - remoteAddr={}, userAgent={}", request.getRemoteAddr(), request.getHeader("User-Agent"));
        try(InputStream inputStream=request.getInputStream()) {
            Map<String, String> data = objectMapper.readValue(inputStream, Map.class);
            String mail=data.get("mail");
            String password=data.get("password");
            request.setAttribute("loginEmail", mail);
            log.info("[로그인] 요청 파싱 완료 - email={}", mail);

            UsernamePasswordAuthenticationToken token=
                    new UsernamePasswordAuthenticationToken(mail,password);
            return authenticationManager.authenticate(token);
        }
        catch (InternalAuthenticationServiceException e) {
            // DaoAuthenticationProvider는 UserDetailsService가 던진 UsernameNotFoundException이 아닌 예외를 전부
            // InternalAuthenticationServiceException으로 감싸고, AbstractAuthenticationProcessingFilter는 그
            // 타입을 ERROR 로그+스택트레이스로 남긴 뒤 감싼 상태 그대로 실패 처리한다(= resolveLoginFailureCode가
            // NonMemberException/MailAuthError를 못 알아보고 코드가 사라진다). 원인이 이미 의도된 로그인 실패
            // (AuthenticationException)이면 벗겨서 다시 던져, 정상 실패 경로로 조용히 처리되게 한다.
            if (e.getCause() instanceof AuthenticationException cause) {
                throw cause;
            }
            throw e;
        }
        catch (IOException e){
            log.warn("[로그인] 요청 본문 파싱 실패 - remoteAddr={}", request.getRemoteAddr(), e);
            // AuthenticationException이 아닌 RuntimeException은 AbstractAuthenticationProcessingFilter의
            // doFilter가 가로채지 못해 unsuccessfulAuthentication으로 가지 않고 필터 체인 밖으로 그대로
            // 새어나가 500이 된다 — AuthenticationServiceException(AuthenticationException의 "시스템
            // 문제로 인증을 완료할 수 없음" 전용 서브타입)으로 던져야 정상 라우팅된다.
            throw new AuthenticationServiceException("유저 정보 파싱중 발생한 에러", e);
        }
    }

    @Override
    protected void unsuccessfulAuthentication(HttpServletRequest request, HttpServletResponse response, AuthenticationException failed) throws IOException, ServletException {
        log.info("[로그인] 인증 실패 - email={}, reason={}: {}",
                request.getAttribute("loginEmail"), failed.getClass().getSimpleName(), failed.getMessage());
        if(failed.getClass().getSimpleName().equals("BadCredentialsException")){
            String email = (String) request.getAttribute("loginEmail");
            if (email == null) {
                sendErrorResponse(response, HttpStatus.BAD_REQUEST, "비밀번호 불일치");
                return;
            }
            // 앱이 동결 전에 경고할 수 있도록 남은 시도 횟수를 data.remainingAttempts로 함께 내려준다
            // (메시지 문구는 예전 그대로 둔다 — 문구를 파싱하던 클라이언트가 깨지지 않게).
            Long failCount = redisUserInfoService.incrementLoginFailCount(email);
            if (failCount == 0) {
                memberRepository.freezeMemberByEmail(email, FreezeReason.LOGIN_FAILURE);
                sendErrorResponse(response, HttpStatus.LOCKED,
                        "로그인 " + RedisUserInfoService.MAX_LOGIN_FAIL_COUNT + "회 실패로 계정이 동결되었습니다.",
                        Map.of("remainingAttempts", 0));
                return;
            }
            long remaining = RedisUserInfoService.MAX_LOGIN_FAIL_COUNT - failCount;
            sendErrorResponse(response, HttpStatus.BAD_REQUEST, "비밀번호 불일치-" + remaining + "회남았습니다",
                    Map.of("remainingAttempts", remaining));
            return ;
        }
        // task.md 4-1 — 존재하지 않는 회원/승인 대기/휴면/이메일 미인증 네 가지가 전부 401 하나로만
        // 오고 본문으로 구분이 안 됐다. NonMemberException/MailAuthError가 들고 있는 LoginFailureCode를
        // 응답 envelope(data)에 실어 클라이언트가 안내 화면을 분기할 수 있게 한다.
        String code = resolveLoginFailureCode(failed);
        // BANNED만 403 — JwtAuthFilter(§5)/TokenRefreshService가 이미 정지 회원을 403으로 응답하고
        // 있어 그쪽과 상태코드를 맞춘다. 나머지 코드(MEMBER_NOT_FOUND/PENDING/FROZEN/EMAIL_NOT_VERIFIED)는
        // 여전히 401 그대로 둔다.
        HttpStatus httpStatus = LoginFailureCode.MEMBER_BANNED.name().equals(code)
                ? HttpStatus.FORBIDDEN : HttpStatus.UNAUTHORIZED;
        sendErrorResponse(response, httpStatus, failed.getMessage(), code);
    }

    private String resolveLoginFailureCode(AuthenticationException failed) {
        if (failed instanceof NonMemberException nonMemberException && nonMemberException.getCode() != null) {
            return nonMemberException.getCode().name();
        }
        if (failed instanceof MailAuthError mailAuthError && mailAuthError.getCode() != null) {
            return mailAuthError.getCode().name();
        }
        return null;
    }

    @Override
    protected void successfulAuthentication(jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response, jakarta.servlet.FilterChain chain, Authentication authResult) throws IOException, ServletException {
        try {
            // 웹/앱 응답 형식 분기(writeTokens)를 위해 User-Agent로 OS를 판별한다 — refresh 세션 자체는
            // 더 이상 OS 단위가 아니라 토큰 자체로 구분되므로(setLoginUserInfo), 여기서는 응답 포맷
            // 목적으로만 쓰인다. User-Agent가 없거나 알 수 없는 값이면 DeviceTypeResolver가 WEB으로
            // 폴백하므로 로그인 자체가 막히지 않는다.
            DeviceType deviceType = deviceTypeResolver.resolve(request);

            CustomUserDetail customUserDetail = (CustomUserDetail) authResult.getPrincipal();
            Member member = customUserDetail.getMember();
            log.info("[로그인] 인증 성공 - memberId={}, memberType={}, email={}",
                    member.getId(), member.getMemberType(), member.getEmail());
            redisUserInfoService.resetLoginFailCount(member.getEmail());
            String accessToken = jwtUtility.genAccessToken(member.getId());
            String refreshToken = jwtUtility.genRefreshToken(member.getId());
            settingUserData(member,refreshToken);
            writeTokens(response, deviceType, accessToken, refreshToken);
            memberRepository.updateLastLoginAt(member.getId());
        }
        catch (Exception e){
            log.info("인증 성공 수행중 에러발생:{}",e.getMessage());
            sendErrorResponse(response,HttpStatus.BAD_REQUEST,e.getMessage());
        }
    }

    // 웹: access는 헤더 + refresh는 httpOnly 쿠키. 앱(Android/iOS): access·refresh 둘 다 JSON body.
    // DeviceTypeResolver가 User-Agent로 판별한 OS를 그대로 재사용한다(같은 요청에서 두 번 파싱하지 않도록).
    private void writeTokens(HttpServletResponse response, DeviceType deviceType,
                             String accessToken, String refreshToken) throws IOException {
        if (deviceType != DeviceType.WEB) {
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            response.setStatus(200);
            objectMapper.writeValue(response.getWriter(),
                    Map.of("accessToken", accessToken, "refreshToken", refreshToken));
        } else {
            response.setHeader(AUTHORIZATION, TOKEN_PREFIX.getValue() + accessToken);
            refreshCookieSupport.attach(response, refreshToken);
            response.setStatus(200);
        }
    }
    // JwtAuthFilter.getMemberInfo()의 캐시 히트 경로가 이 값을 Member.class로 역직렬화하므로,
    // 여기서도 (DB 폴백 경로와 동일하게) Member 엔티티 원본을 그대로 캐싱해야 한다 — MemberResponse처럼
    // 필드가 다른 DTO를 넣으면 다음 요청에서 역직렬화가 실패해 "없는 회원입니다"로 막힌다.
    // 기기 구분은 더 이상 OS(DeviceType)가 아니라 refresh 토큰 자체이므로 세션 저장에는 deviceType이
    // 필요 없다 — writeTokens의 응답 형식 분기에만 쓰인다.
    private void settingUserData(Member member, String refreshToken) throws JsonProcessingException {
        redisUserInfoService.setLoginUserInfo(member.getId(),
                objectMapper.writeValueAsString(member), refreshToken);
    }

    private void sendErrorResponse(HttpServletResponse response, HttpStatus httpStatus, String message) throws
            IOException {
        sendErrorResponse(response, httpStatus, message, null);
    }

    // task.md 4-1 — 나머지 응답들과 동일한 ApiResponseUtil(msg/data) envelope으로 통일한다. 예전엔 이 필터만
    // 별도로 {"message":...} 형태를 직접 조립해서 내려줬는데(다른 모든 에러 응답의 "msg" 필드와 이름부터
    // 어긋났다), objectMapper로 직렬화하면서 code(LoginFailureCode 등)도 data에 함께 실을 수 있게 한다.
    private void sendErrorResponse(HttpServletResponse response, HttpStatus httpStatus, String message, Object data) throws
            IOException {
        response.setStatus(httpStatus.value());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        ApiResponseUtil<Object> body = data != null
                ? ApiResponseUtil.FailApiResponse(message, data)
                : ApiResponseUtil.FailApiResponse(message);
        objectMapper.writeValue(response.getWriter(), body);
    }
}
