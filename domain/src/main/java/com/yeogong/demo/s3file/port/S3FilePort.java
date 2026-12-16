package com.yeogong.demo.s3file.port;

import com.yeogong.demo.s3file.domain.entitiy.S3File;
import java.util.List;
import java.util.Optional;

/** s3file 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.s3file.adapter.S3FilePersistenceAdapter}가 맡는다. */
public interface S3FilePort {

    int bulkMarkUpdated(List<String> keys);

    int markVerified(String key);

    int markVerificationFailed(String key, String reason);

    void bulkS3FIleDeleteByKeys(List<String> keys);

    S3File save(S3File entity);

    Optional<S3File> findByKey(String key);
}
