package com.yeogong.demo.consent.repository;

import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ConsentDocumentRepository extends JpaRepository<ConsentDocument, Long> {

    // 타입별 "현재 유효한" 버전 — deleted=false는 타입당 최대 하나만 존재한다는 불변식을
    // ConsentDocumentService.register()가 보장한다.
    Optional<ConsentDocument> findByTypeAndDeletedFalse(ConsentType type);

    List<ConsentDocument> findAllByDeletedFalse();

    // 관리자단 전체 이력(폐기된 과거 버전 포함) 커서 조회. cursorId는
    // 서비스 계층에서 0(첫 페이지)을 Long.MAX_VALUE로 치환해 전달한다(NoticeAdvanceRepository와
    // 동일한 관례).
    @Query("SELECT cd FROM ConsentDocument cd WHERE cd.id < :cursorId ORDER BY cd.id DESC")
    List<ConsentDocument> findPageByCursor(@Param("cursorId") Long cursorId, Pageable pageable);
}
