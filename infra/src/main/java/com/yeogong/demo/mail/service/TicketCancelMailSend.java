package com.yeogong.demo.mail.service;

import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.mail.domain.TicketMailData;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

// 메일 양식은 확정 전이라 임시 템플릿(mail/ticket-cancel)을 쓴다.
@Component
public class TicketCancelMailSend extends AbstractMailSend {

    public TicketCancelMailSend(JavaMailSender javaMailSender, SpringTemplateEngine templateEngine,
                                TaskExecutor asyncSendThread) {
        super(javaMailSender, templateEngine, asyncSendThread);
    }

    @Override
    public EmailType checkType() {
        return EmailType.TICKET_CANCEL;
    }

    @Override
    protected String makeSubject() {
        return "공연 예매 취소 안내";
    }

    @Override
    protected String makeBody(String email, Object data) {
        TicketMailData mailData = (TicketMailData) data;
        Context context = new Context();
        context.setVariable("nickName", mailData.nickName());
        context.setVariable("performanceTitle", mailData.performanceTitle());
        context.setVariable("showDateTime", mailData.showDateTime());
        context.setVariable("amount", mailData.amount());
        return templateEngine.process("mail/ticket-cancel", context);
    }
}
