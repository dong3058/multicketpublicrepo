package com.yeogong.demo.inquiry.repository;

import com.yeogong.demo.inquiry.Inquiry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InquiryRepository extends JpaRepository<Inquiry, Long> {

    /** 회원 탈퇴 시 그 회원이 작성한 문의를 행째 지운다 — 관리자 쪽 참조는 느슨한 값으로 남는다. */
    @Modifying
    @Query("DELETE FROM Inquiry x WHERE x.writer.id = :memberId")
    int deleteAllByWriterId(@Param("memberId") Long memberId);
}
