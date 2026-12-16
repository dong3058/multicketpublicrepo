package com.yeogong.demo.member.domain;

import com.yeogong.demo.member.domain.entity.Member;
import jakarta.persistence.EntityNotFoundException;
import org.hibernate.Hibernate;
import org.hibernate.ObjectNotFoundException;

import java.util.Optional;

/**
 * 탈퇴로 member row가 하드 삭제된 뒤에도 남아 있는 행(주문/공연/정산, 관리자가 작성·처리한 문의 응답/신고 처리/
 * 공지/배너)이 회원 정보를 표시해야 할 때 쓰는 기본값 처리.
 *
 * <p>이 행들은 FK 없이 member_id 값만 들고 있어서(089-drop-member-fk-for-withdrawal.sql), 연관관계가
 * null이 아니어도 실제 회원 row가 없을 수 있다 — LAZY 프록시를 초기화하는 순간 {@link EntityNotFoundException}
 * (JPA 부트스트랩) 또는 {@link ObjectNotFoundException}이 난다. 응답 하나 때문에 조회 전체가 실패하지
 * 않도록, 여기서 "없는 회원"을 빈 값으로 바꾸고 화면용 기본값을 채운다.</p>
 */
public final class MemberFallback {

    public static final String WITHDRAWN_NICKNAME = "탈퇴한 회원";

    private MemberFallback() {
    }

    /** 실제로 존재하는 회원이면 그대로, null이거나 이미 삭제된 회원을 가리키는 프록시면 빈 값. */
    public static Optional<Member> resolve(Member member) {
        if (member == null) {
            return Optional.empty();
        }
        try {
            Hibernate.initialize(member);
            return Optional.of(member);
        } catch (EntityNotFoundException | ObjectNotFoundException e) {
            return Optional.empty();
        }
    }

    /** 탈퇴한 회원인지 — member row가 이미 하드 삭제됐거나(MQ 후처리 완료), 아직 DELETED 상태(후처리 중)인 경우. */
    public static boolean isWithdrawn(Member member) {
        return resolve(member).map(m -> m.getMemberStatus() == MemberStatus.DELETED).orElse(true);
    }

    public static String nickName(Member member) {
        return resolve(member).map(Member::getNickName).orElse(WITHDRAWN_NICKNAME);
    }

    /** 이메일·전화번호 같은 연락처는 지어낸 값을 보여주면 오해를 사므로 기본값 없이 null로 둔다. */
    public static String email(Member member) {
        return resolve(member).map(Member::getEmail).orElse(null);
    }
}
