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
 */
@Component
@RequiredArgsConstructor
public class LocationSnapshotUseCase {

    /** 이 시간보다 오래된 위치는 현재 위치로 보기 어려워 내려주지 않는다. */
    static final Duration STALE_AFTER = Duration.ofMinutes(10);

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
        Optional<CachedLocation> location = locationCache.get(appointmentId, memberId)
                .filter(cached -> cached.updatedAt().isAfter(now.minus(STALE_AFTER)));
        if (location.isEmpty()) {
            return Optional.empty();
        }

        MemberLocationResponse.MemberLocationResponseBuilder builder = MemberLocationResponse.builder()
                .memberId(memberId)
                .latitude(location.get().latitude())
                .longitude(location.get().longitude())
                .updatedAt(location.get().updatedAt());
        etaCache.get(appointmentId, memberId).ifPresent(eta -> builder
                .estimatedArrivalTime(eta.estimatedArrivalTime())
                .remainingMinutes(eta.remainingMinutes())
                .calculatedAt(eta.calculatedAt()));
        latenessCache.get(appointmentId, memberId).ifPresent(lateness -> builder
                .expectedLatenessMinutes(lateness.expectedLatenessMinutes())
                .isExpectedLate(lateness.isExpectedLate()));
        return Optional.of(builder.build());
    }
}
