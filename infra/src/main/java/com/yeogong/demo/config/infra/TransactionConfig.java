package com.yeogong.demo.config.infra;

import com.yeogong.demo.util.aop.AopOrder;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * 트랜잭션 어드바이저 순서를 명시한다. Spring Boot 자동 설정은 기본값 {@code LOWEST_PRECEDENCE}라 순서를 지정하지 않은
 * 커스텀 애스펙트와 앞뒤가 보장되지 않았다 — 순서는 {@link AopOrder} 참고. 이 설정을 두면 Boot의 트랜잭션 자동
 * 설정은 물러나므로 Boot 기본값과 같은 CGLIB 프록시({@code proxyTargetClass = true})를 그대로 지정한다.
 */
@Configuration
@EnableTransactionManagement(proxyTargetClass = true, order = AopOrder.TRANSACTION)
public class TransactionConfig {
}
