package com.jigmnnaga.application.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

public record DepartureResponse(
        @Schema(description = "현재 위치 기준 서버 예상 소요 시간(분, 올림). 조회 불가 시 null", example = "18", nullable = true)
        Integer durationMinutes,

        @Schema(description = "서버 도착 예정 시각(KST). 조회 불가 시 null", example = "2027-01-01T15:18:00", nullable = true)
        LocalDateTime estimatedArrivalTime,

        @Schema(description = "서버 계산 기준 시각(KST). 조회 불가 시 null", example = "2027-01-01T15:00:00", nullable = true)
        LocalDateTime calculatedAt
) {
}
