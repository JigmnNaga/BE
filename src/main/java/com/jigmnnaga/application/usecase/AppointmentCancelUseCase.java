package com.jigmnnaga.application.usecase;

import com.jigmnnaga.application.event.AppointmentEventFactory;
import com.jigmnnaga.application.dto.response.LocationSharingEndedResponse.Reason;
import com.jigmnnaga.application.event.AppointmentEventPublisher;
import com.jigmnnaga.application.event.LocationSharingEndPublisher;
import com.jigmnnaga.application.validator.AppointmentAccessValidator;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.global.util.TimeZones;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class AppointmentCancelUseCase {

    private final AppointmentAccessValidator appointmentAccessValidator;
    private final AppointmentEventPublisher appointmentEventPublisher;
    private final AppointmentEventFactory appointmentEventFactory;
    private final LocationSharingEndPublisher locationSharingEndPublisher;

    @Transactional
    public void cancelAppointment(Long memberId, Long appointmentId) {
        Appointment appointment = appointmentAccessValidator.getHostAppointment(memberId, appointmentId);
        appointmentAccessValidator.validateNotCanceled(appointment);
        appointment.cancel();
        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);
        appointment.endLocationSharing(now).forEach(participant -> locationSharingEndPublisher.publishAfterCommit(
                appointmentId, participant.getMember().getId(), Reason.APPOINTMENT_CANCELED, now));
        appointmentEventPublisher.sendSystemMessage(appointment, appointmentEventFactory.canceledChatMessage());
        appointmentEventPublisher.publishNotification(
                appointmentEventFactory.canceled(appointment, appointment.getAcceptedMemberIdsExcept(memberId)));
    }
}
