package com.yeogong.demo.mail.service;

import com.yeogong.demo.mail.domain.EmailType;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * 동결(FROZEN) 계정 해제용 인증코드 메일. {@link AuthMailSend}와 같은 템플릿을 쓰지만 코드를 Redis에
 * 저장하지 않는다 — 발송 제한(유효 코드 존재, 시간당 횟수) 확인과 코드 저장은
 * {@code RedisUserInfoService.issueFrozenAuthCode}가 발송 전에 한 번에 끝내고, 이 클래스는 메일만 보낸다.
 */
@Component
public class FrozenAuthMailSend extends AbstractMailSend {

    public FrozenAuthMailSend(JavaMailSender javaMailSender, SpringTemplateEngine templateEngine,
                              TaskExecutor asyncSendThread) {
        super(javaMailSender, templateEngine, asyncSendThread);
    }

    @Override
    public EmailType checkType() {
        return EmailType.FROZEN_AUTH;
    }

    @Override
    protected String makeSubject() {
        return "회원 인증 메일 발송";
    }

    @Override
    protected String makeBody(String email, Object data) {
        Context context = new Context();
        context.setVariable("인증코드", (String) data);
        return templateEngine.process("mail/auth-code", context);
    }
}
