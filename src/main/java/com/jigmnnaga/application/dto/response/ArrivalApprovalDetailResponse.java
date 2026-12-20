package com.jigmnnaga.application.dto.response;

import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.entity.Member;
import java.time.LocalDateTime;

/**
 * 개별 도착 확인 요청 상태 조회 응답.
 *
 * <p>PENDING·APPROVED·REJECTED·CANCELLED 모든 상태를 조회할 수 있으며,
 * 앱 재실행 후 상태를 복원하거나 처리 결과를 확인하는 데 사용한다.</p>
 */
public record ArrivalApprovalDetailResponse(
        Long id,
        Long appointmentId,
        ArrivalApprovalType type,
        ArrivalApprovalStatus status,
        LocalDateTime requestedAt,
        LocalDateTime approvedAt,
        LocalDateTime rejectedAt,
        LocalDateTime cancelledAt,
        /** CORRECTION: 요청자가 제안한 도착 시각. ARRIVAL: 승인 완료 시 승인자가 선택한 도착 시각. */
        LocalDateTime proposedArrivedAt,
        /** CORRECTION: 수정 이전 도착 시각. ARRIVAL: null. */
        LocalDateTime previousArrivedAt,
        MemberInfo requester,
        /** CORRECTION 타입에서만 존재. ARRIVAL 타입은 null. */
        MemberInfo targetMember,
        /** 승인 또는 거절한 참여자. PENDING·CANCELLED 상태에서는 null. */
        MemberInfo approver
) {

    public record MemberInfo(Long memberId, String nickname) {
        public static MemberInfo from(Member member) {
            return member == null ? null : new MemberInfo(member.getId(), member.getNickname());
        }
    }

    public static ArrivalApprovalDetailResponse from(ArrivalApprovalRequest request, Long appointmentId) {
        return new ArrivalApprovalDetailResponse(
                request.getId(),
                appointmentId,
                request.getType(),
                request.getStatus(),
                request.getRequestedAt(),
                request.getApprovedAt(),
                request.getRejectedAt(),
                request.getCancelledAt(),
                request.getProposedArrivedAt(),
                request.getPreviousArrivedAt(),
                MemberInfo.from(request.getRequester()),
                MemberInfo.from(request.getTargetMember()),
                MemberInfo.from(request.getApprover())
        );
    }
}
