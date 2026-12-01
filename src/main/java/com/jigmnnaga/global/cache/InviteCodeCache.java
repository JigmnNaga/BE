
package com.jigmnnaga.global.cache;

import com.jigmnnaga.global.util.InviteCodeGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class InviteCodeCache {

    private static final String KEY_PREFIX = "invite:code:";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private final RedisTemplate<String, String> redisTemplate;

    public Optional<Long> get(String inviteCode) {
        try {
            String value = redisTemplate.opsForValue()
                    .get(key(inviteCode));

            return value == null
                    ? Optional.empty()
                    : Optional.of(Long.valueOf(value));
        } catch (Exception e) {
            log.warn("초대 코드 캐시 조회 실패: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public void put(String inviteCode, Long appointmentId) {
        try {
            redisTemplate.opsForValue().set(
                    key(inviteCode),
                    appointmentId.toString(),
                    CACHE_TTL
            );
        } catch (Exception e) {
            log.warn("초대 코드 캐시 저장 실패: {}", e.getMessage());
        }
    }

    public void evict(String inviteCode) {
        try {
            redisTemplate.delete(key(inviteCode));
        } catch (Exception e) {
            log.warn("초대 코드 캐시 삭제 실패: {}", e.getMessage());
        }
    }

    // 소문자가 섞인 기존 코드와 정규화된 입력 코드가 같은 캐시 키를 쓰도록 정규화한다.
    private String key(String inviteCode) {
        return KEY_PREFIX + InviteCodeGenerator.normalize(inviteCode);
    }
}
