package com.yeogong.demo.mail.service;

import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.mail.domain.MemberRejectMailData;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * 창작자 가입 승인 문의(MEMBER_STATUS)가 반려됐음을 신청자에게 거절사유와 함께 안내하는 메일.
 * {@code InquiryService#handleReject}에서 회원 row를 하드 삭제하기 직전에 이메일을 미리 뽑아
 * outbox 이벤트로 적재하고, 실제 발송은 트랜잭션 커밋 → CDC → RabbitMQ를 거쳐
 * {@code RabbitMqManager}의 outbox 소비 로직이 처리한다.
 */
@Component
public class MemberRejectMailSend extends AbstractMailSend {

    public MemberRejectMailSend(JavaMailSender javaMailSender, SpringTemplateEngine templateEngine,
                                TaskExecutor asyncSendThread) {
        super(javaMailSender, templateEngine, asyncSendThread);
    }

    @Override
    public EmailType checkType() {
        return EmailType.MEMBER_STATUS_REJECT;
    }

    @Override
    protected String makeSubject() {
        return "창작자 가입 승인 거절 안내";
    }

    @Override
    protected String makeBody(String email, Object data) {
        MemberRejectMailData mailData = (MemberRejectMailData) data;
        Context context = new Context();
        context.setVariable("닉네임", mailData.nickName());
        context.setVariable("거절사유", mailData.rejectReason());
        return templateEngine.process("mail/member-reject", context);
    }
}
