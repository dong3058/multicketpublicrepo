package com.yeogong.demo.util.aop;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.performancenotice.port.PerformanceNoticePort;
import com.yeogong.demo.exception.AccessForbiddenException;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.util.annotation.IsWriter;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Arrays;

@Aspect
@Component
@Order(AopOrder.ACCESS_CHECK)
@RequiredArgsConstructor
public class CheckIsWriterAop {

    private final MemberService memberService;
    private final PerformancePort performancePort;
    private final PerformanceNoticePort performanceNoticePort;

    @Around("@annotation(isWriter)")
    public Object checkIsWriter(ProceedingJoinPoint joinPoint, IsWriter isWriter) throws Throwable {

        Member member = memberService.securityMemberRead();

        Long targetId = (Long) Arrays.stream(joinPoint.getArgs())
                .filter(x -> x instanceof Long)
                .findFirst()
                .orElseThrow(() -> new RuntimeException("@IsWriter에 해당하는 Long 파라미터가 없습니다"));

        switch (isWriter.provideContentType()) {
            case PERFORMANCE -> {
                Long ownerId = performancePort.findMemberIdByPerformanceId(targetId)
                        .orElseThrow(() -> new ResourceNotFoundException("없는 공연입니다"));

                if (ownerId == null || !ownerId.equals(member.getId())) {
                    throw new AccessForbiddenException("수정·삭제 권한이 없습니다");
                }
            }
            case PERFORMANCE_NOTICE -> {
                Long ownerId = performanceNoticePort.findOwnerIdByNoticeId(targetId)
                        .orElseThrow(() -> new ResourceNotFoundException("없는 공지입니다"));

                if (ownerId == null || !ownerId.equals(member.getId())) {
                    throw new AccessForbiddenException("수정·삭제 권한이 없습니다");
                }
            }
        }
        return joinPoint.proceed();
    }
}
