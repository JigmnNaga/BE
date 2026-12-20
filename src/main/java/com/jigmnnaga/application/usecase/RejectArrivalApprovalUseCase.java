package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.response.ArrivalApprovalBroadcastResponse;
import com.jigmnnaga.application.event.AppointmentEventFactory;
import com.jigmnnaga.application.event.AppointmentEventPublisher;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import com.jigmnnaga.domain.service.ArrivalApprovalRequestGetService;
import com.jigmnnaga.global.util.TimeZones;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 도착 확인 요청 거절 유스케이스.
 *
 * <p>비관적 쓰기 잠금으로 동시 approve/reject 충돌을 방지한다.</p>
 */
@Component
@RequiredArgsConstructor
public class RejectArrivalApprovalUseCase {

    private static final String APPROVAL_TOPIC_PREFIX = "/sub/appointments/";
    private static final String APPROVAL_TOPIC_SUFFIX = "/arrival-approval";

    private final AppointmentParticipantGetService appointmentParticipantGetService;
    private final ArrivalApprovalRequestGetService arrivalApprovalRequestGetService;
    private final AppointmentEventPublisher appointmentEventPublisher;
    private final AppointmentEventFactory appointmentEventFactory;
    private final SimpMessagingTemplate messagingTemplate;

    @Transactional
    public void reject(Long memberId, Long appointmentId, Long approvalId) {
        ArrivalApprovalRequest approvalRequest = arrivalApprovalRequestGetService
                .findByIdWithLock(approvalId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ARRIVAL_APPROVAL_NOT_FOUND));

        if (!approvalRequest.getAppointment().getId().equals(appointmentId)) {
            throw new BusinessException(ErrorCode.ARRIVAL_APPROVAL_NOT_FOUND);
        }

        if (!approvalRequest.isPending()) {
            throw new BusinessException(ErrorCode.ARRIVAL_APPROVAL_NOT_PENDING);
        }

        if (approvalRequest.getRequester().getId().equals(memberId)) {
            throw new BusinessException(ErrorCode.ARRIVAL_APPROVAL_REQUESTER_CANNOT_APPROVE);
        }

        AppointmentParticipant rejecterParticipant = appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);
        approvalRequest.reject(rejecterParticipant.getMember(), now);

        ArrivalApprovalType type = approvalRequest.getType();
        Long requesterId = approvalRequest.getRequester().getId();

        // 알림: 요청자에게 거절 통보
        if (type == ArrivalApprovalType.CORRECTION) {
            appointmentEventPublisher.publishNotification(
                    appointmentEventFactory.correctionRejected(
                            approvalRequest.getAppointment(), approvalId, requesterId));
        } else {
            appointmentEventPublisher.publishNotification(
                    appointmentEventFactory.arrivalRejected(
                            approvalRequest.getAppointment(), approvalId, requesterId));
        }

        // 커밋 후 WebSocket 브로드캐스트
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                messagingTemplate.convertAndSend(
                        APPROVAL_TOPIC_PREFIX + appointmentId + APPROVAL_TOPIC_SUFFIX,
                        new ArrivalApprovalBroadcastResponse(
                                approvalId, appointmentId, type, ArrivalApprovalStatus.REJECTED));
            }
        });
    }
}
