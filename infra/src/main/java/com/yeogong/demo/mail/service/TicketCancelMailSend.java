package com.yeogong.demo.mail.service;

import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.mail.domain.TicketMailData;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

@Component
public class TicketCancelMailSend extends AbstractMailSend {

    private final TicketMailTemplateSupport templateSupport;

    public TicketCancelMailSend(JavaMailSender javaMailSender, SpringTemplateEngine templateEngine,
                                TaskExecutor asyncSendThread, TicketMailTemplateSupport templateSupport) {
        super(javaMailSender, templateEngine, asyncSendThread);
        this.templateSupport = templateSupport;
    }

    @Override
    public EmailType checkType() {
        return EmailType.TICKET_CANCEL;
    }

    @Override
    protected String makeSubject() {
        return "[멀티켓] 예매가 취소되었습니다";
    }

    @Override
    protected String makeSubject(Object data) {
        return "[멀티켓] " + templateSupport.subjectTitle((TicketMailData) data) + " 예매가 취소되었습니다";
    }

    @Override
    protected String makeBody(String email, Object data) {
        TicketMailData mailData = (TicketMailData) data;
        Context context = templateSupport.baseContext(mailData);
        long refundAmount = mailData.amount();
        context.setVariable("refundAmount", refundAmount);
        context.setVariable("originalAmount", mailData.originalAmount());
        context.setVariable("discountAmount", mailData.discountAmount());
        context.setVariable("paidAmount", mailData.paidAmount());
        // 취소수수료는 따로 저장하지 않는다 — 취소 전 결제액에서 실제 환불액을 뺀 값이 곧 수수료다.
        context.setVariable("cancelFee",
                mailData.paidAmount() != null ? Math.max(0L, mailData.paidAmount() - refundAmount) : null);
        return templateEngine.process("mail/ticket-cancel", context);
    }
}
