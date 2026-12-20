package com.jigmnnaga.application.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDateTime;

public record ApproveArrivalApprovalRequest(
        @Schema(description = "승인할 도착 시각 (ARRIVAL: 요청 시각 -10분 ~ 현재 시각 범위 내, 필수. CORRECTION: 사용되지 않음)",
                example = "2024-06-01T14:00:00")
        LocalDateTime arrivedAt
) {
}
