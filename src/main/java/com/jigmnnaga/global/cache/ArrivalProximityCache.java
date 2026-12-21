package com.jigmnnaga.global.cache;

import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * GPS 도착 감지를 위한 Redis 캐시.
 *
 * <ul>
 *   <li>proximity key: 연속 반경 내 관측 횟수 (TTL {@value #PROXIMITY_TTL_SECONDS}초)</li>
 *   <li>claimed key:   도착 중복 처리 방지용 SETNX 잠금 (TTL 5초)</li>
 *   <li>reset-pending key: 카운트 초기화 실패 시 다음 증가 호출에서 복구하기 위한 플래그</li>
 * </ul>
 *
 * <h3>원자성 보장</h3>
 * <p>{@link #resetCount}와 {@link #incrementCount}는 Lua 스크립트를 통해 원자적으로 실행됩니다.
 * pending 플래그 확인 → 카운트 초기화 → 증가 사이의 경쟁 조건을 방지합니다.</p>
 *
 * <h3>장애 처리 전략</h3>
 * <ol>
 *   <li><b>Lua 스크립트 성공</b>: 정상 처리.</li>
 *   <li><b>Lua 스크립트 실패 (부분 장애)</b>: {@code resetCount}는 별도 명령으로
 *       pending 플래그를 설정합니다. pending 플래그가 있으면 다음 {@code incrementCount}
 *       Lua 스크립트가 카운트를 복구합니다. {@code incrementCount} Lua 스크립트 자체가
 *       실패하면 0을 반환해 도착 감지를 보수적으로 차단합니다.</li>
 *   <li><b>완전 Redis 장애</b>: Lua 스크립트와 pending 플래그 설정이 모두 실패합니다.
 *       {@code incrementCount}도 실패해 0을 반환하므로 장애 중에는 도착 감지가 차단됩니다.
 *       <b>알려진 한계</b>: Redis 복구 후 stale 카운트가 TTL({@value #PROXIMITY_TTL_SECONDS}초)
 *       만료 전까지 남아 있을 수 있습니다. TTL이 짧게 설정되어 있으므로 최대
 *       {@value #PROXIMITY_TTL_SECONDS}초 이내에 stale 카운트가 만료됩니다.</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ArrivalProximityCache {

    /**
     * 연속 관측 카운트 TTL(초).
     * 짧게 유지해 Redis 완전 장애 복구 후 stale 카운트가 빠르게 만료되도록 합니다.
     * 위치 쓰로틀(1초) 기준 연속 2회 관측 최소 간격은 1초이므로 30초는 충분히 여유 있습니다.
     */
    static final int PROXIMITY_TTL_SECONDS = 30;

    private static final Duration PROXIMITY_TTL = Duration.ofSeconds(PROXIMITY_TTL_SECONDS);
    private static final Duration CLAIM_TTL = Duration.ofSeconds(5);

    private static final String PROXIMITY_KEY_PREFIX = "arrival:proximity:";
    private static final String CLAIMED_KEY_PREFIX = "arrival:claimed:";
    private static final String RESET_PENDING_KEY_PREFIX = "arrival:proximity:reset-pending:";

    /**
     * pending 플래그 확인 → (존재 시) 카운트 0 초기화 + 플래그 삭제 → 카운트 증가를 원자적으로 수행합니다.
     * pending 플래그가 없으면 단순 INCR + EXPIRE입니다.
     */
    private static final RedisScript<Long> INCREMENT_SCRIPT = RedisScript.of(
            "local countKey = KEYS[1]\n"
                    + "local pendingKey = KEYS[2]\n"
                    + "local ttl = tonumber(ARGV[1])\n"
                    + "if redis.call('EXISTS', pendingKey) == 1 then\n"
                    + "  redis.call('SET', countKey, '0', 'EX', ttl)\n"
                    + "  redis.call('DEL', pendingKey)\n"
                    + "end\n"
                    + "local count = redis.call('INCR', countKey)\n"
                    + "redis.call('EXPIRE', countKey, ttl)\n"
                    + "return count",
            Long.class);

    /**
     * 카운트 0 초기화와 pending 플래그 삭제를 원자적으로 수행합니다.
     */
    private static final RedisScript<Long> RESET_SCRIPT = RedisScript.of(
            "local countKey = KEYS[1]\n"
                    + "local pendingKey = KEYS[2]\n"
                    + "local ttl = tonumber(ARGV[1])\n"
                    + "redis.call('SET', countKey, '0', 'EX', ttl)\n"
                    + "redis.call('DEL', pendingKey)\n"
                    + "return 1",
            Long.class);

    private final RedisTemplate<String, String> redisTemplate;

    /**
     * 반경 내 관측 횟수를 원자적으로 증가시키고 증가 후 값을 반환합니다.
     *
     * <p>pending 플래그가 존재하면 Lua 스크립트 내에서 카운트를 0으로 복구한 뒤 증가합니다.
     * 이 과정은 원자적으로 수행되어 경쟁 조건이 없습니다.</p>
     *
     * <p>Redis 오류 시 0을 반환합니다. 반환값 0은 필요 카운트(2)를 충족하지 않으므로
     * 도착 감지를 건너뛰어 안전하게 처리됩니다.</p>
     */
    public long incrementCount(Long appointmentId, Long memberId) {
        try {
            Long count = redisTemplate.execute(
                    INCREMENT_SCRIPT,
                    List.of(proximityKey(appointmentId, memberId),
                            resetPendingKey(appointmentId, memberId)),
                    String.valueOf(PROXIMITY_TTL_SECONDS));
            return count == null ? 1L : count;
        } catch (Exception e) {
            log.warn("도착 근접 카운트 증가 실패 — 도착 감지를 건너뜁니다. appointmentId={}, memberId={}",
                    appointmentId, memberId, e);
            return 0L;
        }
    }

    /**
     * 반경 내 관측 횟수를 0으로 초기화하고 pending 플래그를 삭제합니다.
     * 카운트 초기화와 pending 플래그 삭제는 Lua 스크립트로 원자적으로 수행됩니다.
     *
     * <p>Lua 스크립트가 실패하면 (부분 Redis 장애) pending 플래그를 설정합니다.
     * 다음 {@link #incrementCount} 호출 시 Lua 스크립트가 pending 플래그를 감지하고
     * 카운트를 복구합니다.</p>
     *
     * <p><b>알려진 한계</b>: Lua 스크립트와 pending 플래그 설정이 모두 실패하면 (완전 Redis 장애)
     * stale 카운트가 TTL({@value #PROXIMITY_TTL_SECONDS}초) 만료 전까지 남아 있을 수 있습니다.</p>
     *
     * @return true: 초기화 성공, false: Redis 오류로 초기화 실패
     */
    public boolean resetCount(Long appointmentId, Long memberId) {
        try {
            redisTemplate.execute(
                    RESET_SCRIPT,
                    List.of(proximityKey(appointmentId, memberId),
                            resetPendingKey(appointmentId, memberId)),
                    String.valueOf(PROXIMITY_TTL_SECONDS));
            return true;
        } catch (Exception e) {
            log.warn("도착 근접 카운트 초기화 실패 — pending 플래그를 설정합니다. appointmentId={}, memberId={}",
                    appointmentId, memberId, e);
            try {
                redisTemplate.opsForValue().set(
                        resetPendingKey(appointmentId, memberId), "1", PROXIMITY_TTL);
            } catch (Exception e2) {
                log.warn("pending 플래그 설정도 실패 — stale 카운트가 TTL 만료 전까지 유지됩니다. "
                        + "appointmentId={}, memberId={}", appointmentId, memberId, e2);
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
