package com.yeogong.demo.mail.port;

import com.yeogong.demo.mail.domain.EmailType;

public interface MailSend {
    EmailType checkType();
    void sendMail(String email,Object data);
}
