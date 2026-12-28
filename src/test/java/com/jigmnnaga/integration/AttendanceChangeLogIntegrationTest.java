package com.jigmnnaga.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.support.IntegrationTestSupport;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class AttendanceChangeLogIntegrationTest extends IntegrationTestSupport {

    private CreatedAppointment confirmedAppointment(Member host) throws Exception {
        CreatedAppointment appointment = createAppointment(host);
        perform(put(appointmentPath(appointment) + "/confirmation/date-time"), host,
                Map.of("date", daysLater(10).toString(), "time", "15:00")).andExpect(status().isOk());
        perform(put(appointmentPath(appointment) + "/confirmation/location"), host, Map.of(
                "locationId", appointment.locationIds().getFirst(),
                "detailPlace", Map.of("placeName", "강남역 카페거리", "latitude", 37.4979, "longitude", 127.0276)))
                .andExpect(status().isOk());
        finalizeConfirmation(appointment, host);
        return appointment;
    }

    @Test
    @DisplayName("참석 응답 API로 참석 상태가 바뀌면 이전·이후 상태를 로그로 남긴다")
    void attendanceResponseIsLogged(CapturedOutput output) throws Exception {
        Member member = createMember("김지금");
        CreatedAppointment appointment = confirmedAppointment(member);

        perform(put(appointmentPath(appointment) + "/attendance/me"), member,
                Map.of("attendanceStatus", "NOT_ATTENDING")).andExpect(status().isOk());

        assertThat(output.getOut()).contains("참석 응답 memberId=" + member.getId()
                + " appointmentId=" + appointment.id() + " before=PENDING after=NOT_ATTENDING");
    }

    @Test
    @DisplayName("참석 응답 없이 출발해 참석으로 바뀌면 로그로 남기고, 이미 참석이면 남기지 않는다")
    void departureAttendanceChangeIsLogged(CapturedOutput output) throws Exception {
        Member member = createMember("김지금");
        CreatedAppointment noResponse = confirmedAppointment(member);
        CreatedAppointment attending = confirmedAppointment(member);
        perform(put(appointmentPath(attending) + "/attendance/me"), member,
                Map.of("attendanceStatus", "ATTENDING")).andExpect(status().isOk());

        perform(post(appointmentPath(noResponse) + "/travel/departure"), member).andExpect(status().isOk());
        perform(post(appointmentPath(attending) + "/travel/departure"), member).andExpect(status().isOk());

        assertThat(output.getOut())
                .contains("출발로 참석 처리 memberId=" + member.getId()
                        + " appointmentId=" + noResponse.id() + " before=PENDING")
                .doesNotContain("출발로 참석 처리 memberId=" + member.getId()
                        + " appointmentId=" + attending.id() + " ");
    }
}
