package com.jigmnnaga.application.dto.response;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.jigmnnaga.application.dto.response.AppointmentDetailResponse.CandidateLocationResponse;
import com.jigmnnaga.application.dto.response.AppointmentDetailResponse.DetailPlaceResponse;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import lombok.Builder;

@Builder
public record AppointmentConfirmResponse(
        Long appointmentId,
        LocalDateTime confirmedAt,
        LocalDate confirmedDate,
        @JsonFormat(pattern = "HH:mm") LocalTime confirmedTime,
        CandidateLocationResponse confirmedLocation,
        DetailPlaceResponse detailPlace
) {
}
