package com.jigmnnaga;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BackendApplicationTimeZoneTest {

    private final TimeZone original = TimeZone.getDefault();

    @AfterEach
    void restore() {
        TimeZone.setDefault(original);
    }

    @Test
    @DisplayName("실행 환경이 UTC여도 JVM 기본 시간대를 Asia/Seoul로 고정해 DB 저장 시각이 밀리지 않게 한다")
    void useSeoulTimeZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));

        BackendApplication.useSeoulTimeZone();

        assertThat(TimeZone.getDefault().getID()).isEqualTo("Asia/Seoul");
    }
}
