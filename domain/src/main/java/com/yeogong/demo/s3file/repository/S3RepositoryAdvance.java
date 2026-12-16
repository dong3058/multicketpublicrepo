package com.yeogong.demo.s3file.repository;

import com.querydsl.core.types.EntityPath;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.s3file.domain.S3RefType;
import com.yeogong.demo.s3file.domain.entitiy.QS3File;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.yeogong.demo.s3file.domain.entitiy.QS3File.*;

@Repository
@RequiredArgsConstructor
public class S3RepositoryAdvance {

    private final JPAQueryFactory jpaQueryFactory;
    private final EntityManager entityManager;


    /**
     * S3 key 목록에 해당하는 파일들을 일괄 soft-delete합니다.
     * CDN URL → key 추출은 S3Service.bulkDeleteByCdnUrls() 에서 처리합니다.
     */
    public void bulkS3FIleDeleteByKeys(List<String> keys) {
        if (keys == null || keys.isEmpty()) return;
        jpaQueryFactory.update(s3File)
                .set(s3File.deleted, true)
                .where(s3File.key.in(keys))
                .execute();
        entityManager.flush();
        entityManager.clear();
    }

    public int bulkMarkUpdated(List<String> keys) {
        long updated = jpaQueryFactory.update(s3File)
                .set(s3File.isUpdated, true)
                .where(s3File.key.in(keys))
                .execute();
        entityManager.flush();
        entityManager.clear();
        return (int) updated;
    }

    // 업로드 검증 큐 소비자는 트랜잭션 없이 파일을 내려받아 디코딩한 뒤 결과만 쓴다 — 스토리지 읽기가 DB 트랜잭션을 붙잡지 않도록
    // 트랜잭션은 이 UPDATE 한 문장에만 건다. 같은 업로드 이벤트가 다시 와도 같은 값을 쓰므로 결과가 바뀌지 않는다.
    @Transactional
    public int markVerified(String key) {
        return (int) jpaQueryFactory.update(s3File)
                .set(s3File.isUpdated, true)
                .set(s3File.verificationFailed, false)
                .setNull(s3File.verificationFailureReason)
                .where(s3File.key.eq(key))
                .execute();
    }

    @Transactional
    public int markVerificationFailed(String key, String reason) {
        return (int) jpaQueryFactory.update(s3File)
                .set(s3File.isUpdated, false)
                .set(s3File.verificationFailed, true)
                .set(s3File.verificationFailureReason, reason)
                .where(s3File.key.eq(key))
                .execute();
    }
}
