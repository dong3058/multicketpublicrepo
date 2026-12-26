package com.yeogong.demo.performance.entity;

import com.yeogong.demo.performance.Performance;
import jakarta.persistence.EntityManager;

/** 회차·티켓 종류·할인은 시즌을 거쳐서만 공연에 연결되므로, 테스트 픽스처가 공연의 1번 시즌을 만들 때 쓴다. */
public final class SeasonFixture {

    private SeasonFixture() {
    }

    /** 저장하지 않은 1번 시즌. */
    public static PerformanceSeason first(Performance performance) {
        return PerformanceSeason.builder()
                .performance(performance)
                .seasonNo(1)
                .startDate(performance.getStart_date())
                .endDate(performance.getEnd_date())
                .ticketOpenDate(performance.getTicketOpenDate())
                .build();
    }

    /** 공연의 1번 시즌을 찾고, 없으면 저장해 돌려준다. */
    public static PerformanceSeason persistFirst(EntityManager em, Performance performance) {
        return em.createQuery("SELECT s FROM PerformanceSeason s WHERE s.performance.id = :id AND s.seasonNo = 1",
                        PerformanceSeason.class)
                .setParameter("id", performance.getId())
                .getResultStream().findFirst()
                .orElseGet(() -> {
                    PerformanceSeason season = first(performance);
                    em.persist(season);
                    return season;
                });
    }
}
