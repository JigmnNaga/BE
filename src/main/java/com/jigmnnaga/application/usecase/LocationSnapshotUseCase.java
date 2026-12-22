package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.response.LocationSnapshotResponse;
import com.jigmnnaga.application.dto.response.LocationSnapshotResponse.MemberLocationResponse;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import com.jigmnnaga.global.cache.EtaCache;
import com.jigmnnaga.global.cache.LatenessCache;
import com.jigmnnaga.global.cache.LocationCache;
import com.jigmnnaga.global.cache.LocationCache.CachedLocation;
import com.jigmnnaga.global.util.TimeZones;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지도 화면에 처음 들어왔을 때 STOMP 갱신을 기다리지 않고 참여자 마커·ETA를 바로 그릴 수 있도록
 * Redis에 저장된 최신 위치와 ETA를 한 번에 내려준다.
 * 오래된 위치도 마지막 위치로 내려주며, 앱은 updatedAt으로 "N분 전 위치"를 표시한다.
 */
@Component
@RequiredArgsConstructor
public class LocationSnapshotUseCase {

    /** 마지막 ETA 갱신 후 2분을 넘기면 낡은 예상 시간을 현재 ETA로 보여주지 않는다. */
    private static final Duration MAX_ETA_AGE = Duration.ofMinutes(2);

    private final AppointmentParticipantGetService appointmentParticipantGetService;
    private final LocationCache locationCache;
    private final EtaCache etaCache;
    private final LatenessCache latenessCache;

    @Transactional(readOnly = true)
    public LocationSnapshotResponse getLocations(Long memberId, Long appointmentId) {
        AppointmentParticipant me = appointmentParticipantGetService
                .findAcceptedByAppointmentIdAndMemberId(appointmentId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_APPOINTMENT_PARTICIPANT));
        Appointment appointment = me.getAppointment();
        if (appointment.isCanceled()) {
            throw new BusinessException(ErrorCode.APPOINTMENT_CANCELED);
        }

        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);
        if (appointment.isLocationSharingEnded(now)) {
            return new LocationSnapshotResponse(List.of());
        }
        List<MemberLocationResponse> members = appointmentParticipantGetService
                .findAllAcceptedWithMemberByAppointmentId(appointmentId).stream()
                .filter(this::isSharingLocation)
                .map(participant -> toResponse(appointmentId, participant.getMember().getId(), now))
                .flatMap(Optional::stream)
                .toList();
        return new LocationSnapshotResponse(members);
    }

    private boolean isSharingLocation(AppointmentParticipant participant) {
        return participant.getDepartureStatus() == DepartureStatus.DEPARTED
                && participant.isLocationSharingEnabled()
                && participant.getMember().allowsLocationSharing();
    }

    private Optional<MemberLocationResponse> toResponse(Long appointmentId, Long memberId, LocalDateTime now) {
        Optional<CachedLocation> location = locationCache.get(appointmentId, memberId);
        if (location.isEmpty()) {
            return Optional.empty();
        }

        MemberLocationResponse.MemberLocationResponseBuilder builder = MemberLocationResponse.builder()
                .memberId(memberId)
                .latitude(location.get().latitude())
                .longitude(location.get().longitude())
                .updatedAt(location.get().updatedAt());
        // 위치 캐시는 2시간 유지하지만 ETA는 실시간 정보다. 갱신이 끊긴 오래된 ETA는 반환하지 않는다.
        // 또한 남은 시간은 마지막 계산 당시의 고정 숫자가 아니라 예상 도착 시각 기준으로 다시 산출한다.
        etaCache.get(appointmentId, memberId)
                .filter(eta -> !eta.calculatedAt().isAfter(now)
                        && Duration.between(eta.calculatedAt(), now).compareTo(MAX_ETA_AGE) <= 0)
                .ifPresent(eta -> {
                    long remainingMillis = Math.max(0L,
                            Duration.between(now, eta.estimatedArrivalTime()).toMillis());
                    int remainingMinutes = (int) Math.min(Integer.MAX_VALUE,
                            (remainingMillis + 59_999L) / 60_000L);
                    builder.estimatedArrivalTime(eta.estimatedArrivalTime())
                            .remainingMinutes(remainingMinutes)
                            .calculatedAt(eta.calculatedAt());
                    latenessCache.get(appointmentId, memberId).ifPresent(lateness -> builder
                            .expectedLatenessMinutes(lateness.expectedLatenessMinutes())
                            .isExpectedLate(lateness.isExpectedLate()));
                });
        return Optional.of(builder.build());
    }
}
