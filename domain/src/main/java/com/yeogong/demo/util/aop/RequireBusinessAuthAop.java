package com.yeogong.demo.util.aop;

import com.yeogong.demo.exception.BusinessAuthRequiredException;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Aspect
@Component
@Order(AopOrder.ACCESS_CHECK)
@RequiredArgsConstructor
public class RequireBusinessAuthAop {

    private final MemberService memberService;

    @Around("@annotation(com.yeogong.demo.util.annotation.RequireBusinessAuth)")
    public Object checkBusinessAuth(ProceedingJoinPoint joinPoint) throws Throwable {
        Member member = memberService.securityMemberRead();

        if (!Boolean.TRUE.equals(member.getBusinessAuthCompleted())) {
            throw new BusinessAuthRequiredException("계좌 인증이 필요합니다. 계좌 등록을 먼저 진행해주세요.");
        }

        return joinPoint.proceed();
    }
}
