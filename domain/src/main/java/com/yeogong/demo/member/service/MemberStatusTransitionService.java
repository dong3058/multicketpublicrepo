package com.yeogong.demo.member.service;

import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.exception.InvalidMemberStatusTransitionException;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.statemachine.StateMachine;
import org.springframework.statemachine.StateMachineEventResult;
import org.springframework.statemachine.config.StateMachineFactory;
import org.springframework.statemachine.support.DefaultStateMachineContext;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * {@code MemberStateMachineConfig}에 정의된 규칙에 따라 {@link Member#updateMemberStatus}를 실행한다.
 * 회원 상태를 바꾸는 모든 경로(관리자 승인/문의 처리/자동 동결/동결 해제)는 반드시 이 서비스를 거쳐야
 * 정의되지 않은 전이(예: PENDING→BANNED, BANNED→그 외)가 코드 레벨에서 막힌다.
 *
 * <p>이 앱은 WebFlux를 쓰지 않는 전형적인 Spring MVC(블로킹) 구조다. spring-statemachine의 동기 API
 * (start/stop/sendEvent(E))는 3.x에서 전부 deprecated 처리되고 Reactor(Mono/Flux) 기반으로만 남아있어서,
 * 여기서는 그 리액티브 API를 호출부에 노출하지 않고 메서드 안에서 {@code .block()}으로 즉시 소비한다 —
 * 이 클래스 밖은 여전히 완전히 블로킹 방식이다.</p>
 */
@Service
@RequiredArgsConstructor
public class MemberStatusTransitionService {

    private final StateMachineFactory<MemberStatus, MemberEvent> memberStateMachineFactory;

    public MemberStatus transition(Member member, MemberEvent event) {
        MemberStatus currentStatus = member.getMemberStatus();

        StateMachine<MemberStatus, MemberEvent> stateMachine = memberStateMachineFactory.getStateMachine(UUID.randomUUID());
        stateMachine.stopReactively().block();
        stateMachine.getStateMachineAccessor().doWithAllRegions(access ->
                access.resetStateMachineReactively(new DefaultStateMachineContext<>(currentStatus, null, null, null)).block());
        stateMachine.startReactively().block();

        Message<MemberEvent> message = MessageBuilder.withPayload(event).build();
        List<StateMachineEventResult<MemberStatus, MemberEvent>> results =
                stateMachine.sendEventCollect(Mono.just(message)).block();
        stateMachine.stopReactively().block();

        boolean accepted = results != null && results.stream()
                .anyMatch(result -> result.getResultType() == StateMachineEventResult.ResultType.ACCEPTED);

        if (!accepted) {
            throw new InvalidMemberStatusTransitionException(
                    "허용되지 않는 회원 상태 전이입니다: " + currentStatus + " --(" + event + ")--> ?");
        }

        MemberStatus newStatus = stateMachine.getState().getId();
        member.updateMemberStatus(newStatus);
        return newStatus;
    }
}
