package com.jigmnnaga.global.client.fcm;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.ApnsConfig;
import com.google.firebase.messaging.MulticastMessage;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FcmClientMessageTest {

    private static final List<String> TOKENS = List.of("token-1", "token-2");

    @Test
    @DisplayName("채팅 푸시는 notification 없이 data에 제목·본문과 기존 키를 담고 Android 우선순위는 HIGH다")
    void chatMessageIsDataOnly() throws Exception {
        MulticastMessage message = FcmClient.buildMessage(TOKENS, "주말 모임", "철수: 어디야?",
                Map.of("type", "CHAT_MESSAGE", "appointmentId", "7", "messageId", "42"));

        assertThat(field(message, "notification")).isNull();
        assertThat(field(message, "data")).isEqualTo(Map.of(
                "type", "CHAT_MESSAGE",
                "appointmentId", "7",
                "messageId", "42",
                "title", "주말 모임",
                "body", "철수: 어디야?"));
        assertThat(field(field(message, "androidConfig"), "priority")).isEqualTo("high");
        Object alert = apsPayload(message).get("alert");
        assertThat(field(alert, "title")).isEqualTo("주말 모임");
        assertThat(field(alert, "body")).isEqualTo("철수: 어디야?");
    }

    @Test
    @DisplayName("채팅 외 약속 푸시는 기존처럼 notification + data로 보낸다")
    void appointmentPushKeepsNotification() throws Exception {
        Map<String, String> data = Map.of("type", "APPOINTMENT_CONFIRMED", "appointmentId", "7");

        MulticastMessage message = FcmClient.buildMessage(TOKENS, "약속 확정", "주말 모임이 확정됐어요", data);

        assertThat(field(message, "notification")).isNotNull();
        assertThat(field(message, "data")).isEqualTo(data);
        assertThat(field(field(message, "androidConfig"), "priority")).isEqualTo("high");
        assertThat(apsPayload(message)).doesNotContainKey("alert");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> apsPayload(MulticastMessage message) throws Exception {
        ApnsConfig apnsConfig = (ApnsConfig) field(message, "apnsConfig");
        Map<String, Object> payload = (Map<String, Object>) field(apnsConfig, "payload");
        Object aps = payload.get("aps");
        return aps instanceof Map ? (Map<String, Object>) aps : (Map<String, Object>) field(aps, "fields");
    }

    private Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
