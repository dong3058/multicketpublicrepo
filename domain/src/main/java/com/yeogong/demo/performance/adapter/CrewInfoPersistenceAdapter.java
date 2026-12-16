package com.yeogong.demo.performance.adapter;

import com.yeogong.demo.performance.CrewInfo;
import com.yeogong.demo.performance.port.CrewInfoPort;
import com.yeogong.demo.performance.repository.CrewInfoRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link CrewInfoPort}의 JPA/QueryDSL 구현 — {@link CrewInfoRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class CrewInfoPersistenceAdapter implements CrewInfoPort {

    private final CrewInfoRepository crewInfoRepository;

    @Override
    public void deleteById(Long id) {
        crewInfoRepository.deleteById(id);
    }

    @Override
    public Optional<CrewInfo> findById(Long id) {
        return crewInfoRepository.findById(id);
    }

    @Override
    public CrewInfo save(CrewInfo entity) {
        return crewInfoRepository.save(entity);
    }

    @Override
    public List<CrewInfo> saveAll(Iterable<CrewInfo> entities) {
        return crewInfoRepository.saveAll(entities);
    }
}
