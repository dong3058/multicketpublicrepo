package com.yeogong.demo.mail.domain;

/**
 * 창작자 가입 승인 문의(MEMBER_STATUS)를 반려할 때 대상 회원에게 안내할 메일 데이터.
 * 회원 row는 반려 처리 직후 하드 삭제되므로({@code InquiryService#handleReject}), 삭제 전에
 * 미리 뽑아둔 닉네임·거절사유만 원시 타입으로 담는다.
 */
public record MemberRejectMailData(String nickName, String rejectReason) {
}
