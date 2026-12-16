package com.yeogong.demo.notice.repository;

import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.NoticeType;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface NoticeRepository extends JpaRepository<Notice, Long> {

    Optional<Notice> findFirstByTypeOrderByCreateDateDesc(NoticeType type);

    // 폴링 조회 대상 타입(types) 중, 아직 만료(expireDate)되지 않은 것 전부를 최신순으로
    // 반환한다("최신 1건"이 아니라 "만료 안 된 전체").
    List<Notice> findByTypeInAndExpireDateAfterOrderByCreateDateDesc(
            Collection<NoticeType> types, LocalDateTime now);
}
