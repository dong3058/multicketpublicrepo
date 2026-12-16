package com.yeogong.demo.s3file.adapter;

import com.yeogong.demo.s3file.domain.entitiy.S3File;
import com.yeogong.demo.s3file.port.S3FilePort;
import com.yeogong.demo.s3file.repository.S3Repo;
import com.yeogong.demo.s3file.repository.S3RepositoryAdvance;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link S3FilePort}의 JPA/QueryDSL 구현 — {@link S3Repo}, {@link S3RepositoryAdvance}를 감싼다. */
@Component
@RequiredArgsConstructor
public class S3FilePersistenceAdapter implements S3FilePort {

    private final S3Repo s3Repo;
    private final S3RepositoryAdvance s3RepositoryAdvance;

    @Override
    public int bulkMarkUpdated(List<String> keys) {
        return s3RepositoryAdvance.bulkMarkUpdated(keys);
    }

    @Override
    public int markVerified(String key) {
        return s3RepositoryAdvance.markVerified(key);
    }

    @Override
    public int markVerificationFailed(String key, String reason) {
        return s3RepositoryAdvance.markVerificationFailed(key, reason);
    }

    @Override
    public void bulkS3FIleDeleteByKeys(List<String> keys) {
        s3RepositoryAdvance.bulkS3FIleDeleteByKeys(keys);
    }

    @Override
    public S3File save(S3File entity) {
        return s3Repo.save(entity);
    }

    @Override
    public Optional<S3File> findByKey(String key) {
        return s3Repo.findByKey(key);
    }
}
