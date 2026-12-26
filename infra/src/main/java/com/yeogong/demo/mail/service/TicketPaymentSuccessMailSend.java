package com.yeogong.demo.mail.service;

import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.mail.domain.TicketMailData;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

@Component
public class TicketPaymentSuccessMailSend extends AbstractMailSend {

    private final TicketMailTemplateSupport templateSupport;

    public TicketPaymentSuccessMailSend(JavaMailSender javaMailSender, SpringTemplateEngine templateEngine,
                                        TaskExecutor asyncSendThread, TicketMailTemplateSupport templateSupport) {
        super(javaMailSender, templateEngine, asyncSendThread);
        this.templateSupport = templateSupport;
    }

    @Override
    public EmailType checkType() {
        return EmailType.TICKET_PAYMENT_SUCCESS;
    }

    @Override
    protected String makeSubject() {
        return "[멀티켓] 예매가 확정되었습니다";
    }

    @Override
    protected String makeSubject(Object data) {
        return "[멀티켓] " + templateSupport.subjectTitle((TicketMailData) data) + " 예매가 확정되었습니다";
    }

    @Override
    protected String makeBody(String email, Object data) {
        TicketMailData mailData = (TicketMailData) data;
        Context context = templateSupport.baseContext(mailData);
        context.setVariable("paymentMethod", mailData.paymentMethod());
        context.setVariable("amount", mailData.amount());
        return templateEngine.process("mail/ticket-payment-success", context);
    }
}
