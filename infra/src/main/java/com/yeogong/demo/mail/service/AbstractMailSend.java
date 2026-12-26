package com.yeogong.demo.mail.service;

import com.yeogong.demo.mail.port.MailSend;

import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.util.concurrent.CompletableFuture;
@RequiredArgsConstructor
@Slf4j
public abstract class AbstractMailSend implements MailSend {
    @Value("${spring.mail.username}")
    protected String sender;
    protected final JavaMailSender javaMailSender;
    protected final SpringTemplateEngine templateEngine;
    protected abstract String makeSubject();
    protected abstract  String makeBody(String email,Object data);
    private final TaskExecutor asyncSendThread;

    // 제목에 본문 데이터(공연명 등)를 넣어야 하는 메일만 재정의한다. 기본은 고정 제목.
    protected String makeSubject(Object data) {
        return makeSubject();
    }

    @Override
    public void sendMail(String email,Object data) {
        String subject=makeSubject(data);
        String body=makeBody(email,data);
        MimeMessage message=createMimeMsg(email,subject,body);
        CompletableFuture.runAsync(()-> javaMailSender.send(message),asyncSendThread)
                .exceptionally(e->{
                    log.error("메일 전송중 에러발생:{}-{}",email,e.getMessage());
                    return null;
                });
    }

    public MimeMessage createMimeMsg(String email,String subject,String body){
        MimeMessage message=javaMailSender.createMimeMessage();
        try{
            MimeMessageHelper helper =
                    new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(sender);
            helper.setSubject(subject);
            helper.setTo(email);
            helper.setText(body,true);
        }
        catch (Exception e){
            log.error("메일 생성중 에러발생:{}-{}",email,e.getMessage());
            throw new RuntimeException("서버에러 발생");
        }
        return message;
    };
}
