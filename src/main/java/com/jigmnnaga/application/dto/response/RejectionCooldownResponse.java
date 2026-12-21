package com.jigmnnaga.application.dto.response;

import java.time.LocalDateTime;

/**
 * 거절 후 재요청 가능 시각 조회 응답.
 *
 * <ul>
 *   <li>{@code lastRejectedAt} — 가장 최근 거절 시각. 거절 이력이 없으면 null.</li>
 *   <li>{@code retryAvailableAt} — 재요청 가능 시각({@code lastRejectedAt + 1분}).
 *       쿨타임이 이미 만료됐거나 거절 이력이 없으면 null → 즉시 재요청 가능.</li>
 *   <li>{@code serverNow} — 서버 현재 시각. FE 카운트다운 계산 기준.</li>
 * </ul>
 */
public record RejectionCooldownResponse(
        LocalDateTime lastRejectedAt,
        LocalDateTime retryAvailableAt,
        LocalDateTime serverNow
) {}
