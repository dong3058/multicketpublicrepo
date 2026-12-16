package com.yeogong.demo.mail.service;

import com.yeogong.demo.mail.port.MailSend;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.service.MemberCacheRefresher;
import com.yeogong.demo.exception.AccessForbiddenException;
import com.yeogong.demo.exception.AccountFrozenException;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.mail.domain.MemberRejectMailData;
import com.yeogong.demo.mail.domain.TicketMailData;
import com.yeogong.demo.member.domain.FreezeReason;
import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.MemberResponse;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.member.service.MemberStatusTransitionService;
import com.yeogong.demo.member.port.MemberAuthStore;
import com.yeogong.demo.util.annotation.EmailVerified;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Random;

@Service
@RequiredArgsConstructor
@Slf4j
public class MailService {
    private final MailFactory mailFactory;
    private final MemberAuthStore redisUserInfoService;
    private final MemberPort memberPort;
    private final MemberStatusTransitionService memberStatusTransitionService;
    private final MemberCacheRefresher memberCacheRefresher;
    public void sendAuthCode(String email, EmailType emailType){
        log.info("email:{}",email);
        MailSend mailSend= mailFactory.supplyMailSend(emailType);
        String authCode = generateAuthCode();
        mailSend.sendMail(email, authCode);
        log.info("mail send end");
    }

    /**
     * POST /mail/send — 동결(FROZEN) 계정이면 재발송 제한이 걸린 {@link #sendFrozenAuthCode}로 보내고, 그 외
     * (회원가입·비밀번호 재설정 등)는 기존처럼 바로 발송한다. 제한에 걸려 메일을 보내지 않아도 호출부는 똑같이
     * 정상 응답한다 — 앱은 어느 경우든 같은 안내를 띄운다.
     */
    public void sendRequestedAuthCode(String email) {
        boolean frozen = memberPort.findByEmail(email)
                .map(m -> m.getMemberStatus() == MemberStatus.FROZEN)
                .orElse(false);
        if (frozen) {
            sendFrozenAuthCode(email);
            return;
        }
        sendAuthCode(email, EmailType.AUTH);
    }

    /**
     * 동결 계정 해제용 인증코드 발송. 유효한 코드(10분)가 아직 있거나 같은 계정에 1시간 안에 5번 보냈으면 메일을
     * 보내지 않는다 — 동결 계정은 로그인을 시도할 때마다 이 메서드가 불리므로, 제한이 없으면 시도 횟수만큼
     * 메일이 나간다. 보내지 않은 경우도 예외 없이 끝낸다.
     */
    public void sendFrozenAuthCode(String email) {
        String authCode = generateAuthCode();
        if (!redisUserInfoService.issueFrozenAuthCode(email, authCode)) {
            log.info("동결 계정 인증메일 발송 생략(유효 코드 존재 또는 시간당 한도 초과) - email={}", email);
            return;
        }
        mailFactory.supplyMailSend(EmailType.FROZEN_AUTH).sendMail(email, authCode);
    }

    private String generateAuthCode() {
        return String.format("%06d", new Random().nextInt(1000000));
    }

    // 동결(FROZEN) 계정의 인증 코드는 동결 해제(unFrozenUser)에만 쓸 수 있다 — /mail/send는 용도를 모르고 코드를 보내므로,
    // 그 코드를 다른 용도(가입 인증·이메일 변경 등)로 소비하는 이 지점에서 회원 상태로 막는다.
    public void checkAuthCode(String email, String authCode){
        assertNotFrozen(email);
        redisUserInfoService.checkAuthCodeAndMarkVerified(email, authCode);
    }

    private void assertNotFrozen(String email) {
        memberPort.findByEmail(email)
                .filter(m -> m.getMemberStatus() == MemberStatus.FROZEN)
                .ifPresent(m -> {
                    throw new AccessForbiddenException("동결된 계정은 동결 해제 인증만 할 수 있습니다");
                });
    }

    // 비밀번호 재설정 전용 — 회원가입/이메일 변경과 공유하는 인증완료 플래그가 아니라
    // 비밀번호 재설정만을 위한 별도 플래그를 세운다(RedisUserInfoService.passwordResetVerifiedKey).
    //
    // 코드 비교·실패 횟수 제한은 Redis Lua 하나가 원자적으로 처리한다. 5번째 실패에서는 Redis가 인증코드·인증완료
    // 플래그·실패 카운터를 이미 지운 상태로 잠금 신호만 돌려주므로, 여기서는 계정을 동결(FROZEN)하고 423으로
    // 알린다. 동결 해제는 POST /mail/unFrozen(새 인증코드)로 한다.
    public void checkAuthCodeForPasswordReset(String email, String authCode){
        assertNotFrozen(email);
        long result = redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(email, authCode);
        if (result == MemberAuthStore.PASSWORD_RESET_VERIFIED) {
            return;
        }
        if (result == MemberAuthStore.PASSWORD_RESET_LOCKED) {
            memberPort.freezeMemberByEmail(email, FreezeReason.PASSWORD_RESET_FAILURE);
            throw new AccountFrozenException("비밀번호 재설정 인증을 " + MemberAuthStore.MAX_PASSWORD_RESET_FAIL_COUNT
                    + "회 실패해 계정이 동결되었습니다. 이메일 인증으로 동결을 해제해주세요");
        }
        throw new IllegalArgumentException("인증코드가 올바르지 않습니다. (남은 기회 "
                + (MemberAuthStore.MAX_PASSWORD_RESET_FAIL_COUNT - result) + "회)");
    }

    // 동결 해제는 이메일 인증코드로 사용자가 직접 하는 방식을 유지한다(관리자단 수동 해제는 추후 보조 수단). 인증코드는
    // 5회 틀리면 폐기되어 메일을 다시 받아야 하며(RedisUserInfoService.checkAuthCodeAndMark), 메일 재발송은
    // sendFrozenAuthCode가 시간당 횟수로 제한한다.
    // 인증코드 검증은 @EmailVerified(EmailVerifiedAop)가 트랜잭션 시작 전에 처리한다.
    @EmailVerified(email = "#email", authCode = "#authCode")
    @Transactional
    public void unFrozenUser(String email,String authCode){
            Member member=memberPort.findByEmail(email).orElseThrow(
                    ()->new ResourceNotFoundException("없는 회원입니다"));
            member.assertUnfreezable();
            memberStatusTransitionService.transition(member, MemberEvent.UNFREEZE);
            memberCacheRefresher.refreshAfterCommit(member.getId());
    }

    /**
     * 창작자 가입 승인 문의(MEMBER_STATUS) 반려 시 거절사유를 담아 신청자에게 안내한다. 이메일 알림
     * 수신 여부 판단은 호출부({@code RabbitMqManager.processByType}의
     * {@code MEMBER_REJECTED_MAIL} 분기)가 이미 마친 뒤이므로,
     * 이 메서드는 호출되면 무조건 발송한다.
     */
    public void sendMemberRejectMail(String email, MemberRejectMailData data) {
        MailSend mailSend = mailFactory.supplyMailSend(EmailType.MEMBER_STATUS_REJECT);
        mailSend.sendMail(email, data);
    }

    /** 예매 성공·취소 안내 메일. 수신 여부는 이벤트 적재 시점에 이미 걸렀으므로 호출되면 발송한다. */
    public void sendTicketMail(EmailType emailType, String email, TicketMailData data) {
        mailFactory.supplyMailSend(emailType).sendMail(email, data);
    }

}