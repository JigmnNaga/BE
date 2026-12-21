package com.jigmnnaga.application.dto.request;

import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDateTime;

public record CreateArrivalApprovalRequest(
        @Schema(description = "요청 타입 (ARRIVAL: 최초 도착, CORRECTION: 도착 시각 수정)", example = "ARRIVAL")
        @NotNull ArrivalApprovalType type,

        @Schema(description = "[CORRECTION 전용] 도착 시각을 수정할 대상 참여자 ID. ARRIVAL 타입에서는 무시된다.",
                example = "42")
        Long targetMemberId,

        @Schema(description = "[CORRECTION 전용] 제안할 새로운 도착 시각. 약속 당일 범위 내, 현재 이전이어야 한다. ARRIVAL 타입에서는 무시된다.",
                example = "2024-06-01T14:00:00")
        LocalDateTime proposedArrivedAt
) {
}
