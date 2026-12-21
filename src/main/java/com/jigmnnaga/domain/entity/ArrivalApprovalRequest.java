package com.jigmnnaga.domain.entity;

import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 도착 확인 승인 요청 Entity.
 *
 * <p>ARRIVAL: DEPARTED → ARRIVED 전이를 위한 최초 수동 도착 승인 요청</p>
 * <p>CORRECTION: 이미 ARRIVED 상태인 참여자의 arrivedAt 보정 요청.
 * requester 와 targetMember 는 동일하거나 다를 수 있다.</p>
 *
 * <p>상태 전이: PENDING → APPROVED / REJECTED / CANCELLED</p>
 *
 * <p>pending_key: PENDING 상태일 때만 '{appointmentId}:{requesterId}' 값을 가지며,
 * 완료 시 null 로 초기화된다. UNIQUE 인덱스로 동일 약속·요청자의 중복 PENDING 요청을 방지한다.</p>
 */
@Getter
@Entity
@Table(name = "arrival_approval_request")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ArrivalApprovalRequest extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "appointment_id", nullable = false)
    private Appointment appointment;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requester_id", nullable = false)
    private Member requester;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_member_id")
    private Member targetMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "approver_id")
    private Member approver;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private ArrivalApprovalType type;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private ArrivalApprovalStatus status;

    @Column(nullable = false)
    private LocalDateTime requestedAt;

    private LocalDateTime approvedAt;

    private LocalDateTime rejectedAt;

    private LocalDateTime cancelledAt;

    /** 승인자가 선택한 최종 도착 시각. 승인 완료 후 AppointmentParticipant.arrivedAt 에 반영된다. */
    private LocalDateTime proposedArrivedAt;

    /** 수정 이전 도착 시각. CORRECTION 타입에서만 사용하며, 이력 보관 목적이다. */
    private LocalDateTime previousArrivedAt;

    /**
     * 중복 PENDING 방지용 보조 컬럼.
     * PENDING 상태일 때: '{appointmentId}:{requesterId}'
     * 완료(APPROVED/REJECTED/CANCELLED) 시: null
     */
    @Column(name = "pending_key", length = 100, unique = true)
    private String pendingKey;

    @Builder
    private ArrivalApprovalRequest(Appointment appointment, Member requester,
                                   Member targetMember, ArrivalApprovalType type,
                                   LocalDateTime requestedAt, LocalDateTime previousArrivedAt,
                                   LocalDateTime proposedArrivedAt) {
        this.appointment = appointment;
        this.requester = requester;
        this.targetMember = targetMember;
        this.type = type;
        this.requestedAt = requestedAt;
        this.previousArrivedAt = previousArrivedAt;
        this.proposedArrivedAt = proposedArrivedAt;
        this.status = ArrivalApprovalStatus.PENDING;
        this.pendingKey = buildPendingKey(appointment.getId(), requester.getId());
    }

    /**
     * 승인 처리.
     *
     * @param approver          승인한 참여자
     * @param approvedAt        승인 시각
     * @param proposedArrivedAt 승인자가 선택한 실제 도착 시각
     * @throws BusinessException ARRIVAL_APPROVAL_NOT_PENDING - 이미 처리된 요청인 경우
     */
    public void approve(Member approver, LocalDateTime approvedAt, LocalDateTime proposedArrivedAt) {
        validatePending();
        this.approver = approver;
        this.approvedAt = approvedAt;
        this.proposedArrivedAt = proposedArrivedAt;
        this.status = ArrivalApprovalStatus.APPROVED;
        this.pendingKey = null;
    }

    /**
     * 거절 처리.
     *
     * @param approver   거절한 참여자
     * @param rejectedAt 거절 시각
     * @throws BusinessException ARRIVAL_APPROVAL_NOT_PENDING - 이미 처리된 요청인 경우
     */
    public void reject(Member approver, LocalDateTime rejectedAt) {
        validatePending();
        this.approver = approver;
        this.rejectedAt = rejectedAt;
        this.status = ArrivalApprovalStatus.REJECTED;
        this.pendingKey = null;
    }

    /**
     * 취소 처리 (요청자 직접 취소 또는 승인 가능 참여자 소멸로 인한 자동 취소).
     *
     * @param cancelledAt 취소 시각
     * @throws BusinessException ARRIVAL_APPROVAL_NOT_PENDING - 이미 처리된 요청인 경우
     */
    public void cancel(LocalDateTime cancelledAt) {
        validatePending();
        this.cancelledAt = cancelledAt;
        this.status = ArrivalApprovalStatus.CANCELLED;
        this.pendingKey = null;
    }

    /**
     * GPS 자동 도착 후 수동 승인 시, 승인 직전 GPS 도착 시각을 이력으로 보관합니다.
     *
     * <p>ARRIVAL 타입 승인 요청 생성 당시 requester 는 DEPARTED 상태이므로 previousArrivedAt 이 null 입니다.
     * GPS 가 먼저 도착 처리한 경우 approve() 호출 전에 이 메서드로 GPS 시각을 기록해 두어야
     * 보정 이전 이력을 보관할 수 있습니다.</p>
     */
    public void recordGpsArrivedAt(LocalDateTime gpsArrivedAt) {
        if (this.previousArrivedAt == null) {
            this.previousArrivedAt = gpsArrivedAt;
        }
    }

    public boolean isPending() {
        return status == ArrivalApprovalStatus.PENDING;
    }

    private void validatePending() {
        if (status != ArrivalApprovalStatus.PENDING) {
            throw new BusinessException(ErrorCode.ARRIVAL_APPROVAL_NOT_PENDING);
        }
    }

    private static String buildPendingKey(Long appointmentId, Long requesterId) {
        return appointmentId + ":" + requesterId;
    }
}
