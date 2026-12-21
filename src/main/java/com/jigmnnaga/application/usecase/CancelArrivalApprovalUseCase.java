package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.response.ArrivalApprovalBroadcastResponse;
import com.jigmnnaga.application.event.AppointmentEventFactory;
import com.jigmnnaga.application.event.AppointmentEventPublisher;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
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

/**
 * 도착 확인 요청 취소 유스케이스.
 *
 * <p>요청자 본인만 취소할 수 있다.</p>
 * <p>비관적 쓰기 잠금으로 동시 approve와의 충돌을 방지한다.</p>
 */
@Component
@RequiredArgsConstructor
public class CancelArrivalApprovalUseCase {

    private static final String APPROVAL_TOPIC_PREFIX = "/sub/appointments/";
    private static final String APPROVAL_TOPIC_SUFFIX = "/arrival-approval";

    private final ArrivalApprovalRequestGetService arrivalApprovalRequestGetService;
    private final AppointmentEventPublisher appointmentEventPublisher;
    private final AppointmentEventFactory appointmentEventFactory;
    private final SimpMessagingTemplate messagingTemplate;

    @Transactional
    public void cancel(Long memberId, Long appointmentId, Long approvalId) {
        ArrivalApprovalRequest approvalRequest = arrivalApprovalRequestGetService
                .findByIdWithLock(approvalId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ARRIVAL_APPROVAL_NOT_FOUND));

        if (!approvalRequest.getAppointment().getId().equals(appointmentId)) {
            throw new BusinessException(ErrorCode.ARRIVAL_APPROVAL_NOT_FOUND);
        }

        if (!approvalRequest.getRequester().getId().equals(memberId)) {
            throw new BusinessException(ErrorCode.ARRIVAL_APPROVAL_NOT_REQUESTER);
        }

        approvalRequest.cancel(LocalDateTime.now(TimeZones.SEOUL));

        Appointment appointment = approvalRequest.getAppointment();
        ArrivalApprovalType type = approvalRequest.getType();
        String requesterNickname = approvalRequest.getRequester().getNickname();
        List<Long> recipientIds = appointment.getAcceptedMemberIdsExcept(memberId);

        // 알림: 기존 승인 가능 참여자에게 취소 통보
        appointmentEventPublisher.publishNotification(
                appointmentEventFactory.arrivalApprovalCancelled(
                        appointment, requesterNickname, approvalId, recipientIds));

        // 커밋 후 WebSocket 브로드캐스트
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
}
