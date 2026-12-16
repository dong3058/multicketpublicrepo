package com.yeogong.demo.security.service;

import com.yeogong.demo.userlog.domain.DeviceType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * User-Agent로 WEB/ANDROID/IOS를 판별한다 — task.md 8번(JWT access/refresh 핸들링 개편)이 요구하는
 * "웹은 access=헤더/refresh=쿠키, 앱은 access·refresh 둘 다 body" 분기에 쓰인다.
 *
 * <p>앱이 보내는 User-Agent는 "Multicket/1.0.0 (iOS)" / "Multicket/1.0.0 (Android)" 형식의 자체
 * 커스텀 문자열이라, 실제 브라우저 UA 패턴을 정교하게 매칭하는 범용 파서(ua_parser)가 필요 없다 —
 * 예전에 ua_parser를 썼을 때는 오히려 커스텀 UA를 인식 못 해 iOS가 WEB으로 오판별되는 버그가 있었고
 * (Android는 문자열에 "Android"만 있어도 매치되는 느슨한 규칙 덕에 우연히 동작했다), 그 우회책으로
 * 추가했던 raw 문자열 검사가 사실상 유일하게 필요한 로직이었다. 그래서 ua_parser 의존성 자체를
 * 제거하고 raw 문자열 검사만 남겼다.</p>
 *
 * <p>{@code UserLogAop}도 같은 목적(User-Agent → DeviceType)의 판별 로직을 별도로 갖고 있다 — 그쪽은
 * 로그 적재용 부가 정보라 실패해도 안전하지만, 이 클래스는 토큰 전송 방식을 가르는 실제 인증 로직이라
 * 의도적으로 분리했다. 로직이 갈라지면 안 되는 상황이 생기면 그때 하나로 합친다.</p>
 */
@Component
public class DeviceTypeResolver {

    public DeviceType resolve(HttpServletRequest request) {
        String userAgent = request.getHeader("User-Agent");
        if (userAgent == null) {
            return DeviceType.WEB;
        }
        String lower = userAgent.toLowerCase(Locale.ROOT);
        if (lower.contains("ios")) {
            return DeviceType.IOS;
        }
        if (lower.contains("android")) {
            return DeviceType.ANDROID;
        }
        return DeviceType.WEB;
    }

    public boolean isApp(HttpServletRequest request) {
        return resolve(request) != DeviceType.WEB;
    }
}
