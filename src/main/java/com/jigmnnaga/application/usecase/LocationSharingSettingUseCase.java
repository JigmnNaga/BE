package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.dto.request.LocationSharingSettingRequest;
import com.jigmnnaga.application.dto.response.LocationSharingEndedResponse.Reason;
import com.jigmnnaga.application.dto.response.LocationSharingSettingResponse;
import com.jigmnnaga.application.event.LocationSharingEndPublisher;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.domain.service.AppointmentParticipantGetService;
import com.jigmnnaga.domain.service.MemberGetService;
import com.jigmnnaga.global.util.TimeZones;
import java.time.LocalDateTime;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class LocationSharingSettingUseCase {

    private static final Set<Integer> ALLOWED_START_MINUTES = Set.of(10, 30, 60);

    private final MemberGetService memberGetService;
    private final AppointmentParticipantGetService appointmentParticipantGetService;
    private final LocationSharingEndPublisher locationSharingEndPublisher;

    @Transactional(readOnly = true)
    public LocationSharingSettingResponse getSetting(Long memberId) {
        return toResponse(findMember(memberId));
    }

    @Transactional
    public LocationSharingSettingResponse updateSetting(Long memberId, LocationSharingSettingRequest request) {
        if (!ALLOWED_START_MINUTES.contains(request.startMinutesBefore())) {
            throw new BusinessException(ErrorCode.INVALID_LOCATION_SHARING_START_MINUTES);
        }
        Member member = findMember(memberId);
        boolean wasAllowed = member.allowsLocationSharing();
        member.updateLocationSharingSetting(request.enabled(), request.scope(), request.startMinutesBefore());
        if (wasAllowed && !member.allowsLocationSharing()) {
            endOngoingLocationSharing(memberId);
        }
        return toResponse(member);
    }

    /** 이동 중인 약속에서 다른 참여자 지도에 남은 내 마커를 지우도록 공유 종료 이벤트를 보낸다. */
    private void endOngoingLocationSharing(Long memberId) {
        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);
        appointmentParticipantGetService.findAllAcceptedWithAppointmentByMemberId(memberId).stream()
                .filter(participant -> participant.getDepartureStatus() == DepartureStatus.DEPARTED)
                .forEach(participant -> locationSharingEndPublisher.publishAfterCommit(
                        participant.getAppointment().getId(), memberId, Reason.SETTING_DISABLED, now));
    }

    private Member findMember(Long memberId) {
        return memberGetService.findById(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NOT_FOUND));
    }

    private LocationSharingSettingResponse toResponse(Member member) {
        return LocationSharingSettingResponse.builder()
                .enabled(member.isLocationSharingEnabled())
                .scope(member.getLocationSharingScope())
                .startMinutesBefore(member.getLocationSharingStartMinutes())
                .build();
    }
}
