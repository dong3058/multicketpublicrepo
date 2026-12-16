package com.yeogong.demo.security.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.exception.LoginFailureCode;
import com.yeogong.demo.exception.MailAuthError;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.port.MemberAuthStore;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.Optional;
@Service
public class CustomUserDetailService implements UserDetailsService {
    private MemberPort memberPort;
    private MailService mailService;
    private MemberAuthStore redisUserInfoService;


    public CustomUserDetailService(MemberPort memberPort
            ,MailService mailService,MemberAuthStore redisUserInfoService) {

        this.memberPort=memberPort;
        this.mailService=mailService;
        this.redisUserInfoService=redisUserInfoService;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {

        Optional<Member> member=memberPort.findByEmail(username);
        if(member.isEmpty()||member.get().getLoginType()!= LoginType.LOCAL){
            throw new NonMemberException("존재하지 않는 회원입니다", LoginFailureCode.MEMBER_NOT_FOUND);
        }
        // 탈퇴(DELETED) 회원은 MQ 후처리가 member row를 하드 삭제하기 전 잠깐 남아 있는 것뿐이라 없는 회원으로 본다.
        if(member.get().isDeleted()){
            throw new NonMemberException("존재하지 않는 회원입니다", LoginFailureCode.MEMBER_NOT_FOUND);
        }
        if(member.get().getMemberStatus().equals(MemberStatus.PENDING)){
            throw new NonMemberException("아직 처리 대기중인 회원입니다", LoginFailureCode.MEMBER_PENDING);
        }
        if(member.get().getMemberStatus().equals(MemberStatus.FROZEN)){
            mailService.sendFrozenAuthCode(member.get().getEmail());
            throw new MailAuthError(MailAuthError.FROZEN_MESSAGE, LoginFailureCode.MEMBER_FROZEN);
        }
        // BANNED를 여기서 따로 걸러내지 않으면 이 회원은 PENDING/FROZEN 어느 분기에도 안 걸리고
        // 아래 "COMPLETE가 아니면 이메일 인증부터" 분기로 떨어져, 정지 사유와 무관하게
        // 이메일 인증코드 메일을 다시 받고 "이메일 인증부터 진행해주세요" 오류를 보게 된다.
        if(member.get().getMemberStatus().equals(MemberStatus.BANNED)){
            throw new NonMemberException("정지된 회원입니다", LoginFailureCode.MEMBER_BANNED);
        }
        if(!member.get().getMemberStatus().equals(MemberStatus.COMPLETE)
                && !redisUserInfoService.checkAndDeleteEmailVerified(member.get().getEmail())){
            mailService.sendAuthCode(member.get().getEmail(),EmailType.AUTH);
            throw new MailAuthError("이메일 인증부터 진행 해주세요", LoginFailureCode.EMAIL_NOT_VERIFIED);
        }

        return new CustomUserDetail(member.get());
    }
}
