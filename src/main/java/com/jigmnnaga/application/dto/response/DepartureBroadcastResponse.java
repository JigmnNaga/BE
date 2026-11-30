package com.jigmnnaga.application.dto.response;

import java.time.LocalDateTime;

public record DepartureBroadcastResponse(
        Long memberId,
        LocalDateTime departedAt
) {
}
