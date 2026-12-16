package com.yeogong.demo.performance.repository;

import com.redis.om.spring.repository.RedisDocumentRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AutoCompleteRedisRepo extends RedisDocumentRepository<AutoCompleteDocument, String>, AutoCompleteRedisCustomRepo {
}
