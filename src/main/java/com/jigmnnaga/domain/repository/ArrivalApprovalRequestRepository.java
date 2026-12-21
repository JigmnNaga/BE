package com.jigmnnaga.domain.repository;

import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ArrivalApprovalRequestRepository extends JpaRepository<ArrivalApprovalRequest, Long> {

    /**
     * 약속·요청자·타입·상태로 단건 조회.
     * 주로 중복 PENDING 검증 및 재요청 쿨타임 체크에 사용한다.
     */
    Optional<ArrivalApprovalRequest> findByAppointmentIdAndRequesterIdAndTypeAndStatus(
            Long appointmentId, Long requesterId, ArrivalApprovalType type, ArrivalApprovalStatus status);

    /**
     * 약속·요청자·타입 기준 최근 거절 이력 단건 조회 (거절 후 1분 재요청 쿨타임 체크용).
     */
    Optional<ArrivalApprovalRequest> findFirstByAppointmentIdAndRequesterIdAndTypeAndStatusOrderByRejectedAtDesc(
            Long appointmentId, Long requesterId, ArrivalApprovalType type, ArrivalApprovalStatus status);

    /**
     * 약속·상태 기준 전체 조회 (약속별 PENDING 목록 조회 등에 사용).
     */
    List<ArrivalApprovalRequest> findAllByAppointmentIdAndStatus(
            Long appointmentId, ArrivalApprovalStatus status);

    /**
     * 약속·요청자·상태로 단건 조회 (타입 무관).
     * 동일 약속·요청자의 중복 PENDING 검증에 사용한다.
     */
    Optional<ArrivalApprovalRequest> findByAppointmentIdAndRequesterIdAndStatus(
            Long appointmentId, Long requesterId, ArrivalApprovalStatus status);

    /**
     * 약속·상태 기준 요청자·대상 멤버 정보를 함께 조회.
     * 앱 재실행 시 대기 상태 복원 및 화면 표시에 사용한다.
     */
    @Query("SELECT r FROM ArrivalApprovalRequest r JOIN FETCH r.requester LEFT JOIN FETCH r.targetMember "
            + "WHERE r.appointment.id = :appointmentId AND r.status = :status")
    List<ArrivalApprovalRequest> findAllWithRequesterByAppointmentIdAndStatus(
            @Param("appointmentId") Long appointmentId,
            @Param("status") ArrivalApprovalStatus status);

    /**
     * 단건 비관적 쓰기 잠금 조회 (동시 승인·거절 처리 방지용).
     * 승인/거절 처리 UseCase 에서 먼저 이 메서드로 조회한 뒤 상태를 변경한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ArrivalApprovalRequest r WHERE r.id = :id")
    Optional<ArrivalApprovalRequest> findByIdWithLock(@Param("id") Long id);

    /**
     * 단건 상세 조회 — 요청자·대상·승인자 정보를 JOIN FETCH (개별 요청 상태 조회용).
     */
    @Query("SELECT r FROM ArrivalApprovalRequest r "
            + "JOIN FETCH r.requester "
            + "LEFT JOIN FETCH r.targetMember "
            + "LEFT JOIN FETCH r.approver "
            + "WHERE r.id = :id")
    Optional<ArrivalApprovalRequest> findByIdWithDetails(@Param("id") Long id);

    /**
     * 약속·요청자 기준 가장 최근 요청 단건 조회 (상태 무관, 앱 재실행 후 최근 요청 복원용).
     */
    Optional<ArrivalApprovalRequest> findFirstByAppointmentIdAndRequesterIdOrderByRequestedAtDesc(
            Long appointmentId, Long requesterId);
}
