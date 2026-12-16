package com.yeogong.demo.redis.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.port.UserLogBuffer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link UserLogBuffer}의 Redis 리스트 구현 — 로그 1건을 JSON 한 원소로 RPUSH하고, 비울 때는 MULTI/EXEC 안에서
 * LRANGE(전체)와 DEL을 함께 실행해 "읽기와 비우기" 사이에 들어온 로그가 지워지지 않게 한다.
 * 직렬화 형태는 outbox payload와 같다(같은 ObjectMapper로 UserLog를 그대로 왕복).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RedisUserLogBuffer implements UserLogBuffer {

    static final String KEY = "userlog:buffer";

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    @Override
    public void append(UserLog userLog) {
        stringRedisTemplate.opsForList().rightPush(KEY, toJson(userLog));
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<UserLog> drainAll() {
        List<Object> results = stringRedisTemplate.execute(new SessionCallback<>() {
            @Override
            public List<Object> execute(RedisOperations operations) throws DataAccessException {
                operations.multi();
                operations.opsForList().range(KEY, 0, -1);
                operations.delete(KEY);
                return operations.exec();
            }
        });
        if (results == null || results.isEmpty() || results.get(0) == null) {
            return List.of();
        }
        List<String> jsons = (List<String>) results.get(0);
        List<UserLog> logs = new ArrayList<>(jsons.size());
        for (String json : jsons) {
            try {
                logs.add(objectMapper.readValue(json, UserLog.class));
            } catch (JsonProcessingException e) {
                // 한 건이 깨져도 나머지는 적재한다 — 버퍼는 이미 비워졌으므로 그 한 건만 로그로 남기고 버린다.
                log.warn("[UserLog] 버퍼 원소 역직렬화 실패 — 버림: {}", json, e);
            }
        }
        return logs;
    }

    @Override
    public void restore(List<UserLog> userLogs) {
        if (userLogs.isEmpty()) {
            return;
        }
        stringRedisTemplate.opsForList().rightPushAll(KEY, userLogs.stream().map(this::toJson).toList());
    }

    private String toJson(UserLog userLog) {
        try {
            return objectMapper.writeValueAsString(userLog);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("UserLog 직렬화 실패", e);
        }
    }
}
