package com.yeogong.demo.s3file.repository;

import com.yeogong.demo.s3file.domain.entitiy.S3File;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface S3Repo extends JpaRepository<S3File,Long> {
    Optional<S3File> findByKey(String key);
}
