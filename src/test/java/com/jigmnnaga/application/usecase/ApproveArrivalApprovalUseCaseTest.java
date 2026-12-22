package com.jigmnnaga.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jigmnnaga.application.dto.request.ApproveArrivalApprovalRequest;
import com.jigmnnaga.application.event.AppointmentEventFactory;
import com.jigmnnaga.application.event.AppointmentEventPublisher;
import com.jigmnnaga.application.event.LocationSharingEndPublisher;
import com.jigmnnaga.application.event.NotificationEvent;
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
import com.jigmnnaga.global.util.TimeZones;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ApproveArrivalApprovalUseCaseTest {

    @Mock
    private AppointmentParticipantGetService appointmentParticipantGetService;
    @Mock
    private ArrivalApprovalRequestGetService arrivalApprovalRequestGetService;
    @Mock
    private AppointmentEventPublisher appointmentEventPublisher;
    @Mock
    private AppointmentEventFactory appointmentEventFactory;
    @Mock
    private LocationSharingEndPublisher locationSharingEndPublisher;
    @Mock
    private SimpMessagingTemplate messagingTemplate;

    @InjectMocks
    private ApproveArrivalApprovalUseCase useCase;

    private static final Long APPOINTMENT_ID = 100L;
    private static final Long APPROVAL_ID = 10L;
    private static final Long REQUESTER_ID = 1L;
    private static final Long APPROVER_ID = 2L;

    // ── ARRIVAL 승인 성공 ─────────────────────────────────────────────────────

    @Test
    @DisplayName("ARRIVAL 승인 성공 시 requester.arrive() 호출, 위치공유 종료, 채팅·알림 이벤트 발행")
    void approve_arrival_success_callsArriveAndPublishesEvents() {
        LocalDateTime requestedAt = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(5);
        LocalDateTime arrivedAt = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(3);

        // 모킹 객체 사전 조립
        Member requesterMember = member(REQUESTER_ID, "요청자");
        Member approverMember = member(APPROVER_ID, "승인자");
        Appointment appointment = appointment();
        ArrivalApprovalRequest approvalRequest = pendingRequest(
                ArrivalApprovalType.ARRIVAL, appointment, requesterMember, requestedAt);
        AppointmentParticipant approverParticipant = participant(approverMember);
        AppointmentParticipant requesterParticipant = participant(requesterMember);
        when(requesterParticipant.getDepartureStatus()).thenReturn(DepartureStatus.DEPARTED);

        stubApprovalRequest(approvalRequest);
        stubApproverParticipant(approverParticipant);
        stubRequesterWithLock(REQUESTER_ID, requesterParticipant);
        stubAllParticipants(List.of(REQUESTER_ID, APPROVER_ID));
        when(appointmentEventFactory.arrivalApprovedChatMessage("승인자", "요청자")).thenReturn("채팅메시지");
        when(appointmentEventFactory.arrivalApproved(any(), anyLong(), any(), any(), any()))
                .thenReturn(mock(NotificationEvent.class));

        try (MockedStatic<TransactionSynchronizationManager> txSync =
                     mockStatic(TransactionSynchronizationManager.class)) {

            useCase.approve(APPROVER_ID, APPOINTMENT_ID, APPROVAL_ID,
                    new ApproveArrivalApprovalRequest(arrivedAt));

            verify(requesterParticipant).arrive(arrivedAt);
            verify(approvalRequest).approve(eq(approverMember), any(LocalDateTime.class), eq(arrivedAt));
            verify(locationSharingEndPublisher).publishAfterCommit(eq(APPOINTMENT_ID), eq(REQUESTER_ID), any(), any());
            verify(appointmentEventPublisher).sendSystemMessage(eq(appointment), eq("채팅메시지"));
            verify(appointmentEventPublisher).publishNotification(any());
            txSync.verify(() -> TransactionSynchronizationManager.registerSynchronization(any()));
        }
    }

    @Test
    @DisplayName("ARRIVAL 승인 시 알림 수신자 목록에서 승인자는 제외된다")
    void approve_arrival_notificationExcludesApprover() {
        LocalDateTime requestedAt = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(5);
        LocalDateTime arrivedAt = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(3);
        Long thirdMemberId = 3L;

        Member requesterMember = member(REQUESTER_ID, "요청자");
        Member approverMember = member(APPROVER_ID, "승인자");
        Appointment appointment = appointment();
        ArrivalApprovalRequest approvalRequest = pendingRequest(
                ArrivalApprovalType.ARRIVAL, appointment, requesterMember, requestedAt);
        AppointmentParticipant approverParticipant = participant(approverMember);
        AppointmentParticipant requesterParticipant = participant(requesterMember);
        when(requesterParticipant.getDepartureStatus()).thenReturn(DepartureStatus.DEPARTED);

        stubApprovalRequest(approvalRequest);
        stubApproverParticipant(approverParticipant);
        stubRequesterWithLock(REQUESTER_ID, requesterParticipant);
        // 승인자 포함 3명 → 알림 수신자는 2명
        stubAllParticipants(List.of(REQUESTER_ID, APPROVER_ID, thirdMemberId));
        when(appointmentEventFactory.arrivalApprovedChatMessage(any(), any())).thenReturn("채팅메시지");
        when(appointmentEventFactory.arrivalApproved(any(), anyLong(), any(), any(), any()))
                .thenReturn(mock(NotificationEvent.class));

        // recipientIds 캡처용
        ArgumentCaptor<List<Long>> recipientsCaptor = ArgumentCaptor.forClass(List.class);

        try (MockedStatic<TransactionSynchronizationManager> txSync =
                     mockStatic(TransactionSynchronizationManager.class)) {

            useCase.approve(APPROVER_ID, APPOINTMENT_ID, APPROVAL_ID,
                    new ApproveArrivalApprovalRequest(arrivedAt));

            verify(appointmentEventFactory).arrivalApproved(
                    any(), eq(APPROVAL_ID), recipientsCaptor.capture(), any(), any());
        }

        List<Long> recipients = recipientsCaptor.getValue();
        assertThat(recipients).doesNotContain(APPROVER_ID);
        assertThat(recipients).containsExactlyInAnyOrder(REQUESTER_ID, thirdMemberId);
    }

    @Test
    @DisplayName("GPS가 먼저 도착 처리한 경우 recordGpsArrivedAt() 후 correctArrivedAt() 호출")
    void approve_arrival_gpsPreempted_correctsArrivedAt() {
        LocalDateTime requestedAt = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(5);
        LocalDateTime arrivedAt = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(3);
        LocalDateTime gpsArrivedAt = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(1);

        Member requesterMember = member(REQUESTER_ID, "요청자");
        Member approverMember = member(APPROVER_ID, "승인자");
        Appointment appointment = appointment();
        ArrivalApprovalRequest approvalRequest = pendingRequest(
                ArrivalApprovalType.ARRIVAL, appointment, requesterMember, requestedAt);
        AppointmentParticipant approverParticipant = participant(approverMember);
        AppointmentParticipant requesterParticipant = participant(requesterMember);
        // GPS가 이미 ARRIVED 처리
        when(requesterParticipant.getDepartureStatus()).thenReturn(DepartureStatus.ARRIVED);
        when(requesterParticipant.getArrivedAt()).thenReturn(gpsArrivedAt);

        stubApprovalRequest(approvalRequest);
        stubApproverParticipant(approverParticipant);
        stubRequesterWithLock(REQUESTER_ID, requesterParticipant);
        stubAllParticipants(List.of(REQUESTER_ID, APPROVER_ID));
        when(appointmentEventFactory.arrivalApprovedChatMessage(any(), any())).thenReturn("채팅메시지");
        when(appointmentEventFactory.arrivalApproved(any(), anyLong(), any(), any(), any()))
                .thenReturn(mock(NotificationEvent.class));

        try (MockedStatic<TransactionSynchronizationManager> txSync =
                     mockStatic(TransactionSynchronizationManager.class)) {

            useCase.approve(APPROVER_ID, APPOINTMENT_ID, APPROVAL_ID,
                    new ApproveArrivalApprovalRequest(arrivedAt));

            verify(approvalRequest).recordGpsArrivedAt(gpsArrivedAt);
            verify(requesterParticipant).correctArrivedAt(arrivedAt);
            verify(requesterParticipant, never()).arrive(any());
        }
    }

    // ── ARRIVAL 승인 예외 ─────────────────────────────────────────────────────

    @Test
    @DisplayName("ARRIVAL 승인 시 arrivedAt이 null이면 ARRIVAL_MISSING_ARRIVED_AT 예외")
    void approve_arrival_arrivedAtNull_throwsMissingArrivedAt() {
        Member requesterMember = member(REQUESTER_ID, "요청자");
        Member approverMember = member(APPROVER_ID, "승인자");
        Appointment appointment = appointment();
        ArrivalApprovalRequest approvalRequest = pendingRequest(
                ArrivalApprovalType.ARRIVAL, appointment, requesterMember, LocalDateTime.now(TimeZones.SEOUL).minusMinutes(5));
        AppointmentParticipant approverParticipant = participant(approverMember);

        stubApprovalRequest(approvalRequest);
        stubApproverParticipant(approverParticipant);

        assertThatThrownBy(() ->
                useCase.approve(APPROVER_ID, APPOINTMENT_ID, APPROVAL_ID,
                        new ApproveArrivalApprovalRequest(null)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ARRIVAL_MISSING_ARRIVED_AT);
    }

    @Test
    @DisplayName("ARRIVAL 승인 시 arrivedAt이 미래이면 INVALID_ARRIVED_AT_RANGE 예외")
    void approve_arrival_arrivedAtFuture_throwsInvalidRange() {
        Member requesterMember = member(REQUESTER_ID, "요청자");
        Member approverMember = member(APPROVER_ID, "승인자");
        Appointment appointment = appointment();
        ArrivalApprovalRequest approvalRequest = pendingRequest(
                ArrivalApprovalType.ARRIVAL, appointment, requesterMember, LocalDateTime.now(TimeZones.SEOUL).minusMinutes(5));
        AppointmentParticipant approverParticipant = participant(approverMember);

        stubApprovalRequest(approvalRequest);
        stubApproverParticipant(approverParticipant);

        assertThatThrownBy(() ->
                useCase.approve(APPROVER_ID, APPOINTMENT_ID, APPROVAL_ID,
                        new ApproveArrivalApprovalRequest(LocalDateTime.now(TimeZones.SEOUL).plusMinutes(5))))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_ARRIVED_AT_RANGE);
    }

    @Test
    @DisplayName("요청자 본인이 승인하면 ARRIVAL_APPROVAL_REQUESTER_CANNOT_APPROVE 예외")
    void approve_selfApprove_throwsRequesterCannotApprove() {
        Member requesterMember = member(REQUESTER_ID, "요청자");
        Appointment appointment = appointment();
        ArrivalApprovalRequest approvalRequest = pendingRequest(
                ArrivalApprovalType.ARRIVAL, appointment, requesterMember, LocalDateTime.now(TimeZones.SEOUL).minusMinutes(5));

        stubApprovalRequest(approvalRequest);

        assertThatThrownBy(() ->
                useCase.approve(REQUESTER_ID, APPOINTMENT_ID, APPROVAL_ID,
                        new ApproveArrivalApprovalRequest(LocalDateTime.now(TimeZones.SEOUL).minusMinutes(2))))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ARRIVAL_APPROVAL_REQUESTER_CANNOT_APPROVE);
    }

    @Test
    @DisplayName("이미 처리된 요청에 승인하면 ARRIVAL_APPROVAL_NOT_PENDING 예외")
    void approve_notPending_throwsNotPending() {
        Member requesterMember = member(REQUESTER_ID, "요청자");
        Appointment appointment = appointment();
        ArrivalApprovalRequest approvalRequest = mock(ArrivalApprovalRequest.class);
        when(approvalRequest.getAppointment()).thenReturn(appointment);
        when(approvalRequest.isPending()).thenReturn(false);
        when(approvalRequest.getRequester()).thenReturn(requesterMember);

        when(arrivalApprovalRequestGetService.findByIdWithLock(APPROVAL_ID))
                .thenReturn(Optional.of(approvalRequest));

        assertThatThrownBy(() ->
                useCase.approve(APPROVER_ID, APPOINTMENT_ID, APPROVAL_ID,
                        new ApproveArrivalApprovalRequest(LocalDateTime.now(TimeZones.SEOUL).minusMinutes(2))))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ARRIVAL_APPROVAL_NOT_PENDING);
    }

    @Test
    @DisplayName("승인 요청이 존재하지 않으면 ARRIVAL_APPROVAL_NOT_FOUND 예외")
    void approve_notFound_throwsNotFound() {
        when(arrivalApprovalRequestGetService.findByIdWithLock(APPROVAL_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                useCase.approve(APPROVER_ID, APPOINTMENT_ID, APPROVAL_ID,
                        new ApproveArrivalApprovalRequest(LocalDateTime.now(TimeZones.SEOUL).minusMinutes(2))))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ARRIVAL_APPROVAL_NOT_FOUND);
    }

    // ── CORRECTION 승인 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("CORRECTION 승인 성공 시 targetParticipant.correctArrivedAt() 호출 및 이벤트 발행")
    void approve_correction_success_callsCorrectArrivedAtAndPublishesEvents() {
        Long targetMemberId = 5L;
        LocalDateTime proposedArrivedAt = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(10);

        Member requesterMember = member(REQUESTER_ID, "요청자");
        Member approverMember = member(APPROVER_ID, "승인자");
        Member targetMember = member(targetMemberId, "대상자");
        Appointment appointment = appointment();
        ArrivalApprovalRequest approvalRequest = pendingCorrectionRequest(
                appointment, requesterMember, targetMember, proposedArrivedAt);
        AppointmentParticipant approverParticipant = participant(approverMember);
        AppointmentParticipant targetParticipant = participant(targetMember);

        stubApprovalRequest(approvalRequest);
        stubApproverParticipant(approverParticipant);
        stubTargetWithLock(targetMemberId, targetParticipant);
        stubAllParticipants(List.of(REQUESTER_ID, APPROVER_ID, targetMemberId));
        when(appointmentEventFactory.correctionApprovedChatMessage("승인자", "요청자")).thenReturn("채팅메시지");
        when(appointmentEventFactory.correctionApproved(any(), anyLong(), any(), any(), any()))
                .thenReturn(mock(NotificationEvent.class));

        try (MockedStatic<TransactionSynchronizationManager> txSync =
                     mockStatic(TransactionSynchronizationManager.class)) {

            useCase.approve(APPROVER_ID, APPOINTMENT_ID, APPROVAL_ID,
                    new ApproveArrivalApprovalRequest(null));

            verify(targetParticipant).correctArrivedAt(proposedArrivedAt);
            verify(approvalRequest).approve(eq(approverMember), any(LocalDateTime.class), eq(proposedArrivedAt));
            verify(appointmentEventPublisher).sendSystemMessage(eq(appointment), eq("채팅메시지"));
            verify(appointmentEventPublisher).publishNotification(any());
            txSync.verify(() -> TransactionSynchronizationManager.registerSynchronization(any()));
        }
    }

    @Test
    @DisplayName("CORRECTION 승인 시 알림 수신자 목록에서 승인자는 제외된다")
    void approve_correction_notificationExcludesApprover() {
        Long targetMemberId = 5L;
        LocalDateTime proposedArrivedAt = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(10);

        Member requesterMember = member(REQUESTER_ID, "요청자");
        Member approverMember = member(APPROVER_ID, "승인자");
        Member targetMember = member(targetMemberId, "대상자");
        Appointment appointment = appointment();
        ArrivalApprovalRequest approvalRequest = pendingCorrectionRequest(
                appointment, requesterMember, targetMember, proposedArrivedAt);
        AppointmentParticipant approverParticipant = participant(approverMember);
        AppointmentParticipant targetParticipant = participant(targetMember);

        stubApprovalRequest(approvalRequest);
        stubApproverParticipant(approverParticipant);
        stubTargetWithLock(targetMemberId, targetParticipant);
        stubAllParticipants(List.of(REQUESTER_ID, APPROVER_ID, targetMemberId));
        when(appointmentEventFactory.correctionApprovedChatMessage(any(), any())).thenReturn("채팅메시지");
        when(appointmentEventFactory.correctionApproved(any(), anyLong(), any(), any(), any()))
                .thenReturn(mock(NotificationEvent.class));

        ArgumentCaptor<List<Long>> recipientsCaptor = ArgumentCaptor.forClass(List.class);

        try (MockedStatic<TransactionSynchronizationManager> txSync =
                     mockStatic(TransactionSynchronizationManager.class)) {

            useCase.approve(APPROVER_ID, APPOINTMENT_ID, APPROVAL_ID,
                    new ApproveArrivalApprovalRequest(null));

            verify(appointmentEventFactory).correctionApproved(
                    any(), eq(APPROVAL_ID), recipientsCaptor.capture(), any(), any());
        }

        List<Long> recipients = recipientsCaptor.getValue();
        assertThat(recipients).doesNotContain(APPROVER_ID);
        assertThat(recipients).containsExactlyInAnyOrder(REQUESTER_ID, targetMemberId);
    }

    // ── 헬퍼 ─────────────────────────────────────────────────────────────────

    private Member member(Long id, String nickname) {
        Member m = mock(Member.class);
        when(m.getId()).thenReturn(id);
        when(m.getNickname()).thenReturn(nickname);
        return m;
    }

    private Appointment appointment() {
        Appointment a = mock(Appointment.class);
        when(a.getId()).thenReturn(APPOINTMENT_ID);
        return a;
    }

    private ArrivalApprovalRequest pendingRequest(ArrivalApprovalType type, Appointment appointment,
                                                   Member requester, LocalDateTime requestedAt) {
        ArrivalApprovalRequest r = mock(ArrivalApprovalRequest.class);
        when(r.getAppointment()).thenReturn(appointment);
        when(r.isPending()).thenReturn(true);
        when(r.getType()).thenReturn(type);
        when(r.getRequestedAt()).thenReturn(requestedAt);
        when(r.getRequester()).thenReturn(requester);
        return r;
    }

    private ArrivalApprovalRequest pendingCorrectionRequest(Appointment appointment, Member requester,
                                                             Member targetMember,
                                                             LocalDateTime proposedArrivedAt) {
        ArrivalApprovalRequest r = mock(ArrivalApprovalRequest.class);
        when(r.getAppointment()).thenReturn(appointment);
        when(r.isPending()).thenReturn(true);
        when(r.getType()).thenReturn(ArrivalApprovalType.CORRECTION);
        when(r.getRequester()).thenReturn(requester);
        when(r.getTargetMember()).thenReturn(targetMember);
        when(r.getProposedArrivedAt()).thenReturn(proposedArrivedAt);
        return r;
    }

    private AppointmentParticipant participant(Member member) {
        AppointmentParticipant p = mock(AppointmentParticipant.class);
        when(p.getMember()).thenReturn(member);
        return p;
    }

    private void stubApprovalRequest(ArrivalApprovalRequest request) {
        when(arrivalApprovalRequestGetService.findByIdWithLock(APPROVAL_ID))
                .thenReturn(Optional.of(request));
    }

    private void stubApproverParticipant(AppointmentParticipant approver) {
        when(appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(APPOINTMENT_ID, APPROVER_ID))
                .thenReturn(Optional.of(approver));
    }

    private void stubRequesterWithLock(Long requesterId, AppointmentParticipant requester) {
        when(appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberIdWithLock(APPOINTMENT_ID, requesterId))
                .thenReturn(Optional.of(requester));
    }

    private void stubTargetWithLock(Long targetMemberId, AppointmentParticipant target) {
        when(appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberIdWithLock(APPOINTMENT_ID, targetMemberId))
                .thenReturn(Optional.of(target));
    }

    private void stubAllParticipants(List<Long> memberIds) {
        List<AppointmentParticipant> participants = memberIds.stream()
                .map(id -> participant(member(id, "닉네임" + id)))
                .toList();
        when(appointmentParticipantGetService
                .findAllAcceptedWithMemberByAppointmentId(APPOINTMENT_ID))
                .thenReturn(participants);
    }
}
