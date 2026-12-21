package com.jigmnnaga.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ArrivalApprovalRequestTest {

    private static final Long APPOINTMENT_ID = 1L;
    private static final Long REQUESTER_ID = 10L;
    private static final Long APPROVER_ID = 20L;
    private static final LocalDateTime REQUESTED_AT = LocalDateTime.of(2024, 6, 1, 14, 0);
    private static final LocalDateTime APPROVED_AT = LocalDateTime.of(2024, 6, 1, 14, 5);
    private static final LocalDateTime REJECTED_AT = LocalDateTime.of(2024, 6, 1, 14, 5);
    private static final LocalDateTime CANCELLED_AT = LocalDateTime.of(2024, 6, 1, 14, 3);
    private static final LocalDateTime PROPOSED_ARRIVED_AT = LocalDateTime.of(2024, 6, 1, 13, 55);
    private static final LocalDateTime PREVIOUS_ARRIVED_AT = LocalDateTime.of(2024, 6, 1, 14, 10);

    private Appointment appointment(Long id) {
        Appointment appointment = mock(Appointment.class);
        when(appointment.getId()).thenReturn(id);
        return appointment;
    }

    private Member member(Long id) {
        Member member = mock(Member.class);
        when(member.getId()).thenReturn(id);
        return member;
    }

    private ArrivalApprovalRequest pendingArrivalRequest() {
        return ArrivalApprovalRequest.builder()
                .appointment(appointment(APPOINTMENT_ID))
                .requester(member(REQUESTER_ID))
                .type(ArrivalApprovalType.ARRIVAL)
                .requestedAt(REQUESTED_AT)
                .build();
    }

    private ArrivalApprovalRequest pendingCorrectionRequest() {
        return ArrivalApprovalRequest.builder()
                .appointment(appointment(APPOINTMENT_ID))
                .requester(member(REQUESTER_ID))
                .type(ArrivalApprovalType.CORRECTION)
                .requestedAt(REQUESTED_AT)
                .previousArrivedAt(PREVIOUS_ARRIVED_AT)
                .build();
    }

    // ── 요청 생성 ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("ARRIVAL 요청 생성 시 초기 상태는 PENDING이다")
    void arrivalRequestCreatedAsPending() {
        ArrivalApprovalRequest request = pendingArrivalRequest();

        assertThat(request.getStatus()).isEqualTo(ArrivalApprovalStatus.PENDING);
        assertThat(request.getType()).isEqualTo(ArrivalApprovalType.ARRIVAL);
    }

    @Test
    @DisplayName("CORRECTION 요청 생성 시 초기 상태는 PENDING이고 이전 도착 시각이 보존된다")
    void correctionRequestCreatedAsPendingWithPreviousArrivedAt() {
        ArrivalApprovalRequest request = pendingCorrectionRequest();

        assertThat(request.getStatus()).isEqualTo(ArrivalApprovalStatus.PENDING);
        assertThat(request.getType()).isEqualTo(ArrivalApprovalType.CORRECTION);
        assertThat(request.getPreviousArrivedAt()).isEqualTo(PREVIOUS_ARRIVED_AT);
    }

    @Test
    @DisplayName("요청 생성 시 pending_key 가 '{appointmentId}:{requesterId}' 형식으로 설정된다 (type 무관)")
    void pendingKeyIsSetOnCreation() {
        ArrivalApprovalRequest arrivalRequest = pendingArrivalRequest();
        ArrivalApprovalRequest correctionRequest = pendingCorrectionRequest();

        assertThat(arrivalRequest.getPendingKey())
                .isEqualTo(APPOINTMENT_ID + ":" + REQUESTER_ID);
        assertThat(correctionRequest.getPendingKey())
                .isEqualTo(APPOINTMENT_ID + ":" + REQUESTER_ID);
    }

    @Test
    @DisplayName("요청 생성 시 승인자, 처리 시각, proposedArrivedAt 은 null이다")
    void processedFieldsAreNullOnCreation() {
        ArrivalApprovalRequest request = pendingArrivalRequest();

        assertThat(request.getApprover()).isNull();
        assertThat(request.getApprovedAt()).isNull();
        assertThat(request.getRejectedAt()).isNull();
        assertThat(request.getCancelledAt()).isNull();
        assertThat(request.getProposedArrivedAt()).isNull();
    }

    // ── PENDING → APPROVED ───────────────────────────────────────────────────

    @Test
    @DisplayName("PENDING 요청을 승인하면 APPROVED 상태로 전이된다")
    void approveFromPending() {
        ArrivalApprovalRequest request = pendingArrivalRequest();
        Member approver = member(APPROVER_ID);

        request.approve(approver, APPROVED_AT, PROPOSED_ARRIVED_AT);

        assertThat(request.getStatus()).isEqualTo(ArrivalApprovalStatus.APPROVED);
    }

    @Test
    @DisplayName("승인 완료 후 승인자, 승인 시각, 선택된 도착 시각이 저장된다")
    void approvedFieldsAreSavedOnApprove() {
        ArrivalApprovalRequest request = pendingArrivalRequest();
        Member approver = member(APPROVER_ID);

        request.approve(approver, APPROVED_AT, PROPOSED_ARRIVED_AT);

        assertThat(request.getApprover()).isEqualTo(approver);
        assertThat(request.getApprovedAt()).isEqualTo(APPROVED_AT);
        assertThat(request.getProposedArrivedAt()).isEqualTo(PROPOSED_ARRIVED_AT);
    }

    @Test
    @DisplayName("승인 완료 후 pending_key 가 null 로 초기화된다")
    void pendingKeyIsNullAfterApprove() {
        ArrivalApprovalRequest request = pendingArrivalRequest();

        request.approve(member(APPROVER_ID), APPROVED_AT, PROPOSED_ARRIVED_AT);

        assertThat(request.getPendingKey()).isNull();
    }

    // ── PENDING → REJECTED ───────────────────────────────────────────────────

    @Test
    @DisplayName("PENDING 요청을 거절하면 REJECTED 상태로 전이된다")
    void rejectFromPending() {
        ArrivalApprovalRequest request = pendingArrivalRequest();

        request.reject(member(APPROVER_ID), REJECTED_AT);

        assertThat(request.getStatus()).isEqualTo(ArrivalApprovalStatus.REJECTED);
    }

    @Test
    @DisplayName("거절 완료 후 거절한 참여자와 거절 시각이 저장된다")
    void rejectedFieldsAreSavedOnReject() {
        ArrivalApprovalRequest request = pendingArrivalRequest();
        Member approver = member(APPROVER_ID);

        request.reject(approver, REJECTED_AT);

        assertThat(request.getApprover()).isEqualTo(approver);
        assertThat(request.getRejectedAt()).isEqualTo(REJECTED_AT);
    }

    @Test
    @DisplayName("거절 완료 후 pending_key 가 null 로 초기화된다")
    void pendingKeyIsNullAfterReject() {
        ArrivalApprovalRequest request = pendingArrivalRequest();

        request.reject(member(APPROVER_ID), REJECTED_AT);

        assertThat(request.getPendingKey()).isNull();
    }

    // ── PENDING → CANCELLED ──────────────────────────────────────────────────

    @Test
    @DisplayName("PENDING 요청을 취소하면 CANCELLED 상태로 전이된다")
    void cancelFromPending() {
        ArrivalApprovalRequest request = pendingArrivalRequest();

        request.cancel(CANCELLED_AT);

        assertThat(request.getStatus()).isEqualTo(ArrivalApprovalStatus.CANCELLED);
    }

    @Test
    @DisplayName("취소 완료 후 취소 시각이 저장된다")
    void cancelledAtIsSavedOnCancel() {
        ArrivalApprovalRequest request = pendingArrivalRequest();

        request.cancel(CANCELLED_AT);

        assertThat(request.getCancelledAt()).isEqualTo(CANCELLED_AT);
    }

    @Test
    @DisplayName("취소 완료 후 pending_key 가 null 로 초기화된다")
    void pendingKeyIsNullAfterCancel() {
        ArrivalApprovalRequest request = pendingArrivalRequest();

        request.cancel(CANCELLED_AT);

        assertThat(request.getPendingKey()).isNull();
    }

    // ── 이미 완료된 요청의 중복 상태 변경 차단 ────────────────────────────────

    @Test
    @DisplayName("이미 APPROVED 된 요청에 approve() 를 호출하면 ARRIVAL_APPROVAL_NOT_PENDING 예외가 발생한다")
    void approveAgainAfterApproved() {
        ArrivalApprovalRequest request = pendingArrivalRequest();
        request.approve(member(APPROVER_ID), APPROVED_AT, PROPOSED_ARRIVED_AT);

        assertThatThrownBy(() -> request.approve(member(APPROVER_ID), APPROVED_AT, PROPOSED_ARRIVED_AT))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ARRIVAL_APPROVAL_NOT_PENDING);
    }

    @Test
    @DisplayName("이미 REJECTED 된 요청에 reject() 를 호출하면 ARRIVAL_APPROVAL_NOT_PENDING 예외가 발생한다")
    void rejectAgainAfterRejected() {
        ArrivalApprovalRequest request = pendingArrivalRequest();
        request.reject(member(APPROVER_ID), REJECTED_AT);

        assertThatThrownBy(() -> request.reject(member(APPROVER_ID), REJECTED_AT))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ARRIVAL_APPROVAL_NOT_PENDING);
    }

    @Test
    @DisplayName("이미 CANCELLED 된 요청에 cancel() 을 호출하면 ARRIVAL_APPROVAL_NOT_PENDING 예외가 발생한다")
    void cancelAgainAfterCancelled() {
        ArrivalApprovalRequest request = pendingArrivalRequest();
        request.cancel(CANCELLED_AT);

        assertThatThrownBy(() -> request.cancel(CANCELLED_AT))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ARRIVAL_APPROVAL_NOT_PENDING);
    }

    @Test
    @DisplayName("APPROVED 된 요청에 reject() 를 호출하면 ARRIVAL_APPROVAL_NOT_PENDING 예외가 발생한다")
    void rejectAfterApproved() {
        ArrivalApprovalRequest request = pendingArrivalRequest();
        request.approve(member(APPROVER_ID), APPROVED_AT, PROPOSED_ARRIVED_AT);

        assertThatThrownBy(() -> request.reject(member(APPROVER_ID), REJECTED_AT))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ARRIVAL_APPROVAL_NOT_PENDING);
    }

    @Test
    @DisplayName("REJECTED 된 요청에 approve() 를 호출하면 ARRIVAL_APPROVAL_NOT_PENDING 예외가 발생한다")
    void approveAfterRejected() {
        ArrivalApprovalRequest request = pendingArrivalRequest();
        request.reject(member(APPROVER_ID), REJECTED_AT);

        assertThatThrownBy(() -> request.approve(member(APPROVER_ID), APPROVED_AT, PROPOSED_ARRIVED_AT))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ARRIVAL_APPROVAL_NOT_PENDING);
    }

    // ── CORRECTION 타입 이전 도착 시각 보존 ───────────────────────────────────

    @Test
    @DisplayName("CORRECTION 요청 승인 후에도 previousArrivedAt 이 보존된다")
    void previousArrivedAtIsPreservedAfterApprove() {
        ArrivalApprovalRequest request = pendingCorrectionRequest();

        request.approve(member(APPROVER_ID), APPROVED_AT, PROPOSED_ARRIVED_AT);

        assertThat(request.getPreviousArrivedAt()).isEqualTo(PREVIOUS_ARRIVED_AT);
        assertThat(request.getProposedArrivedAt()).isEqualTo(PROPOSED_ARRIVED_AT);
    }

    @Test
    @DisplayName("CORRECTION 요청 거절 후에도 previousArrivedAt 이 보존된다")
    void previousArrivedAtIsPreservedAfterReject() {
        ArrivalApprovalRequest request = pendingCorrectionRequest();

        request.reject(member(APPROVER_ID), REJECTED_AT);

        assertThat(request.getPreviousArrivedAt()).isEqualTo(PREVIOUS_ARRIVED_AT);
    }

    // ── isPending() ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("PENDING 상태일 때 isPending() 은 true를 반환한다")
    void isPendingReturnsTrueWhenPending() {
        ArrivalApprovalRequest request = pendingArrivalRequest();

        assertThat(request.isPending()).isTrue();
    }

    @Test
    @DisplayName("APPROVED 상태일 때 isPending() 은 false를 반환한다")
    void isPendingReturnsFalseWhenApproved() {
        ArrivalApprovalRequest request = pendingArrivalRequest();
        request.approve(member(APPROVER_ID), APPROVED_AT, PROPOSED_ARRIVED_AT);

        assertThat(request.isPending()).isFalse();
    }
}
