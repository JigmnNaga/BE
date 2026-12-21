package com.jigmnnaga.domain.service;

import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.repository.ArrivalApprovalRequestRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ArrivalApprovalRequestGetService {

    private final ArrivalApprovalRequestRepository arrivalApprovalRequestRepository;

    public Optional<ArrivalApprovalRequest> findById(Long id) {
        return arrivalApprovalRequestRepository.findById(id);
    }

    /** 동시 승인·거절 처리 방지용 비관적 쓰기 잠금 조회 */
    public Optional<ArrivalApprovalRequest> findByIdWithLock(Long id) {
        return arrivalApprovalRequestRepository.findByIdWithLock(id);
    }

    /** 약속·요청자·타입 기준 PENDING 요청 조회 (중복 요청 검증용) */
    public Optional<ArrivalApprovalRequest> findPendingByAppointmentIdAndRequesterIdAndType(
            Long appointmentId, Long requesterId, ArrivalApprovalType type) {
        return arrivalApprovalRequestRepository.findByAppointmentIdAndRequesterIdAndTypeAndStatus(
                appointmentId, requesterId, type, ArrivalApprovalStatus.PENDING);
    }

    /** 약속·요청자 기준 PENDING 요청 조회 (타입 무관, 중복 요청 검증용) */
    public Optional<ArrivalApprovalRequest> findPendingByAppointmentIdAndRequesterId(
            Long appointmentId, Long requesterId) {
        return arrivalApprovalRequestRepository.findByAppointmentIdAndRequesterIdAndStatus(
                appointmentId, requesterId, ArrivalApprovalStatus.PENDING);
    }

    /** 약속·요청자·타입 기준 최근 거절 이력 조회 (거절 후 쿨타임 체크용) */
    public Optional<ArrivalApprovalRequest> findLatestRejectedByAppointmentIdAndRequesterIdAndType(
            Long appointmentId, Long requesterId, ArrivalApprovalType type) {
        return arrivalApprovalRequestRepository
                .findFirstByAppointmentIdAndRequesterIdAndTypeAndStatusOrderByRejectedAtDesc(
                        appointmentId, requesterId, type, ArrivalApprovalStatus.REJECTED);
    }

    /** 약속별 PENDING 요청 전체 조회 (승인 가능 참여자 소멸 시 자동 취소 대상 조회용) */
    public List<ArrivalApprovalRequest> findAllPendingByAppointmentId(Long appointmentId) {
        return arrivalApprovalRequestRepository.findAllByAppointmentIdAndStatus(
                appointmentId, ArrivalApprovalStatus.PENDING);
    }

    /** 약속별 PENDING 요청 목록 조회 (요청자 정보 포함, 화면 표시 및 앱 재실행 복원용) */
    public List<ArrivalApprovalRequest> findAllPendingWithRequesterByAppointmentId(Long appointmentId) {
        return arrivalApprovalRequestRepository.findAllWithRequesterByAppointmentIdAndStatus(
                appointmentId, ArrivalApprovalStatus.PENDING);
    }

    /** 단건 상세 조회 — 요청자·대상·승인자 JOIN FETCH (개별 요청 상태 조회용) */
    public Optional<ArrivalApprovalRequest> findByIdWithDetails(Long id) {
        return arrivalApprovalRequestRepository.findByIdWithDetails(id);
    }

    /** 약속·요청자 기준 가장 최근 요청 조회 (상태 무관, 앱 재실행 후 최근 요청 복원용) */
    public Optional<ArrivalApprovalRequest> findLatestByAppointmentIdAndRequesterId(
            Long appointmentId, Long requesterId) {
        return arrivalApprovalRequestRepository
                .findFirstByAppointmentIdAndRequesterIdOrderByRequestedAtDesc(appointmentId, requesterId);
    }
}
