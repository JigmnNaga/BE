package com.jigmnnaga.application.dto.response;

import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import java.time.LocalDateTime;

/**
 * 내 최근 도착 확인 요청 조회 응답.
 *
 * <p>앱 재실행 후 로컬에 저장된 approvalId 없이도 현재 상태를 복원할 수 있도록
 * 가장 최근 요청을 반환한다. 요청이 없으면 null을 반환한다.</p>
 *
 * <ul>
 *   <li>{@code lastRejectedAt} — 최근 요청이 거절된 경우 거절 시각. 아니면 null.</li>
 *   <li>{@code retryAvailableAt} — 쿨타임 중이면 재요청 가능 시각. 즉시 가능하면 null.</li>
 *   <li>{@code serverNow} — 서버 현재 시각. FE 카운트다운 계산 기준.</li>
 * </ul>
 */
public record MyLatestArrivalApprovalResponse(
        Long approvalId,
        ArrivalApprovalType type,
        ArrivalApprovalStatus status,
        LocalDateTime requestedAt,
        LocalDateTime lastRejectedAt,
        LocalDateTime retryAvailableAt,
        LocalDateTime serverNow
) {}
