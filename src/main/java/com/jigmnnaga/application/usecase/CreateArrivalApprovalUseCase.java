package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.request.CreateArrivalApprovalRequest;
import com.jigmnnaga.application.dto.response.ArrivalApprovalBroadcastResponse;
import com.jigmnnaga.application.event.AppointmentEventFactory;
import com.jigmnnaga.application.event.AppointmentEventPublisher;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import com.jigmnnaga.domain.service.ArrivalApprovalRequestGetService;
import com.jigmnnaga.domain.service.ArrivalApprovalRequestSaveService;
import com.jigmnnaga.global.util.TimeZones;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 수동 도착 확인 요청 생성 유스케이스.
 *
 * <p>ARRIVAL: DEPARTED 상태에서 최초 도착 확인 요청. requester == 도착 대상.</p>
 * <p>CORRECTION: ARRIVED 상태인 targetMember 의 도착 시각 보정 요청.
 * requester 와 targetMember 는 동일하거나 다를 수 있다.</p>
 *
 * <p>pending_key: '{appointmentId}:{requesterId}' — 타입 무관 1개만 PENDING 허용.</p>
 */
@Component
@RequiredArgsConstructor
public class CreateArrivalApprovalUseCase {

    private static final int REJECTION_COOLDOWN_MINUTES = 1;
    private static final String APPROVAL_TOPIC_PREFIX = "/sub/appointments/";
    private static final String APPROVAL_TOPIC_SUFFIX = "/arrival-approval";

    private final AppointmentParticipantGetService appointmentParticipantGetService;
    private final ArrivalApprovalRequestGetService arrivalApprovalRequestGetService;
    private final ArrivalApprovalRequestSaveService arrivalApprovalRequestSaveService;
    private final AppointmentEventPublisher appointmentEventPublisher;
    private final AppointmentEventFactory appointmentEventFactory;
    private final SimpMessagingTemplate messagingTemplate;

    @Transactional
    public Long create(Long memberId, Long appointmentId, CreateArrivalApprovalRequest request) {
        AppointmentParticipant me = appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        Appointment appointment = me.getAppointment();
        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);

        if (appointment.isCanceled()) {
            throw new BusinessException(ErrorCode.APPOINTMENT_CANCELED);
        }
        if (!appointment.isConfirmed()) {
            throw new BusinessException(ErrorCode.TRAVEL_DESTINATION_NOT_CONFIRMED);
        }

        ArrivalApprovalType type = request.type();

        if (type == ArrivalApprovalType.ARRIVAL) {
            return createArrival(me, appointment, memberId, appointmentId, now);
        } else {
            return createCorrection(me, appointment, memberId, appointmentId, now, request);
        }
    }

    private Long createArrival(AppointmentParticipant me, Appointment appointment,
                               Long memberId, Long appointmentId, LocalDateTime now) {
        if (appointment.isLocationSharingEnded(now)) {
            throw new BusinessException(ErrorCode.LOCATION_SHARING_ENDED);
        }

        DepartureStatus status = me.getDepartureStatus();
        if (status == DepartureStatus.BEFORE_DEPARTURE) {
            throw new BusinessException(ErrorCode.NOT_YET_DEPARTED);
        }
        if (status == DepartureStatus.ARRIVED) {
            throw new BusinessException(ErrorCode.ALREADY_ARRIVED);
        }

        checkNoApprover(appointment, memberId);
        checkNoPendingRequest(appointmentId, memberId);
        checkCooldown(appointmentId, memberId, ArrivalApprovalType.ARRIVAL, now);

        ArrivalApprovalRequest approvalRequest = ArrivalApprovalRequest.builder()
                .appointment(appointment)
                .requester(me.getMember())
                .type(ArrivalApprovalType.ARRIVAL)
                .requestedAt(now)
                .build();

        Long approvalId = arrivalApprovalRequestSaveService.save(approvalRequest).getId();

        // 트랜잭션 커밋 이후 알림 발행 — 커밋 전에 이벤트를 등록해야 @TransactionalEventListener가 받는다
        List<Long> approverIds = appointment.getAcceptedMemberIdsExcept(memberId);
        appointmentEventPublisher.publishNotification(
                appointmentEventFactory.arrivalApprovalRequested(
                        appointment, me.getMember().getNickname(), approvalId, approverIds));

        broadcastAfterCommit(appointmentId, approvalId, ArrivalApprovalType.ARRIVAL, ArrivalApprovalStatus.PENDING);

        return approvalId;
    }

    private Long createCorrection(AppointmentParticipant me, Appointment appointment,
                                  Long memberId, Long appointmentId, LocalDateTime now,
                                  CreateArrivalApprovalRequest request) {
        // CORRECTION 필수 필드 검증
        Long targetMemberId = request.targetMemberId();
        if (targetMemberId == null) {
            throw new BusinessException(ErrorCode.CORRECTION_MISSING_TARGET);
        }
        LocalDateTime proposedArrivedAt = request.proposedArrivedAt();
        if (proposedArrivedAt == null) {
            throw new BusinessException(ErrorCode.CORRECTION_MISSING_PROPOSED_ARRIVED_AT);
        }

        // targetMember 조회 및 ARRIVED 상태 검증
        AppointmentParticipant targetParticipant = appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, targetMemberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        if (targetParticipant.getDepartureStatus() != DepartureStatus.ARRIVED) {
            throw new BusinessException(ErrorCode.CORRECTION_TARGET_NOT_ARRIVED);
        }

        // proposedArrivedAt 범위 검증: 약속 당일, 현재 이전
        validateProposedArrivedAt(proposedArrivedAt, appointment, now);

        checkNoApprover(appointment, memberId);
        checkNoPendingRequest(appointmentId, memberId);
        checkCooldown(appointmentId, memberId, ArrivalApprovalType.CORRECTION, now);

        Member targetMember = targetParticipant.getMember();
        LocalDateTime previousArrivedAt = targetParticipant.getArrivedAt();

        ArrivalApprovalRequest approvalRequest = ArrivalApprovalRequest.builder()
                .appointment(appointment)
                .requester(me.getMember())
                .targetMember(targetMember)
                .type(ArrivalApprovalType.CORRECTION)
                .requestedAt(now)
                .proposedArrivedAt(proposedArrivedAt)
                .previousArrivedAt(previousArrivedAt)
                .build();

        Long approvalId = arrivalApprovalRequestSaveService.save(approvalRequest).getId();

        // 트랜잭션 커밋 이후 알림 발행
        List<Long> approverIds = appointment.getAcceptedMemberIdsExcept(memberId);
        appointmentEventPublisher.publishNotification(
                appointmentEventFactory.correctionRequested(
                        appointment, me.getMember().getNickname(), targetMember.getNickname(),
                        approvalId, approverIds));

        broadcastAfterCommit(appointmentId, approvalId, ArrivalApprovalType.CORRECTION, ArrivalApprovalStatus.PENDING);

        return approvalId;
    }

    private void validateProposedArrivedAt(LocalDateTime proposedArrivedAt, Appointment appointment,
                                           LocalDateTime now) {
        LocalDate confirmedDate = appointment.getConfirmedDate();
        if (confirmedDate != null && !proposedArrivedAt.toLocalDate().equals(confirmedDate)) {
            throw new BusinessException(ErrorCode.INVALID_PROPOSED_ARRIVED_AT);
        }
        if (proposedArrivedAt.isAfter(now)) {
            throw new BusinessException(ErrorCode.INVALID_PROPOSED_ARRIVED_AT);
        }
    }

    private void checkNoApprover(Appointment appointment, Long memberId) {
        if (appointment.getAcceptedMemberIdsExcept(memberId).isEmpty()) {
            throw new BusinessException(ErrorCode.ARRIVAL_APPROVAL_NO_APPROVER);
        }
    }

    private void checkNoPendingRequest(Long appointmentId, Long requesterId) {
        arrivalApprovalRequestGetService
                .findPendingByAppointmentIdAndRequesterId(appointmentId, requesterId)
                .ifPresent(pending -> {
                    throw new BusinessException(ErrorCode.ARRIVAL_APPROVAL_ALREADY_PENDING);
                });
    }

    private void checkCooldown(Long appointmentId, Long requesterId, ArrivalApprovalType type,
                               LocalDateTime now) {
        arrivalApprovalRequestGetService
                .findLatestRejectedByAppointmentIdAndRequesterIdAndType(appointmentId, requesterId, type)
                .ifPresent(rejected -> {
                    if (rejected.getRejectedAt() != null
                            && rejected.getRejectedAt().plusMinutes(REJECTION_COOLDOWN_MINUTES).isAfter(now)) {
                        throw new BusinessException(ErrorCode.ARRIVAL_APPROVAL_COOLDOWN);
                    }
                });
    }

    private void broadcastAfterCommit(Long appointmentId, Long approvalId,
                                       ArrivalApprovalType type, ArrivalApprovalStatus status) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                messagingTemplate.convertAndSend(
                        APPROVAL_TOPIC_PREFIX + appointmentId + APPROVAL_TOPIC_SUFFIX,
                        new ArrivalApprovalBroadcastResponse(approvalId, appointmentId, type, status));
            }
        });
    }
}
