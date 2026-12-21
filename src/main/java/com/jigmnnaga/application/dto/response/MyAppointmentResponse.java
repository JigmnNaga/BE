package com.jigmnnaga.application.dto.response;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.jigmnnaga.domain.entity.ProfileColor;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import lombok.Builder;

@Builder
public record MyAppointmentResponse(
        Long appointmentId,
        String title,
        boolean canceled,
        boolean confirmed,
        @Schema(description = "약속 시각이 지났지만 아직 도착하지 않은 참석자가 있어 진행 중인 약속 (다가오는 약속에 남아 있음)")
        boolean inProgress,
        LocalDate confirmedDate,
        @JsonFormat(pattern = "HH:mm") LocalTime confirmedTime,
        String confirmedLocationName,
        String detailPlaceName,
        LocalDate candidateStartDate,
        LocalDate candidateEndDate,
        int memberCount,
        List<MemberProfileResponse> participants,
        int unreadMessageCount
) {

    @Builder
    public record MemberProfileResponse(
            Long memberId,
            String nickname,
            String profileImageUrl,
            ProfileColor profileColor
    ) {
    }
}
