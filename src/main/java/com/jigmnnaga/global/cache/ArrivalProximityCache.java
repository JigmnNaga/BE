package com.jigmnnaga.global.cache;

import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

/**
 * GPS 도착 감지를 위한 Redis 캐시.
 *
 * <ul>
 *   <li>proximity key: 연속 반경 내 관측 횟수 (TTL 10분)</li>
 *   <li>claimed key:   도착 중복 처리 방지용 SETNX 잠금 (TTL 5초)</li>
 *   <li>reset-pending key: 카운트 초기화 실패 시 다음 증가 호출에서 복구하기 위한 플래그 (TTL 10분)</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ArrivalProximityCache {

    private static final Duration PROXIMITY_TTL = Duration.ofMinutes(10);
    private static final Duration CLAIM_TTL = Duration.ofSeconds(5);

    private static final String PROXIMITY_KEY_PREFIX = "arrival:proximity:";
    private static final String CLAIMED_KEY_PREFIX = "arrival:claimed:";
    private static final String RESET_PENDING_KEY_PREFIX = "arrival:proximity:reset-pending:";

    private final RedisTemplate<String, String> redisTemplate;

    /**
     * 반경 내 관측 횟수를 증가시키고 증가 후 값을 반환합니다.
     * TTL은 매 호출마다 갱신됩니다.
     *
     * <p>이전 {@link #resetCount}가 실패해 초기화 대기 플래그가 존재하면,
     * 카운트를 0으로 복구한 뒤 증가를 진행합니다.
     * 복구 자체가 실패하면 0을 반환해 도착 감지를 차단합니다.</p>
     *
     * <p>Redis 오류 시 0을 반환합니다. 반환값 0은 필요 카운트(2)를 충족하지 않으므로
     * 도착 감지를 건너뛰어 안전하게 처리됩니다.</p>
     */
    public long incrementCount(Long appointmentId, Long memberId) {
        String key = proximityKey(appointmentId, memberId);
        String pendingKey = resetPendingKey(appointmentId, memberId);
        try {
            if (Boolean.TRUE.equals(redisTemplate.hasKey(pendingKey))) {
                // 이전 초기화 실패 — Redis 복구 재시도
                try {
                    redisTemplate.opsForValue().set(key, "0", PROXIMITY_TTL);
                    redisTemplate.delete(pendingKey);
                    log.debug("초기화 대기 복구 완료 — 카운트를 0으로 초기화했습니다. appointmentId={}, memberId={}",
                            appointmentId, memberId);
                } catch (Exception e) {
                    log.warn("초기화 대기 복구 실패 — 도착 감지를 건너뜁니다. appointmentId={}, memberId={}",
                            appointmentId, memberId, e);
                    return 0L;
                }
            }

            Long count = redisTemplate.opsForValue().increment(key);
            redisTemplate.expire(key, PROXIMITY_TTL);
            return count == null ? 1L : count;
        } catch (Exception e) {
            log.warn("도착 근접 카운트 증가 실패 — 도착 감지를 건너뜁니다. appointmentId={}, memberId={}",
                    appointmentId, memberId, e);
            return 0L;
        }
    }

    /**
     * 반경 내 관측 횟수를 0으로 초기화합니다.
     *
     * <p>기존 DELETE 대신 SET "0"을 사용해 카운트를 원자적으로 초기화합니다.
     * SET "0"도 실패하면 초기화 대기 플래그를 설정해 다음 {@link #incrementCount} 호출 시
     * 복구를 시도하도록 합니다.</p>
     *
     * @return true: 초기화 성공, false: Redis 오류로 초기화 실패
     */
    public boolean resetCount(Long appointmentId, Long memberId) {
        String key = proximityKey(appointmentId, memberId);
        try {
            redisTemplate.opsForValue().set(key, "0", PROXIMITY_TTL);
            // 이전에 설정된 초기화 대기 플래그가 있으면 정리
            try {
                redisTemplate.delete(resetPendingKey(appointmentId, memberId));
            } catch (Exception ignored) {
                // 플래그 삭제 실패는 무시 — 다음 incrementCount에서 재시도됨
            }
            return true;
        } catch (Exception e) {
            log.warn("도착 근접 카운트 초기화 실패 — 초기화 대기 플래그를 설정합니다. appointmentId={}, memberId={}",
                    appointmentId, memberId, e);
            try {
                redisTemplate.opsForValue().set(resetPendingKey(appointmentId, memberId), "1", PROXIMITY_TTL);
            } catch (Exception e2) {
                log.warn("초기화 대기 플래그 설정도 실패했습니다. appointmentId={}, memberId={}",
                        appointmentId, memberId, e2);
            }
            return false;
        }
    }

    /**
     * 도착 처리를 원자적으로 클레임합니다 (중복 처리 방지).
     *
     * <p>Redis 오류 시 false를 반환합니다. 클레임 성공 여부를 확인할 수 없으므로
     * 도착 처리를 진행하지 않아 중복 처리 위험을 방지합니다.</p>
     *
     * @return true: 클레임 성공 (DB 처리 진행), false: 이미 처리 중이거나 Redis 오류
     */
    public boolean tryClaimArrival(Long appointmentId, Long memberId) {
        String key = claimedKey(appointmentId, memberId);
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(key, "1", CLAIM_TTL);
            return Boolean.TRUE.equals(acquired);
        } catch (Exception e) {
            log.warn("도착 클레임 시도 실패 — 도착 감지를 건너뜁니다. appointmentId={}, memberId={}",
                    appointmentId, memberId, e);
            return false;
        }
    }

    /**
     * 도착 클레임을 해제합니다 (트랜잭션 롤백 시 복구용).
     */
    public void releaseClaim(Long appointmentId, Long memberId) {
        try {
            redisTemplate.delete(claimedKey(appointmentId, memberId));
        } catch (Exception e) {
            log.warn("도착 클레임 해제 실패 — TTL 만료로 자동 처리됩니다. appointmentId={}, memberId={}",
                    appointmentId, memberId, e);
        }
    }

    public String proximityKey(Long appointmentId, Long memberId) {
        return PROXIMITY_KEY_PREFIX + appointmentId + ":" + memberId;
    }

    public String claimedKey(Long appointmentId, Long memberId) {
        return CLAIMED_KEY_PREFIX + appointmentId + ":" + memberId;
    }

    public String resetPendingKey(Long appointmentId, Long memberId) {
        return RESET_PENDING_KEY_PREFIX + appointmentId + ":" + memberId;
    }
}
