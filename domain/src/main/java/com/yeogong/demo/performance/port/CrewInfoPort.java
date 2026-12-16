package com.yeogong.demo.performance.port;

import com.yeogong.demo.performance.CrewInfo;
import java.util.List;
import java.util.Optional;

/** performance 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.performance.adapter.CrewInfoPersistenceAdapter}가 맡는다. */
public interface CrewInfoPort {

    void deleteById(Long id);

    Optional<CrewInfo> findById(Long id);

    CrewInfo save(CrewInfo entity);

    List<CrewInfo> saveAll(Iterable<CrewInfo> entities);
}
