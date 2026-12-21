package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.request.ApproveArrivalApprovalRequest;
import com.jigmnnaga.application.dto.response.ArrivalApprovalBroadcastResponse;
import com.jigmnnaga.application.dto.response.ArrivalBroadcastResponse;
import com.jigmnnaga.application.dto.response.LocationSharingEndedResponse.Reason;
import com.jigmnnaga.application.event.AppointmentEventFactory;
import com.jigmnnaga.application.event.AppointmentEventPublisher;
import com.jigmnnaga.application.event.LocationSharingEndPublisher;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import com.jigmnnaga.domain.service.ArrivalApprovalRequestGetService;
import com.jigmnnaga.global.util.TimeZones;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 도착 확인 요청 승인 유스케이스.
 *
 * <p><b>잠금 순서 (데드락 방지)</b>: arrival_approval_request → appointment_participant</p>
 * <ul>
 *   <li>approval_request 비관적 잠금: 동시 approve/reject 충돌 직렬화</li>
 *   <li>participant 비관적 잠금: GPS 자동 도착과의 동시 participant 수정 직렬화</li>
 * </ul>
 *
 * <p><b>ARRIVAL GPS 선점 처리</b>: participant 가 이미 ARRIVED(GPS) 상태인 경우,</p>
 * <ul>
 *   <li>GPS 도착 시각을 previousArrivedAt 으로 이력 보관 (ArrivalApprovalRequest)</li>
 *   <li>correctArrivedAt() 으로 arrivedAt 만 승인자 선택 시각으로 교체</li>
 * </ul>
 *
 * <p><b>CORRECTION 처리</b>: targetMember 를 잠금 후
 * approvalRequest.getProposedArrivedAt() 으로 arrivedAt 을 보정한다.
 * 요청 본문의 arrivedAt 은 사용하지 않는다.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ApproveArrivalApprovalUseCase {

    private static final int ARRIVED_AT_LOOKBACK_MINUTES = 10;
    private static final String ARRIVAL_TOPIC_PREFIX = "/sub/appointments/";
    private static final String ARRIVAL_TOPIC_SUFFIX = "/arrival";
    private static final String APPROVAL_TOPIC_PREFIX = "/sub/appointments/";
    private static final String APPROVAL_TOPIC_SUFFIX = "/arrival-approval";

    private final AppointmentParticipantGetService appointmentParticipantGetService;
    private final ArrivalApprovalRequestGetService arrivalApprovalRequestGetService;
    private final AppointmentEventPublisher appointmentEventPublisher;
    private final AppointmentEventFactory appointmentEventFactory;
    private final LocationSharingEndPublisher locationSharingEndPublisher;
    private final SimpMessagingTemplate messagingTemplate;

    @Transactional
    public void approve(Long memberId, Long appointmentId, Long approvalId,
                        ApproveArrivalApprovalRequest request) {
        // 1. approval_request 잠금 (동시 approve/reject 직렬화)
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

        // 승인자는 잠금 없이 조회 (변경 없음)
        AppointmentParticipant approverParticipant = appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);

        if (approvalRequest.getType() == ArrivalApprovalType.CORRECTION) {
            approveCorrection(approvalRequest, approverParticipant, appointmentId, approvalId, now);
        } else {
            approveArrival(approvalRequest, approverParticipant, appointmentId, approvalId, now, request);
        }
    }

    private void approveArrival(ArrivalApprovalRequest approvalRequest,
                                AppointmentParticipant approverParticipant,
                                Long appointmentId, Long approvalId,
                                LocalDateTime now,
                                ApproveArrivalApprovalRequest request) {
        if (request.arrivedAt() == null) {
            throw new BusinessException(ErrorCode.ARRIVAL_MISSING_ARRIVED_AT);
        }
        LocalDateTime arrivedAt = request.arrivedAt();
        LocalDateTime minArrivedAt = approvalRequest.getRequestedAt().minusMinutes(ARRIVED_AT_LOOKBACK_MINUTES);

        if (arrivedAt.isBefore(minArrivedAt) || arrivedAt.isAfter(now)) {
            throw new BusinessException(ErrorCode.INVALID_ARRIVED_AT_RANGE);
        }

        // 2. participant 잠금 (GPS 자동 도착과의 동시 수정 직렬화)
        Long requesterId = approvalRequest.getRequester().getId();
        AppointmentParticipant requesterParticipant = appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberIdWithLock(appointmentId, requesterId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        if (requesterParticipant.getDepartureStatus() == DepartureStatus.ARRIVED) {
            // GPS 가 먼저 도착 처리한 경우: GPS 시각을 이력으로 남기고 arrivedAt 만 보정
            approvalRequest.recordGpsArrivedAt(requesterParticipant.getArrivedAt());
            requesterParticipant.correctArrivedAt(arrivedAt);
        } else {
            // 아직 DEPARTED 상태: 최초 도착 처리
            requesterParticipant.arrive(arrivedAt);
        }

        String approverNickname = approverParticipant.getMember().getNickname();
        String requesterNickname = approvalRequest.getRequester().getNickname();
        approvalRequest.approve(approverParticipant.getMember(), now, arrivedAt);

        // 위치 공유 종료
        locationSharingEndPublisher.publishAfterCommit(appointmentId, requesterId, Reason.ARRIVED, now);

        // 채팅방 시스템 메시지 (트랜잭션 커밋 후 WebSocket 방송)
        appointmentEventPublisher.sendSystemMessage(
                approvalRequest.getAppointment(),
                appointmentEventFactory.arrivalApprovedChatMessage(approverNickname, requesterNickname));

        // 알림: 모든 약속 참여자(승인자 제외)에게 전달
        Long approverId = approverParticipant.getMember().getId();
        List<Long> recipientIds = appointmentParticipantGetService
                .findAllAcceptedWithMemberByAppointmentId(appointmentId).stream()
                .map(p -> p.getMember().getId())
                .filter(id -> !id.equals(approverId))
                .toList();
        appointmentEventPublisher.publishNotification(
                appointmentEventFactory.arrivalApproved(
                        approvalRequest.getAppointment(), approvalId,
                        recipientIds, approverNickname, requesterNickname));

        // 커밋 후 WebSocket 브로드캐스트
        final LocalDateTime finalArrivedAt = arrivedAt;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                log.info("수동 도착 승인 완료 브로드캐스트. appointmentId={} approvalId={}", appointmentId, approvalId);
                // 기존 도착 이벤트 (도착 상태 변경 표시용)
                messagingTemplate.convertAndSend(
                        ARRIVAL_TOPIC_PREFIX + appointmentId + ARRIVAL_TOPIC_SUFFIX,
                        new ArrivalBroadcastResponse(requesterId, finalArrivedAt));
                // 승인 요청 상태 변경 이벤트 (승인자 정보 포함)
                messagingTemplate.convertAndSend(
                        APPROVAL_TOPIC_PREFIX + appointmentId + APPROVAL_TOPIC_SUFFIX,
                        new ArrivalApprovalBroadcastResponse(
                                approvalId, appointmentId,
                                ArrivalApprovalType.ARRIVAL, ArrivalApprovalStatus.APPROVED,
                                approverId, approverNickname));
            }
        });
    }

    private void approveCorrection(ArrivalApprovalRequest approvalRequest,
                                   AppointmentParticipant approverParticipant,
                                   Long appointmentId, Long approvalId,
                                   LocalDateTime now) {
        LocalDateTime proposedArrivedAt = approvalRequest.getProposedArrivedAt();

        // 2. targetMember participant 잠금
        Long targetMemberId = approvalRequest.getTargetMember().getId();
        AppointmentParticipant targetParticipant = appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberIdWithLock(appointmentId, targetMemberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        // CORRECTION: targetMember 의 arrivedAt 을 proposedArrivedAt 으로 보정
        targetParticipant.correctArrivedAt(proposedArrivedAt);

        String approverNickname = approverParticipant.getMember().getNickname();
        String requesterNickname = approvalRequest.getRequester().getNickname();
        approvalRequest.approve(approverParticipant.getMember(), now, proposedArrivedAt);

        Long requesterId = approvalRequest.getRequester().getId();

        // 채팅방 시스템 메시지 (트랜잭션 커밋 후 WebSocket 방송)
        appointmentEventPublisher.sendSystemMessage(
                approvalRequest.getAppointment(),
                appointmentEventFactory.correctionApprovedChatMessage(approverNickname, requesterNickname));

        // 알림: 모든 약속 참여자(승인자 제외)에게 전달
        Long approverId = approverParticipant.getMember().getId();
        List<Long> recipientIds = appointmentParticipantGetService
                .findAllAcceptedWithMemberByAppointmentId(appointmentId).stream()
                .map(p -> p.getMember().getId())
                .filter(id -> !id.equals(approverId))
                .toList();
        appointmentEventPublisher.publishNotification(
                appointmentEventFactory.correctionApproved(
                        approvalRequest.getAppointment(), approvalId,
                        recipientIds, approverNickname, requesterNickname));

        // 커밋 후 WebSocket 브로드캐스트 (승인자 정보 포함)
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                log.info("수동 도착 시각 수정 승인 완료 브로드캐스트. appointmentId={} approvalId={}", appointmentId, approvalId);
                messagingTemplate.convertAndSend(
                        APPROVAL_TOPIC_PREFIX + appointmentId + APPROVAL_TOPIC_SUFFIX,
                        new ArrivalApprovalBroadcastResponse(
                                approvalId, appointmentId,
                                ArrivalApprovalType.CORRECTION, ArrivalApprovalStatus.APPROVED,
                                approverId, approverNickname));
            }
        });
    }
}
