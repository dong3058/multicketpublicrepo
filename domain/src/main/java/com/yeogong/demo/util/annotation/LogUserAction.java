package com.yeogong.demo.util.annotation;

import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.RefType;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface LogUserAction {
    ActionType actionType();
    RefType refType();
    MemberSource memberSource() default MemberSource.SECURITY_CONTEXT;

    enum MemberSource {
        /** 일반 API — SecurityContextHolder에서 인증 회원을 가져온다 */
        SECURITY_CONTEXT,
        /** 웹훅 등 비인증 컨텍스트 — 첫 번째 Long 인자를 orderId로 보고 Order에서 회원을 조회한다 */
        ORDER
    }
}
