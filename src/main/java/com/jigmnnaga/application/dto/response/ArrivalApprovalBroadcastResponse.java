package com.jigmnnaga.application.dto.response;

import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;

/**
 * 도착 확인 요청 상태 변경 WebSocket 브로드캐스트 응답.
 *
 * <p>Topic: /sub/appointments/{appointmentId}/arrival-approval</p>
 * <p>FE에서 이 이벤트를 수신하면 도착 확인 요청 목록을 다시 조회합니다.</p>
 *
 * <p>{@code approverId}, {@code approverNickname}: APPROVED 상태일 때만 채워지며, 그 외(생성·거절·취소)에는 null.</p>
 */
public record ArrivalApprovalBroadcastResponse(
        Long approvalId,
        Long appointmentId,
        ArrivalApprovalType type,
        ArrivalApprovalStatus status,
        Long approverId,
        String approverNickname
) {

    /** 생성·거절·취소 등 승인자 정보가 불필요한 경우에 사용하는 편의 생성자. */
    public ArrivalApprovalBroadcastResponse(Long approvalId, Long appointmentId,
                                             ArrivalApprovalType type, ArrivalApprovalStatus status) {
        this(approvalId, appointmentId, type, status, null, null);
    }
}
