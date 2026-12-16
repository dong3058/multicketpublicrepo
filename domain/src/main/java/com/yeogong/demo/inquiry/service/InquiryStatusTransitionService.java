package com.yeogong.demo.inquiry.service;

import com.yeogong.demo.inquiry.Inquiry;
import com.yeogong.demo.inquiry.InquiryEvent;
import com.yeogong.demo.inquiry.InquiryStatus;
import com.yeogong.demo.inquiry.exception.InvalidInquiryStatusTransitionException;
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
 * {@code InquiryStateMachineConfig}에 정의된 규칙에 따라 {@link Inquiry#updateStatus}를 실행한다.
 * 이미 COMPLETED/REJECTED로 종료된 문의를 다시 처리하려는 시도는 여기서 거부된다 — 특히 REJECT는
 * 회원 삭제 같은 부수효과를 동반하므로, 이 가드가 없으면 재처리 요청마다 그 부수효과가 반복될 수 있다.
 */
@Service
@RequiredArgsConstructor
public class InquiryStatusTransitionService {

    private final StateMachineFactory<InquiryStatus, InquiryEvent> inquiryStateMachineFactory;

    public InquiryStatus transition(Inquiry inquiry, InquiryEvent event) {
        InquiryStatus currentStatus = inquiry.getInquiryStatus();

        StateMachine<InquiryStatus, InquiryEvent> stateMachine = inquiryStateMachineFactory.getStateMachine(UUID.randomUUID());
        stateMachine.stopReactively().block();
        stateMachine.getStateMachineAccessor().doWithAllRegions(access ->
                access.resetStateMachineReactively(new DefaultStateMachineContext<>(currentStatus, null, null, null)).block());
        stateMachine.startReactively().block();

        Message<InquiryEvent> message = MessageBuilder.withPayload(event).build();
        List<StateMachineEventResult<InquiryStatus, InquiryEvent>> results =
                stateMachine.sendEventCollect(Mono.just(message)).block();
        stateMachine.stopReactively().block();

        boolean accepted = results != null && results.stream()
                .anyMatch(result -> result.getResultType() == StateMachineEventResult.ResultType.ACCEPTED);

        if (!accepted) {
            throw new InvalidInquiryStatusTransitionException(
                    "허용되지 않는 문의 상태 전이입니다: " + currentStatus + " --(" + event + ")--> ?");
        }

        InquiryStatus newStatus = stateMachine.getState().getId();
        inquiry.updateStatus(newStatus);
        return newStatus;
    }
}
