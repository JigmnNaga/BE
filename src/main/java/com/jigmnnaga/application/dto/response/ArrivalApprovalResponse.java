package com.jigmnnaga.application.dto.response;

import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.entity.Member;
import java.time.LocalDateTime;

public record ArrivalApprovalResponse(
        Long id,
        Long requesterId,
        String requesterNickname,
        /** CORRECTION 타입에서만 존재. ARRIVAL 타입은 null (대상이 requester 자신이므로). */
        Long targetMemberId,
        /** CORRECTION 타입에서만 존재. ARRIVAL 타입은 null. */
        String targetMemberNickname,
        ArrivalApprovalType type,
        ArrivalApprovalStatus status,
        LocalDateTime requestedAt,
        /** CORRECTION 타입: 생성 시 요청자가 제안한 도착 시각. ARRIVAL 타입: 승인 완료 후 세팅된다. */
        LocalDateTime proposedArrivedAt,
        LocalDateTime previousArrivedAt,
        /** 요청자의 현재 출발 상태. FE 에서 GPS 자동 도착 여부(ARRIVED)를 구분하는 데 사용한다. */
        DepartureStatus requesterDepartureStatus
) {
    public static ArrivalApprovalResponse from(ArrivalApprovalRequest request,
                                               DepartureStatus requesterDepartureStatus) {
        Member targetMember = request.getTargetMember();
        return new ArrivalApprovalResponse(
                request.getId(),
                request.getRequester().getId(),
                request.getRequester().getNickname(),
                targetMember != null ? targetMember.getId() : null,
                targetMember != null ? targetMember.getNickname() : null,
                request.getType(),
                request.getStatus(),
                request.getRequestedAt(),
                request.getProposedArrivedAt(),
                request.getPreviousArrivedAt(),
                requesterDepartureStatus
        );
    }
}
