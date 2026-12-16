package com.yeogong.demo.config.infra;

import com.redis.om.spring.annotations.EnableRedisDocumentRepositories;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableRedisDocumentRepositories(basePackages = "com.yeogong.demo.performance")
public class RedisDocumentRepositoriesConfig {
}
