package com.jigmnnaga.integration;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.support.IntegrationTestSupport;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ParticipantIntegrationTest extends IntegrationTestSupport {

    @Test
    @DisplayName("참여자는 나간 뒤 초대 링크로 다시 참여할 수 있다")
    void leaveAndRejoin() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = createAppointment(host);
        accept(appointment, member);

        perform(post(appointmentPath(appointment) + "/leave"), member).andExpect(status().isOk());
        perform(get(appointmentPath(appointment)), member).andExpect(status().isForbidden());

        accept(appointment, member);
        perform(get(appointmentPath(appointment)), member).andExpect(status().isOk());
    }

    @Test
    @DisplayName("참여 수락, 나가기, 내보내기 시 채팅방에 시스템 메시지가 남고, 들어온 사람에게는 입장 메시지가 안 읽음으로 쌓이지 않는다")
    void joinLeaveKickSystemMessages() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        Member kicked = createMember("채원");
        CreatedAppointment appointment = createAppointment(host);
        String messagesPath = appointmentPath(appointment) + "/messages";

        accept(appointment, member);
        perform(get("/api/v1/appointments/me").param("type", "UPCOMING"), member)
                .andExpect(jsonPath("$.data[?(@.appointmentId == " + appointment.id() + ")].unreadMessageCount")
                        .value(0));

        accept(appointment, kicked);
        perform(post(appointmentPath(appointment) + "/participants/" + kicked.getId() + "/kick"), host)
                .andExpect(status().isOk());
        perform(post(appointmentPath(appointment) + "/leave"), member).andExpect(status().isOk());

        // 메시지는 오래된 순으로 내려온다.
        perform(get(messagesPath), host)
                .andExpect(jsonPath("$.data.messages[*].type").value(everyItem(is("SYSTEM"))))
                .andExpect(jsonPath("$.data.messages[*].content").value(contains(
                        "채팅방이 열렸어요",
                        "태희님이 들어왔어요",
                        "채원님이 들어왔어요",
                        "방장이 채원님을 내보냈어요",
                        "태희님이 나갔어요")));
    }

    @Test
    @DisplayName("방장은 새 방장을 지정해야 나갈 수 있고, 혼자 남았으면 나갈 수 없다")
    void hostLeave() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = createAppointment(host);
        String path = appointmentPath(appointment) + "/leave";

        perform(post(path), host, Map.of("newHostMemberId", member.getId())).andExpect(status().isBadRequest());
        accept(appointment, member);
        perform(post(path), host).andExpect(status().isBadRequest());

        perform(post(path), host, Map.of("newHostMemberId", member.getId())).andExpect(status().isOk());
        perform(get(appointmentPath(appointment)), member).andExpect(jsonPath("$.data.myRole").value("HOST"));
    }

    @Test
    @DisplayName("방장은 다른 멤버에게 방장을 위임할 수 있고, 위임 후에는 방장 기능을 쓸 수 없다")
    void delegateHost() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = createAppointment(host);
        accept(appointment, member);

        perform(patch(appointmentPath(appointment) + "/host"), member, Map.of("memberId", host.getId()))
                .andExpect(status().isForbidden());
        perform(patch(appointmentPath(appointment) + "/host"), host, Map.of("memberId", member.getId()))
                .andExpect(status().isOk());

        perform(post(appointmentPath(appointment) + "/participants/" + member.getId() + "/kick"), host)
                .andExpect(status().isForbidden());
        perform(get(appointmentPath(appointment)), member).andExpect(jsonPath("$.data.myRole").value("HOST"));
    }

    @Test
    @DisplayName("방장은 자기 자신이나 참여하지 않은 멤버를 내보낼 수 없다")
    void kickValidation() throws Exception {
        Member host = createMember("태양");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = createAppointment(host);

        perform(post(appointmentPath(appointment) + "/participants/" + host.getId() + "/kick"), host)
                .andExpect(status().isBadRequest());
        perform(post(appointmentPath(appointment) + "/participants/" + outsider.getId() + "/kick"), host)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("약속방 알림 설정을 끄면 상세 조회에 반영된다")
    void notificationSetting() throws Exception {
        Member host = createMember("태양");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = createAppointment(host);
        String path = appointmentPath(appointment) + "/notification-setting";

        perform(get(appointmentPath(appointment)), host).andExpect(jsonPath("$.data.myNotificationEnabled").value(true));
        perform(patch(path), host, Map.of("enabled", false)).andExpect(status().isOk());
        perform(get(appointmentPath(appointment)), host).andExpect(jsonPath("$.data.myNotificationEnabled").value(false));
        perform(patch(path), outsider, Map.of("enabled", false)).andExpect(status().isForbidden());
    }
}
