package com.yeogong.demo.config.infra;

import com.querydsl.jpa.impl.JPAQueryFactory;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

@Configuration
@EnableJpaAuditing
public class JpaConfig {
    @Autowired
    EntityManager em;
    @Bean
    public JPAQueryFactory jpaQueryFactory(){

        return new JPAQueryFactory(em);
    }
}
