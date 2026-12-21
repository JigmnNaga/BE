package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.response.ArrivalApprovalDetailResponse;
import com.jigmnnaga.application.dto.response.ArrivalApprovalResponse;
import com.jigmnnaga.application.dto.response.MyLatestArrivalApprovalResponse;
import com.jigmnnaga.application.dto.response.RejectionCooldownResponse;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import com.jigmnnaga.domain.service.ArrivalApprovalRequestGetService;
import com.jigmnnaga.global.util.TimeZones;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 도착 확인 요청 조회 유스케이스.
 *
 * <ul>
 *   <li>{@link #getPendingApprovals} — PENDING 목록 조회</li>
 *   <li>{@link #getDetail} — 개별 요청 상태 조회 (모든 상태)</li>
 *   <li>{@link #getCooldown} — 거절 후 재요청 가능 시각 조회</li>
 *   <li>{@link #getMyLatest} — 내 최근 요청 조회 (앱 재실행 복원용)</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class GetArrivalApprovalUseCase {

    private static final int REJECTION_COOLDOWN_MINUTES = 1;

    private final AppointmentParticipantGetService appointmentParticipantGetService;
    private final ArrivalApprovalRequestGetService arrivalApprovalRequestGetService;

    @Transactional(readOnly = true)
    public List<ArrivalApprovalResponse> getPendingApprovals(Long memberId, Long appointmentId) {
        appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        return arrivalApprovalRequestGetService
                .findAllPendingWithRequesterByAppointmentId(appointmentId)
                .stream()
                .map(request -> {
                    DepartureStatus departureStatus = appointmentParticipantGetService
                            .findAcceptedByAppointmentIdAndMemberId(
                                    appointmentId, request.getRequester().getId())
                            .map(AppointmentParticipant::getDepartureStatus)
                            .orElse(null);
                    return ArrivalApprovalResponse.from(request, departureStatus);
                })
                .toList();
    }

    /** 개별 도착 확인 요청 상태 조회. 약속 참여자이면 모든 상태(PENDING·APPROVED·REJECTED·CANCELLED) 조회 가능. */
    @Transactional(readOnly = true)
    public ArrivalApprovalDetailResponse getDetail(Long memberId, Long appointmentId, Long approvalId) {
        appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        ArrivalApprovalRequest request = arrivalApprovalRequestGetService
                .findByIdWithDetails(approvalId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ARRIVAL_APPROVAL_NOT_FOUND));

        // approvalId가 이 약속에 속하는지 검증
        if (!request.getAppointment().getId().equals(appointmentId)) {
            throw new BusinessException(ErrorCode.ARRIVAL_APPROVAL_NOT_FOUND);
        }

        return ArrivalApprovalDetailResponse.from(request, appointmentId);
    }

    /**
     * 거절 후 재요청 가능 시각 조회.
     *
     * <ul>
     *   <li>거절 이력 없음 → {@code lastRejectedAt: null, retryAvailableAt: null}</li>
     *   <li>쿨타임 중 → 두 필드 모두 설정</li>
     *   <li>쿨타임 만료 → {@code lastRejectedAt} 설정, {@code retryAvailableAt: null}</li>
     * </ul>
     */
    @Transactional(readOnly = true)
    public RejectionCooldownResponse getCooldown(Long memberId, Long appointmentId,
                                                 ArrivalApprovalType type) {
        appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);
        return arrivalApprovalRequestGetService
                .findLatestRejectedByAppointmentIdAndRequesterIdAndType(appointmentId, memberId, type)
                .map(rejected -> {
                    LocalDateTime rejectedAt = rejected.getRejectedAt();
                    LocalDateTime retryAt = rejectedAt.plusMinutes(REJECTION_COOLDOWN_MINUTES);
                    return new RejectionCooldownResponse(
                            rejectedAt,
                            retryAt.isAfter(now) ? retryAt : null,
                            now
                    );
                })
                .orElseGet(() -> new RejectionCooldownResponse(null, null, now));
    }

    /**
     * 내 최근 도착 확인 요청 조회. 요청이 없으면 null 반환.
     * 거절 상태이면 재요청 가능 시각도 함께 반환한다.
     */
    @Transactional(readOnly = true)
    public MyLatestArrivalApprovalResponse getMyLatest(Long memberId, Long appointmentId) {
        appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        return arrivalApprovalRequestGetService
                .findLatestByAppointmentIdAndRequesterId(appointmentId, memberId)
                .map(request -> {
                    LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);
                    LocalDateTime rejectedAt = request.getRejectedAt();
                    LocalDateTime retryAvailableAt = null;
                    if (rejectedAt != null) {
                        LocalDateTime candidate = rejectedAt.plusMinutes(REJECTION_COOLDOWN_MINUTES);
                        retryAvailableAt = candidate.isAfter(now) ? candidate : null;
                    }
                    return new MyLatestArrivalApprovalResponse(
                            request.getId(),
                            request.getType(),
                            request.getStatus(),
                            request.getRequestedAt(),
                            rejectedAt,
                            retryAvailableAt,
                            now
                    );
                })
                .orElse(null);
    }
}
