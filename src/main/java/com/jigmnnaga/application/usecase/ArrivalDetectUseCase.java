package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.response.ArrivalBroadcastResponse;
import com.jigmnnaga.application.dto.response.LocationSharingEndedResponse.Reason;
import com.jigmnnaga.application.event.AppointmentEventFactory;
import com.jigmnnaga.application.event.AppointmentEventPublisher;
import com.jigmnnaga.application.event.LocationSharingEndPublisher;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import com.jigmnnaga.global.cache.ArrivalProximityCache;
import com.jigmnnaga.global.util.GeoUtils;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * GPS 위치 기반 자동 도착 감지 유스케이스.
 *
 * <p>조건: DEPARTED 상태이며 ACCEPTED인 참여자, 반경 100m 이내 2회 연속 관측</p>
 * <p>중복 방지: Redis SETNX (5s TTL) + 트랜잭션 롤백 시 클레임 해제</p>
 * <p>브로드캐스트: 트랜잭션 커밋 후 afterCommit()에서 WebSocket 전송</p>
 *
 * <p><b>동시성 제어</b>: Redis SETNX 클레임 이후 participant 에 PESSIMISTIC_WRITE 잠금을 획득한 뒤
 * 최신 상태를 재확인한다. 수동 승인(ApproveArrivalApprovalUseCase)이 먼저 커밋하여
 * participant 가 이미 ARRIVED 상태라면 GPS 도착 처리를 생략해 arrivedAt 덮어쓰기를 방지한다.</p>
 *
 * <p><b>잠금 순서</b>: GPS 경로는 appointment_participant 만 잠근다.
 * 수동 승인 경로는 arrival_approval_request → appointment_participant 순서로 잠근다.
 * 두 경로가 공통으로 보유하는 잠금이 appointment_participant 하나뿐이므로
 * 순환 의존이 없어 데드락 위험이 없다.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ArrivalDetectUseCase {

    static final double ARRIVAL_RADIUS_METERS = 100.0;
    static final int REQUIRED_CONSECUTIVE_COUNT = 2;

    private static final String ARRIVAL_TOPIC_PREFIX = "/sub/appointments/";
    private static final String ARRIVAL_TOPIC_SUFFIX = "/arrival";

    private final ArrivalProximityCache arrivalProximityCache;
    private final AppointmentParticipantGetService appointmentParticipantGetService;
    private final SimpMessagingTemplate messagingTemplate;
    private final LocationSharingEndPublisher locationSharingEndPublisher;
    private final AppointmentEventPublisher appointmentEventPublisher;
    private final AppointmentEventFactory appointmentEventFactory;

    /**
     * 현재 위치를 기준으로 도착 여부를 감지합니다.
     *
     * <p>반경 내: 연속 카운트 증가 → 2회 이상이면 arrive() 호출 (호출자의 @Transactional 내에서 실행)</p>
     * <p>반경 외: 연속 카운트 초기화</p>
     *
     * @return true: 도착 처리됨, false: 아직 미도착
     */
    public boolean detectAndArrive(AppointmentParticipant participant, Long appointmentId,
                                   double currentLat, double currentLon, LocalDateTime now) {
        // ARRIVED 상태이면 감지 불필요
        if (participant.getDepartureStatus() == DepartureStatus.ARRIVED) {
            return true;
        }

        double destLat = participant.getAppointment().getDestinationLatitude();
        double destLon = participant.getAppointment().getDestinationLongitude();
        double distance = GeoUtils.distanceMeters(currentLat, currentLon, destLat, destLon);

        Long memberId = participant.getMember().getId();

        if (distance > ARRIVAL_RADIUS_METERS) {
            log.debug("반경 외 — 카운트 초기화. appointmentId={}, memberId={}", appointmentId, memberId);
            boolean reset = arrivalProximityCache.resetCount(appointmentId, memberId);
            if (!reset) {
                log.warn("반경 외 카운트 초기화 실패 — 오탐 방지 플래그를 설정했습니다. appointmentId={}, memberId={}",
                        appointmentId, memberId);
            }
            return false;
        }

        long count = arrivalProximityCache.incrementCount(appointmentId, memberId);
        log.debug("반경 내 관측. appointmentId={}, memberId={}, count={}", appointmentId, memberId, count);
        if (count < REQUIRED_CONSECUTIVE_COUNT) {
            return false;
        }

        // 중복 도착 처리 방지 (원자적 SETNX)
        if (!arrivalProximityCache.tryClaimArrival(appointmentId, memberId)) {
            log.debug("도착 처리 중복 — 이미 클레임됨. appointmentId={}, memberId={}", appointmentId, memberId);
            return false;
        }

        try {
            // SETNX 클레임 후 participant 에 PESSIMISTIC_WRITE 잠금을 걸어 최신 상태를 재확인한다.
            // 수동 승인이 이미 커밋해 ARRIVED 상태라면 GPS 처리를 생략해 arrivedAt 덮어쓰기를 방지한다.
            // JPA L1 캐시 동일성 보장(식별자 기반)에 의해 locked == participant이고,
            // 잠금 쿼리 실행 시 Hibernate 가 DB 의 최신 커밋 값으로 엔티티 상태를 갱신한다.
            AppointmentParticipant locked = appointmentParticipantGetService
                    .findAcceptedByAppointmentIdAndMemberIdWithLock(appointmentId, memberId)
                    .orElse(null);
            if (locked == null) {
                arrivalProximityCache.releaseClaim(appointmentId, memberId);
                return false;
            }
            if (locked.getDepartureStatus() == DepartureStatus.ARRIVED) {
                // 수동 승인이 먼저 완료됨 — GPS 처리를 생략해 arrivedAt 덮어쓰기를 방지한다.
                log.debug("수동 승인 선점 — GPS 도착 처리 생략. appointmentId={}, memberId={}",
                        appointmentId, memberId);
                arrivalProximityCache.releaseClaim(appointmentId, memberId);
                return true;
            }

            locked.arrive(now); // JPA dirty checking → @Transactional 커밋 시 자동 반영
            log.info("GPS 자동 도착 처리 완료. appointmentId={}, memberId={}", appointmentId, memberId);
            arrivalProximityCache.resetCount(appointmentId, memberId);
            locationSharingEndPublisher.publishAfterCommit(appointmentId, memberId, Reason.ARRIVED, now);

            // 도착 알림: 트랜잭션 커밋 이후 처리되도록 호출자의 @Transactional 내에서 이벤트 발행
            Appointment appointment = participant.getAppointment();
            String nickname = participant.getMember().getNickname();
            List<Long> recipientIds = appointment.getAcceptedAttendingMemberIdsExcept(memberId);
            appointmentEventPublisher.publishNotification(
                    appointmentEventFactory.arrived(appointment, nickname, recipientIds));

            // 커밋 성공 후 브로드캐스트 (롤백 시 실행되지 않음)
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    messagingTemplate.convertAndSend(
                            ARRIVAL_TOPIC_PREFIX + appointmentId + ARRIVAL_TOPIC_SUFFIX,
                            new ArrivalBroadcastResponse(memberId, now));
                }

                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) {
                        arrivalProximityCache.releaseClaim(appointmentId, memberId);
                    }
                }
            });
            return true;
        } catch (Exception e) {
            arrivalProximityCache.releaseClaim(appointmentId, memberId);
            throw e;
        }
    }
}
