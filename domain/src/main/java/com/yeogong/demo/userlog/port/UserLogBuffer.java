package com.yeogong.demo.userlog.port;

import com.yeogong.demo.userlog.UserLog;

import java.util.List;

/**
 * 조회 로그를 outbox에 적재하기 전에 모아 두는 버퍼 out port — infra(Redis)가 구현한다.
 * 요청 처리 중에는 {@link #append}로 1건씩 넣기만 하고(DB 접근 없음), {@code UserLogFlushService}가 주기적으로
 * {@link #drainAll}로 한 번에 꺼내 outbox에 묶음으로 적재한다.
 */
public interface UserLogBuffer {

    void append(UserLog userLog);

    /** 버퍼에 쌓인 로그를 전부 꺼내고 비운다 — 꺼내기와 비우기는 원자적이라 그 사이 들어온 로그를 잃지 않는다. */
    List<UserLog> drainAll();

    /** outbox 적재에 실패한 로그를 다음 주기에 다시 처리하도록 되돌려 넣는다. */
    void restore(List<UserLog> userLogs);
}
