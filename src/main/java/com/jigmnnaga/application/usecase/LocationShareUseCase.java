package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.request.LocationUpdateRequest;
import com.jigmnnaga.application.dto.response.LocationBroadcastResponse;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import com.jigmnnaga.global.cache.LocationCache;
import com.jigmnnaga.global.util.TimeZones;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
public class LocationShareUseCase {

    private static final Duration THROTTLE_INTERVAL = Duration.ofSeconds(1);
    /** 이 시간 이상 위치가 끊겼다가 다시 오면 수신 재개로 기록한다 (지하·터널 구간 추적용). */
    private static final Duration RESUME_LOG_GAP = Duration.ofMinutes(1);
    private static final String LOCATION_TOPIC_PREFIX = "/sub/appointments/";
    private static final String LOCATION_TOPIC_SUFFIX = "/location";

    private final AppointmentParticipantGetService appointmentParticipantGetService;
    private final LocationCache locationCache;
    private final EtaCalculateUseCase etaCalculateUseCase;
    private final ArrivalDetectUseCase arrivalDetectUseCase;
    private final SimpMessagingTemplate messagingTemplate;

    @Transactional
    public void updateLocation(Long memberId, Long appointmentId, LocationUpdateRequest request) {
        log.debug("위치 수신: appointmentId={}, memberId={}", appointmentId, memberId);

        AppointmentParticipant me = appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));

        Appointment appointment = me.getAppointment();
        if (appointment.isCanceled()) {
            throw new BusinessException(ErrorCode.APPOINTMENT_CANCELED);
        }
        if (!appointment.isConfirmed()) {
            throw new BusinessException(ErrorCode.TRAVEL_DESTINATION_NOT_CONFIRMED);
        }
        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);
        if (appointment.isLocationSharingEnded(now)) {
            throw new BusinessException(ErrorCode.LOCATION_SHARING_ENDED);
        }
        if (me.getDepartureStatus() != DepartureStatus.DEPARTED) {
            throw new BusinessException(ErrorCode.NOT_DEPARTED);
        }
        if (!me.isLocationSharingEnabled()) {
            throw new BusinessException(ErrorCode.LOCATION_SHARING_STOPPED);
        }
        if (!me.getMember().allowsLocationSharing()) {
            throw new BusinessException(ErrorCode.LOCATION_SHARING_DISABLED_BY_SETTING);
        }

        Optional<LocalDateTime> lastUpdated = locationCache.getLastUpdatedAt(appointmentId, memberId);
        if (lastUpdated.isPresent() && Duration.between(lastUpdated.get(), now).compareTo(THROTTLE_INTERVAL) < 0) {
            throw new BusinessException(ErrorCode.LOCATION_UPDATE_TOO_FREQUENT);
        }
        logReceipt(memberId, appointmentId, lastUpdated, now);

        double latitude = request.latitude().doubleValue();
        double longitude = request.longitude().doubleValue();
        locationCache.put(appointmentId, memberId, latitude, longitude, me.getDepartureStatus(), now);

        // 1. 위치 먼저 브로드캐스트
        messagingTemplate.convertAndSend(LOCATION_TOPIC_PREFIX + appointmentId + LOCATION_TOPIC_SUFFIX,
                new LocationBroadcastResponse(memberId, latitude, longitude, me.getDepartureStatus(), now));
        log.debug("위치 브로드캐스트 완료: appointmentId={}, memberId={}", appointmentId, memberId);

        // 2. 도착 감지 (반경 100m 이내 2회 연속 → ARRIVED로 변경, 커밋 후 /arrival 브로드캐스트)
        boolean arrived = arrivalDetectUseCase.detectAndArrive(me, appointmentId, latitude, longitude, now);
        log.debug("도착 감지 결과: appointmentId={}, memberId={}, arrived={}", appointmentId, memberId, arrived);

        // 3. 도착 전에만 ETA 계산 (쓰로틀 30초, 실패 시 무시)
        if (!arrived) {
            etaCalculateUseCase.calculateAndBroadcast(memberId, appointmentId, latitude, longitude,
                    me.getTravelMode(), appointment, now);
        }
    }

    private void logReceipt(Long memberId, Long appointmentId, Optional<LocalDateTime> lastUpdated, LocalDateTime now) {
        if (lastUpdated.isEmpty()) {
            log.info("위치 수신 시작 memberId={} appointmentId={}", memberId, appointmentId);
            return;
        }
        Duration gap = Duration.between(lastUpdated.get(), now);
        if (gap.compareTo(RESUME_LOG_GAP) >= 0) {
            log.info("위치 수신 재개 memberId={} appointmentId={} gapSeconds={}",
                    memberId, appointmentId, gap.toSeconds());
        }
    }
}
