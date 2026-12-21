package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자가 직접 도착 버튼을 눌렀을 때 처리하는 수동 도착 유스케이스.
 *
 * <p><b>비활성화</b>: 수동 도착은 도착 확인 요청 API를 통해 다른 참여자의 승인을 받아야 한다.
 * POST /api/v1/appointments/{appointmentId}/arrival-approvals (type=ARRIVAL) 사용.</p>
 * <p>GPS 자동 도착(ArrivalDetectUseCase)은 계속 동작한다.</p>
 */
@Component
@RequiredArgsConstructor
public class ManualArrivalUseCase {

    private final AppointmentParticipantGetService appointmentParticipantGetService;

    @Transactional
    public void arrive(Long memberId, Long appointmentId) {
        // 참여자 여부는 먼저 검증 (비참여자에게 403 반환)
        appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        // 즉시 도착 처리는 비활성화됨 — 도착 확인 요청 API를 사용해야 합니다
        throw new BusinessException(ErrorCode.MANUAL_ARRIVAL_DISABLED);
    }
}
