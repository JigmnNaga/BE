package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.request.AppointmentLeaveRequest;
import com.jigmnnaga.application.dto.request.HostDelegateRequest;
import com.jigmnnaga.application.dto.response.ArrivalApprovalBroadcastResponse;
import com.jigmnnaga.application.event.AppointmentEventFactory;
import com.jigmnnaga.application.event.AppointmentEventPublisher;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.application.validator.AppointmentAccessValidator;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import com.jigmnnaga.domain.service.ArrivalApprovalRequestGetService;
import com.jigmnnaga.global.util.TimeZones;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@RequiredArgsConstructor
public class ParticipantManageUseCase {

    private static final String APPROVAL_TOPIC_PREFIX = "/sub/appointments/";
    private static final String APPROVAL_TOPIC_SUFFIX = "/arrival-approval";

    private final AppointmentParticipantGetService appointmentParticipantGetService;
    private final AppointmentAccessValidator appointmentAccessValidator;
    private final AppointmentEventPublisher appointmentEventPublisher;
    private final AppointmentEventFactory appointmentEventFactory;
    private final ArrivalApprovalRequestGetService arrivalApprovalRequestGetService;
    private final SimpMessagingTemplate messagingTemplate;

    @Transactional
    public void leaveAppointment(Long memberId, Long appointmentId, AppointmentLeaveRequest request) {
        AppointmentParticipant me = appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));
        Appointment appointment = me.getAppointment();

        if (me.isHost()) {
            if (appointment.getAcceptedMemberCount() == 1) {
                throw new BusinessException(ErrorCode.LAST_MEMBER_CANNOT_LEAVE);
            }
            if (request == null || request.newHostMemberId() == null) {
                throw new BusinessException(ErrorCode.NEW_HOST_REQUIRED);
            }
            AppointmentParticipant newHost = getOtherAcceptedParticipant(appointment, memberId, request.newHostMemberId());
            appointment.delegateHost(me, newHost);
            appointmentEventPublisher.publishNotification(
                    appointmentEventFactory.hostDelegated(appointment, newHost.getMember().getId()));
        }

        appointment.removeParticipant(me);
        appointmentEventPublisher.sendSystemMessage(appointment,
                appointmentEventFactory.leftChatMessage(me.getMember().getNickname()));

        // 승인 가능 참여자 소멸 시 PENDING 요청 자동 취소
        autoCancelPendingRequestsIfNoApprover(appointment, appointmentId, memberId);
    }

    @Transactional
    public void kickParticipant(Long memberId, Long appointmentId, Long targetMemberId) {
        Appointment appointment = getManageableAppointment(memberId, appointmentId);
        AppointmentParticipant target = getOtherAcceptedParticipant(appointment, memberId, targetMemberId);
        target.kick();
        appointmentEventPublisher.sendSystemMessage(appointment,
                appointmentEventFactory.kickedChatMessage(target.getMember().getNickname()));
        appointmentEventPublisher.publishNotification(appointmentEventFactory.kicked(appointment, targetMemberId));

        // 승인 가능 참여자 소멸 시 PENDING 요청 자동 취소
        autoCancelPendingRequestsIfNoApprover(appointment, appointmentId, targetMemberId);
    }

    @Transactional
    public void delegateHost(Long memberId, Long appointmentId, HostDelegateRequest request) {
        Appointment appointment = getManageableAppointment(memberId, appointmentId);
        AppointmentParticipant currentHost = appointment.findAcceptedParticipant(memberId).orElseThrow();
        AppointmentParticipant newHost = getOtherAcceptedParticipant(appointment, memberId, request.memberId());
        appointment.delegateHost(currentHost, newHost);
        appointmentEventPublisher.publishNotification(
                appointmentEventFactory.hostDelegated(appointment, newHost.getMember().getId()));
    }

    /**
     * 참여자 이탈/추방 후, 승인 가능한 참여자가 없어진 PENDING 요청을 자동 취소한다.
     *
     * <p>이탈/추방된 참여자(leavingMemberId)가 requester인 요청은 조용히 취소(requester가 없어졌으므로 알림 불필요).
     * 다른 참여자의 요청 중 승인 가능자가 0명이 되면 취소하고 requester에게 알림을 보낸다.</p>
     */
    private void autoCancelPendingRequestsIfNoApprover(Appointment appointment, Long appointmentId,
                                                        Long leavingMemberId) {
        List<ArrivalApprovalRequest> pendingRequests =
                arrivalApprovalRequestGetService.findAllPendingByAppointmentId(appointmentId);
        if (pendingRequests.isEmpty()) {
            return;
        }

        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);

        for (ArrivalApprovalRequest request : pendingRequests) {
            Long requesterId = request.getRequester().getId();
            boolean requesterIsLeaving = requesterId.equals(leavingMemberId);

            if (requesterIsLeaving) {
                // 요청자 본인이 떠남 → 조용히 취소
                request.cancel(now);
                broadcastCancelAfterCommit(appointmentId, request.getId(), request.getType());
            } else {
                // 이탈 후 승인 가능 참여자 재확인 (in-memory 최신 상태 기준)
                List<Long> remainingApprovers = appointment.getAcceptedMemberIdsExcept(requesterId);
                if (remainingApprovers.isEmpty()) {
                    request.cancel(now);
                    // 요청자에게 자동 취소 알림
                    appointmentEventPublisher.publishNotification(
                            appointmentEventFactory.arrivalApprovalAutoCancelled(
                                    appointment, request.getId(), requesterId));
                    broadcastCancelAfterCommit(appointmentId, request.getId(), request.getType());
                }
            }
        }
    }

    private void broadcastCancelAfterCommit(Long appointmentId, Long approvalId,
                                             com.jigmnnaga.domain.entity.ArrivalApprovalType type) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                messagingTemplate.convertAndSend(
                        APPROVAL_TOPIC_PREFIX + appointmentId + APPROVAL_TOPIC_SUFFIX,
                        new ArrivalApprovalBroadcastResponse(
                                approvalId, appointmentId, type, ArrivalApprovalStatus.CANCELLED));
            }
        });
    }

    private Appointment getManageableAppointment(Long memberId, Long appointmentId) {
        Appointment appointment = appointmentAccessValidator.getHostAppointment(memberId, appointmentId);
        appointmentAccessValidator.validateNotCanceled(appointment);
        return appointment;
    }

    private AppointmentParticipant getOtherAcceptedParticipant(Appointment appointment, Long memberId,
                                                               Long targetMemberId) {
        if (memberId.equals(targetMemberId)) {
            throw new BusinessException(ErrorCode.INVALID_TARGET_MEMBER);
        }
        return appointment.findAcceptedParticipant(targetMemberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_TARGET_MEMBER));
    }
}
