package com.jigmnnaga.global.cache;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class LatenessCacheExceptionHandlingTest {

    @Mock
    private RedisTemplate<String, String> redisTemplate;

    @Mock
    private ObjectMapper objectMapper;

    @InjectMocks
    private LatenessCache latenessCache;

    @Test
    @DisplayName("evictByAppointment_Redis_장애_시_예외를_던지지_않는다")
    void evictByAppointment_Redis_장애_시_예외를_던지지_않는다() {
        doThrow(new RedisConnectionFailureException("Redis 연결 실패"))
                .when(redisTemplate).delete(anyString());

        assertThatCode(() -> latenessCache.evictByAppointment(1L))
                .doesNotThrowAnyException();
    }
}
