package com.jigmnnaga.global.cache;

import com.jigmnnaga.domain.entity.DepartureStatus;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class LocationCache {

    // 지하·버스 구간에서 위치가 한동안 안 와도 지도에 마지막 위치를 보여줄 수 있도록 넉넉히 둔다.
    // 도착·공유 종료·약속 종료 시에는 LocationSharingEndPublisher가 바로 지운다.
    private static final Duration CACHE_TTL = Duration.ofHours(2);
    private static final String KEY_PREFIX = "location:appointment:";

    private final RedisTemplate<String, String> redisTemplate;
    private final ObjectMapper objectMapper;

    public void put(Long appointmentId, Long memberId, double latitude, double longitude,
                    DepartureStatus departureStatus, LocalDateTime updatedAt) {
        String key = key(appointmentId);
        String field = field(memberId);
        try {
            Map<String, String> entry = Map.of(
                    "latitude", String.valueOf(latitude),
                    "longitude", String.valueOf(longitude),
                    "departureStatus", departureStatus.name(),
                    "updatedAt", updatedAt.toString()
            );
            redisTemplate.opsForHash().put(key, field, objectMapper.writeValueAsString(entry));
            redisTemplate.expire(key, CACHE_TTL);
        } catch (Exception e) {
            log.warn("위치 캐시 저장 실패: appointmentId={}, memberId={}", appointmentId, memberId, e);
        }
    }

    public Optional<LocalDateTime> getLastUpdatedAt(Long appointmentId, Long memberId) {
        String key = key(appointmentId);
        String field = field(memberId);
        try {
            Object rawValue = redisTemplate.opsForHash().get(key, field);
            if (rawValue == null) {
                return Optional.empty();
            }
            Map<?, ?> entry = objectMapper.readValue(rawValue.toString(), Map.class);
            String updatedAtStr = (String) entry.get("updatedAt");
            if (updatedAtStr == null) {
                log.warn("위치 캐시 조회 실패: updatedAt 필드 누락. appointmentId={}, memberId={}", appointmentId, memberId);
                return Optional.empty();
            }
            return Optional.of(LocalDateTime.parse(updatedAtStr));
        } catch (Exception e) {
            log.warn("위치 캐시 조회 실패: appointmentId={}, memberId={}", appointmentId, memberId, e);
            return Optional.empty();
        }
    }

    /** 저장된 최신 위치를 반환합니다. 없거나 읽을 수 없으면 비어 있습니다. */
    public Optional<CachedLocation> get(Long appointmentId, Long memberId) {
        try {
            Object rawValue = redisTemplate.opsForHash().get(key(appointmentId), field(memberId));
            if (rawValue == null) {
                return Optional.empty();
            }
            Map<?, ?> entry = objectMapper.readValue(rawValue.toString(), Map.class);
            return Optional.of(new CachedLocation(
                    Double.parseDouble((String) entry.get("latitude")),
                    Double.parseDouble((String) entry.get("longitude")),
                    LocalDateTime.parse((String) entry.get("updatedAt"))
            ));
        } catch (Exception e) {
            log.warn("위치 캐시 조회 실패: appointmentId={}, memberId={}", appointmentId, memberId, e);
            return Optional.empty();
        }
    }

    public void remove(Long appointmentId, Long memberId) {
        try {
            redisTemplate.opsForHash().delete(key(appointmentId), field(memberId));
        } catch (Exception e) {
            log.warn("위치 캐시 삭제 실패: appointmentId={}, memberId={}", appointmentId, memberId, e);
        }
    }

    private String key(Long appointmentId) {
        return KEY_PREFIX + appointmentId;
    }

    private String field(Long memberId) {
        return String.valueOf(memberId);
    }

    public record CachedLocation(double latitude, double longitude, LocalDateTime updatedAt) {
    }
}
