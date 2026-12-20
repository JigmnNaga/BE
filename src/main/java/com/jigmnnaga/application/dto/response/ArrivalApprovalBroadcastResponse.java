package com.jigmnnaga.application.dto.response;

import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;

/**
 * 도착 확인 요청 상태 변경 WebSocket 브로드캐스트 응답.
 *
 * <p>Topic: /sub/appointments/{appointmentId}/arrival-approval</p>
 * <p>FE에서 이 이벤트를 수신하면 도착 확인 요청 목록을 다시 조회합니다.</p>
 */
public record ArrivalApprovalBroadcastResponse(
        Long approvalId,
        Long appointmentId,
        ArrivalApprovalType type,
        ArrivalApprovalStatus status
) {
}
