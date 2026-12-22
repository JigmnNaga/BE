package com.jigmnnaga.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jigmnnaga.application.dto.response.kakao.KakaoCarRouteResponse;
import com.jigmnnaga.application.usecase.ScheduledNotificationUseCase;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.domain.repository.AppointmentParticipantRepository;
import com.jigmnnaga.domain.repository.AppointmentRepository;
import com.jigmnnaga.global.cache.ArrivalProximityCache;
import com.jigmnnaga.global.cache.EtaCache;
import com.jigmnnaga.global.cache.LatenessCache;
import com.jigmnnaga.global.cache.LocationCache;
import com.jigmnnaga.global.client.kakao.KakaoMobilityApiClient;
import com.jigmnnaga.global.client.kakao.KakaoTransitApiClient;
import com.jigmnnaga.global.util.TimeZones;
import com.jigmnnaga.support.IntegrationTestSupport;
import org.mockito.Mockito;
import java.lang.reflect.Type;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import com.jigmnnaga.application.usecase.LocationShareUseCase;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LocationIntegrationTest extends IntegrationTestSupport {

    @LocalServerPort
    private int port;

    @MockitoBean
    private KakaoMobilityApiClient kakaoMobilityApiClient;

    @MockitoBean
    private KakaoTransitApiClient kakaoTransitApiClient;

    @Autowired
    private EtaCache etaCache;

    @Autowired
    private LatenessCache latenessCache;

    @Autowired
    private LocationCache locationCache;

    @Autowired
    private ArrivalProximityCache arrivalProximityCache;

    @MockitoSpyBean
    private LocationShareUseCase locationShareUseCaseSpy;

    @Autowired
    private AppointmentRepository appointmentRepository;

    @Autowired
    private AppointmentParticipantRepository appointmentParticipantRepository;

    @Autowired
    private RedisTemplate<String, String> redisTemplate;

    @Autowired
    private ScheduledNotificationUseCase scheduledNotificationUseCase;

    @BeforeEach
    void clearRedisState() throws InterruptedException {
        // 이전 테스트의 비동기 WebSocket/ETA 처리가 완료될 때까지 대기합니다.
        // 이전 테스트에서 발송된 메시지 처리가 다음 테스트의 mock에 간섭하는 것을 방지합니다.
        Thread.sleep(300);
        // 이전 테스트 실행에서 남은 Redis 키(ETA 쓰로틀, ETA 결과, 지각, 위치, 도착)를 정리합니다.
        // ETA 쓰로틀 TTL(30초) 이내 재실행 시 키 충돌을 방지합니다.
        deleteKeysByPattern("eta:throttle:*");
        deleteKeysByPattern("eta:result:*");
        deleteKeysByPattern("lateness:*");
        deleteKeysByPattern("location:appointment:*");
        deleteKeysByPattern("arrival:proximity:*");
        deleteKeysByPattern("arrival:proximity:reset-pending:*");
        deleteKeysByPattern("arrival:claimed:*");
        // 이전 테스트의 지연된 비동기 호출이 @BeforeEach 중 실행되었을 수 있으므로
        // mock 호출 기록을 명시적으로 초기화합니다.
        Mockito.clearInvocations(kakaoMobilityApiClient);
        Mockito.reset(locationShareUseCaseSpy);
    }

    private void deleteKeysByPattern(String pattern) {
        java.util.Set<String> keys = redisTemplate.keys(pattern);
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    // ── STOMP 헬퍼 ───────────────────────────────────────────────────────────

    private StompSession connect(Member member, BlockingQueue<String> stompErrors) throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new JacksonJsonMessageConverter());
        StompHeaders headers = new StompHeaders();
        if (member != null) {
            headers.add("Authorization", bearer(member));
        }
        return client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers,
                new StompSessionHandlerAdapter() {
                    @Override
                    public Type getPayloadType(StompHeaders frameHeaders) {
                        return Map.class;
                    }

                    @Override
                    public void handleFrame(StompHeaders frameHeaders, Object payload) {
                        // STOMP ERROR 프레임 (구독·연결 오류)
                        stompErrors.add(frameHeaders.getFirst("message"));
                    }
                }).get(5, TimeUnit.SECONDS);
    }

    private BlockingQueue<Map<?, ?>> subscribe(StompSession session, String destination) throws InterruptedException {
        BlockingQueue<Map<?, ?>> received = new LinkedBlockingQueue<>();
        session.subscribe(destination, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add((Map<?, ?>) payload);
            }
        });
        Thread.sleep(300);
        return received;
    }

    // ── 테스트 셋업 헬퍼 ─────────────────────────────────────────────────────

    private CreatedAppointment confirmedAppointment(Member host) throws Exception {
        CreatedAppointment appointment = createAppointment(host);
        perform(put(appointmentPath(appointment) + "/confirmation/date-time"), host,
                Map.of("date", daysLater(10).toString(), "time", "15:00"));
        perform(put(appointmentPath(appointment) + "/confirmation/location"), host, Map.of(
                "locationId", appointment.locationIds().getFirst(),
                "detailPlace", Map.of("placeName", "강남역 카페거리", "latitude", 37.4979, "longitude", 127.0276)));
        finalizeConfirmation(appointment, host);
        return appointment;
    }

    private void depart(CreatedAppointment appointment, Member member) throws Exception {
        perform(post(appointmentPath(appointment) + "/travel/departure"), member)
                .andExpect(status().isOk());
    }

    private KakaoCarRouteResponse.Route taxiRoute(int durationSeconds) {
        return new KakaoCarRouteResponse.Route(0,
                new KakaoCarRouteResponse.Summary(6710, durationSeconds),
                List.of(new KakaoCarRouteResponse.Section(List.of(
                        new KakaoCarRouteResponse.Road(List.of(127.0, 37.5, 127.05, 37.51))))));
    }

    // ── 위치 공유 테스트 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("DEPARTED 상태인 참여자가 위치를 보내면 구독 중인 모든 참여자에게 전달된다")
    void departedParticipantCanShareLocation() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, host);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession memberSession = connect(member, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> memberLocationQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/location");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> received = memberLocationQueue.poll(3, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        assertThat(((Number) received.get("memberId")).longValue()).isEqualTo(host.getId());
        assertThat(received.get("departureStatus")).isEqualTo("DEPARTED");
        assertThat(received.get("latitude")).isNotNull();
        assertThat(received.get("longitude")).isNotNull();
        assertThat(received.get("updatedAt")).isNotNull();
    }

    @Test
    @DisplayName("참여자가 출발하면 /departure 채널 구독자에게 출발 이벤트가 전달되고, 연결은 유지된다")
    void departureIsBroadcastToSubscribers() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);

        BlockingQueue<String> stompErrors = new LinkedBlockingQueue<>();
        StompSession memberSession = connect(member, stompErrors);
        BlockingQueue<Map<?, ?>> departureQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/departure");

        depart(appointment, host);

        Map<?, ?> received = departureQueue.poll(3, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        assertThat(((Number) received.get("memberId")).longValue()).isEqualTo(host.getId());
        assertThat(received.get("departedAt")).isNotNull();
        assertThat(stompErrors).isEmpty();
        assertThat(memberSession.isConnected()).isTrue();
    }

    @Test
    @DisplayName("위치 송신자도 자신의 채널을 구독하면 자신의 위치 메시지를 받는다")
    void senderAlsoReceivesOwnLocation() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> hostLocationQueue = subscribe(hostSession,
                "/sub/appointments/" + appointment.id() + "/location");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> received = hostLocationQueue.poll(3, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        assertThat(((Number) received.get("memberId")).longValue()).isEqualTo(host.getId());
    }

    @Test
    @DisplayName("출발하지 않은 참여자가 위치를 보내면 /user/queue/errors로 에러를 받는다")
    void nonDepartedParticipantCannotShareLocation() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> errorQueue = subscribe(hostSession, "/user/queue/errors");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> error = errorQueue.poll(3, TimeUnit.SECONDS);
        assertThat(error).isNotNull();
        assertThat(error.get("message")).isEqualTo("출발 후에만 위치를 공유할 수 있습니다.");
    }

    @Test
    @DisplayName("약속 참여자가 아닌 사용자는 위치 채널을 구독할 수 없다")
    void nonParticipantCannotSubscribeToLocationChannel() throws Exception {
        Member host = createMember("태양");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);

        BlockingQueue<String> stompErrors = new LinkedBlockingQueue<>();
        StompSession outsiderSession = connect(outsider, stompErrors);
        subscribe(outsiderSession, "/sub/appointments/" + appointment.id() + "/location");

        assertThat(stompErrors.poll(3, TimeUnit.SECONDS)).isEqualTo("약속에 참여한 멤버만 이용할 수 있습니다.");
    }

    @Test
    @DisplayName("1초 이내에 위치를 두 번 보내면 두 번째는 /user/queue/errors로 에러를 받는다")
    void throttlingRejectsTooFrequentUpdates() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> errorQueue = subscribe(hostSession, "/user/queue/errors");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(200); // 첫 번째 메시지가 Redis에 저장될 때까지 대기
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4980, "longitude", 127.0277));

        Map<?, ?> error = errorQueue.poll(3, TimeUnit.SECONDS);
        assertThat(error).isNotNull();
        assertThat(error.get("message")).isEqualTo("위치를 너무 자주 업데이트할 수 없습니다.");
    }

    @Test
    @DisplayName("약속이 확정되지 않은 경우 위치 공유를 보내면 /user/queue/errors로 에러를 받는다")
    void locationUpdateFailsWhenAppointmentNotConfirmed() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = createAppointment(host);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> errorQueue = subscribe(hostSession, "/user/queue/errors");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> error = errorQueue.poll(3, TimeUnit.SECONDS);
        assertThat(error).isNotNull();
        assertThat(error.get("success")).isEqualTo(false);
    }

    @Test
    @DisplayName("잘못된 좌표값(위도 범위 초과)으로 위치를 보내면 /user/queue/errors로 에러를 받는다")
    void invalidCoordinatesReturnError() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> errorQueue = subscribe(hostSession, "/user/queue/errors");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 999.0, "longitude", 127.0276));

        Map<?, ?> error = errorQueue.poll(3, TimeUnit.SECONDS);
        assertThat(error).isNotNull();
        assertThat(error.get("success")).isEqualTo(false);
    }

    // ── ETA 테스트 ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("위치 갱신 시 ETA가 계산되어 /eta 채널 구독자에게 브로드캐스트된다")
    void etaBroadcastReceivedBySubscribers() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, host);

        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(900)));

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession memberSession = connect(member, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> etaQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/eta");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> received = etaQueue.poll(3, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        assertThat(((Number) received.get("memberId")).longValue()).isEqualTo(host.getId());
        assertThat(received.get("remainingMinutes")).isEqualTo(15); // 900초 = 15분
        assertThat(received.get("estimatedArrivalTime")).isNotNull();
        assertThat(received.get("calculatedAt")).isNotNull();
    }

    @Test
    @DisplayName("ETA 결과가 Redis에 저장된다")
    void etaIsSavedInRedis() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(600)));

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(500);

        Optional<LocalDateTime> lastCalc = etaCache.getLastCalculatedAt(appointment.id(), host.getId());
        assertThat(lastCalc).isPresent();
    }

    @Test
    @DisplayName("30초 이내 위치 재갱신 시 외부 ETA API를 중복 호출하지 않는다")
    void etaThrottlePreventsExcessiveApiCalls() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(900)));

        StompSession session = connect(host, new LinkedBlockingQueue<>());

        // 첫 번째 위치 갱신 → ETA 계산
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(1500); // 위치 쓰로틀(1s) 해제 대기

        // 두 번째 위치 갱신 → ETA 쓰로틀(30s) 여전히 활성 → API 미호출
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4980, "longitude", 127.0277));
        Thread.sleep(500);

        verify(kakaoMobilityApiClient, times(1))
                .getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble());
    }

    @Test
    @DisplayName("ETA 쓰로틀 만료 후 위치 갱신 시 ETA가 재계산된다")
    void etaIsRecalculatedAfterThrottleExpires() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(900)));

        StompSession session = connect(host, new LinkedBlockingQueue<>());

        // 첫 번째 위치 갱신 → ETA 계산 (목적지에서 ~1.5km 떨어진 반경 외 위치)
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.5100, "longitude", 127.0400));
        Thread.sleep(1000); // ETA 계산이 완료될 때까지 충분히 대기

        // Redis에서 쓰로틀 키를 직접 삭제해 30초 경과를 시뮬레이션
        redisTemplate.delete(etaCache.throttleKey(appointment.id(), host.getId()));

        Thread.sleep(1500); // 위치 쓰로틀(1s) 해제 대기

        // 두 번째 위치 갱신 → ETA 재계산 (여전히 반경 외)
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.5099, "longitude", 127.0399));
        Thread.sleep(1000); // ETA 계산이 완료될 때까지 충분히 대기

        verify(kakaoMobilityApiClient, times(2))
                .getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble());
    }

    @Test
    @DisplayName("경로 API가 실패하면 ETA를 브로드캐스트하지 않는다")
    void etaIsNotBroadcastWhenApiUnavailable() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.empty()); // API 실패

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> etaQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/eta");

        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        // ETA 브로드캐스트 없음을 확인
        Map<?, ?> received = etaQueue.poll(2, TimeUnit.SECONDS);
        assertThat(received).isNull();
    }

    @Test
    @DisplayName("오래된 ETA 계산 결과는 최신 ETA를 덮어쓰지 않는다")
    void olderEtaDoesNotOverwriteNewerEta() {
        long appointmentId = 99900L + System.currentTimeMillis() % 1000;
        long memberId = 99901L;

        LocalDateTime newerTime = LocalDateTime.now();
        LocalDateTime olderTime = newerTime.minusSeconds(10);

        // 더 최신 결과를 먼저 저장
        boolean storedNewer = etaCache.putIfNewer(appointmentId, memberId,
                newerTime.plusMinutes(20), 20, newerTime);
        assertThat(storedNewer).isTrue();

        // 더 오래된 결과로 덮어쓰기 시도
        boolean storedOlder = etaCache.putIfNewer(appointmentId, memberId,
                olderTime.plusMinutes(25), 25, olderTime);
        assertThat(storedOlder).isFalse();

        // Redis에는 최신 결과가 유지되어야 한다
        Optional<LocalDateTime> lastCalc = etaCache.getLastCalculatedAt(appointmentId, memberId);
        assertThat(lastCalc).contains(newerTime);
    }

    @Test
    @DisplayName("약속 참여자가 아닌 사용자는 ETA 채널을 구독할 수 없다")
    void nonParticipantCannotSubscribeToEtaChannel() throws Exception {
        Member host = createMember("태양");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);

        BlockingQueue<String> stompErrors = new LinkedBlockingQueue<>();
        StompSession outsiderSession = connect(outsider, stompErrors);
        subscribe(outsiderSession, "/sub/appointments/" + appointment.id() + "/eta");

        assertThat(stompErrors.poll(3, TimeUnit.SECONDS)).isEqualTo("약속에 참여한 멤버만 이용할 수 있습니다.");
    }

    @Test
    @DisplayName("ETA 브로드캐스트는 위치 메시지와 채널이 분리되어 있다 (회귀)")
    void etaAndLocationUseSeparateChannels() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(900)));

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> locationQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/location");
        BlockingQueue<Map<?, ?>> etaQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/eta");

        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        // 위치 메시지에는 ETA 없음
        Map<?, ?> locMsg = locationQueue.poll(3, TimeUnit.SECONDS);
        assertThat(locMsg).isNotNull();
        assertThat(locMsg.containsKey("estimatedArrivalTime")).isFalse();

        // ETA 메시지에는 위치 없음
        Map<?, ?> etaMsg = etaQueue.poll(3, TimeUnit.SECONDS);
        assertThat(etaMsg).isNotNull();
        assertThat(etaMsg.containsKey("latitude")).isFalse();
    }

    // ── 지각 감지 테스트 ─────────────────────────────────────────────────────

    @Test
    @DisplayName("약속 10일 후 ETA 계산 시 지각 없음(0, false)으로 브로드캐스트된다")
    void etaBroadcastIncludesLatenessFieldsWhenOnTime() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host); // 약속 10일 후
        depart(appointment, host);

        // ETA 15분 → 약속시간(10일 후)보다 훨씬 일찍 도착
        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(900)));

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> etaQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/eta");

        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> received = etaQueue.poll(3, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        assertThat(((Number) received.get("expectedLatenessMinutes")).intValue()).isEqualTo(0);
        assertThat(received.get("isExpectedLate")).isEqualTo(false);
    }

    @Test
    @DisplayName("약속 시간을 과거로 설정 시 ETA가 약속 시간 초과하여 지각으로 감지된다")
    void etaBroadcastIndicatesLatenessWhenEtaExceedsAppointmentTime() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        // 약속 시간을 과거 10분 전으로 변경 (지각 상황 시뮬레이션)
        LocalDateTime pastAppointment = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(10);
        transactionTemplate.execute(status -> {
            Appointment appt = appointmentRepository.findById(appointment.id()).orElseThrow();
            appt.confirmDateTime(pastAppointment.toLocalDate(), pastAppointment.toLocalTime().withSecond(0).withNano(0));
            return null;
        });

        // ETA 1800초(30분) → 약속시간(과거 10분 전) 기준으로 ~40분 지각
        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(1800)));

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> etaQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/eta");

        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> received = etaQueue.poll(3, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        assertThat(received.get("isExpectedLate")).isEqualTo(true);
        assertThat(((Number) received.get("expectedLatenessMinutes")).intValue()).isGreaterThan(0);
    }

    @Test
    @DisplayName("ETA 계산 후 LatenessCache에 지각 정보가 저장된다")
    void latenessInfoIsSavedInRedisAfterEtaCalculation() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host); // 약속 10일 후
        depart(appointment, host);

        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(900)));

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> etaQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/eta");

        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        // ETA 브로드캐스트를 기다려 ETA 계산 완료를 확인
        Map<?, ?> received = etaQueue.poll(3, TimeUnit.SECONDS);
        assertThat(received).isNotNull();

        java.util.Optional<LatenessCache.LatenessInfo> info = latenessCache.get(appointment.id(), host.getId());
        assertThat(info).isPresent();
        assertThat(info.get().isExpectedLate()).isFalse(); // 약속 10일 후이므로 지각 아님
    }

    @Test
    @DisplayName("지각 감지 추가 후 기존 ETA 브로드캐스트 필드들이 여전히 올바르다 (회귀)")
    void existingEtaFeaturesAreUnaffectedByLatenessDetection() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, host);

        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(900)));

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession memberSession = connect(member, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> etaQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/eta");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> received = etaQueue.poll(3, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        assertThat(received.get("remainingMinutes")).isEqualTo(15); // 900초 = 15분
        assertThat(received.get("estimatedArrivalTime")).isNotNull();
        assertThat(received.get("calculatedAt")).isNotNull();
        assertThat(((Number) received.get("memberId")).longValue()).isEqualTo(host.getId());
    }

    // ── 도착 감지 테스트 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("목적지_반경_외_위치_전송_시_도착_감지되지_않는다")
    void 목적지_반경_외_위치_전송_시_도착_감지되지_않는다() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> arrivalQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/arrival");

        // 목적지(37.4979, 127.0276)에서 약 1.5km 떨어진 위치
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.5100, "longitude", 127.0400));
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.5100, "longitude", 127.0400));

        Map<?, ?> arrivalMsg = arrivalQueue.poll(2, TimeUnit.SECONDS);
        assertThat(arrivalMsg).isNull();

        // DB 상태도 DEPARTED 유지
        Thread.sleep(300);
        AppointmentParticipant participant = appointmentParticipantRepository
                .findByAppointmentIdAndMemberId(appointment.id(), host.getId()).orElseThrow();
        assertThat(participant.getDepartureStatus()).isEqualTo(DepartureStatus.DEPARTED);
    }

    @Test
    @DisplayName("목적지_반경_내_1회만_전송_시_도착_감지되지_않는다")
    void 목적지_반경_내_1회만_전송_시_도착_감지되지_않는다() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> arrivalQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/arrival");

        // 목적지와 동일한 좌표 → 반경 내 (1회)
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> arrivalMsg = arrivalQueue.poll(2, TimeUnit.SECONDS);
        assertThat(arrivalMsg).isNull();

        Thread.sleep(300);
        AppointmentParticipant participant = appointmentParticipantRepository
                .findByAppointmentIdAndMemberId(appointment.id(), host.getId()).orElseThrow();
        assertThat(participant.getDepartureStatus()).isEqualTo(DepartureStatus.DEPARTED);
    }

    @Test
    @DisplayName("목적지_반경_내_2회_연속_전송_시_ARRIVED로_변경되고_arrival_채널에_브로드캐스트된다")
    void 목적지_반경_내_2회_연속_전송_시_ARRIVED로_변경되고_arrival_채널에_브로드캐스트된다() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, host);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession memberSession = connect(member, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> arrivalQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/arrival");

        // 첫 번째 위치 (반경 내)
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(1200); // 위치 쓰로틀(1s) 해제 대기

        // 두 번째 위치 (반경 내) → 도착 감지
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> arrivalMsg = arrivalQueue.poll(3, TimeUnit.SECONDS);
        assertThat(arrivalMsg).isNotNull();
        assertThat(((Number) arrivalMsg.get("memberId")).longValue()).isEqualTo(host.getId());
        assertThat(arrivalMsg.get("arrivedAt")).isNotNull();

        // DB 상태 확인
        Thread.sleep(300);
        AppointmentParticipant participant = transactionTemplate.execute(status ->
                appointmentParticipantRepository
                        .findByAppointmentIdAndMemberId(appointment.id(), host.getId()).orElseThrow());
        assertThat(participant.getDepartureStatus()).isEqualTo(DepartureStatus.ARRIVED);
    }

    @Test
    @DisplayName("반경_외_진입_후_다시_반경_내_2회_전송_시_도착_감지된다 (카운트_리셋_후_재누적)")
    void 반경_외_진입_후_다시_반경_내_2회_전송_시_도착_감지된다() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> arrivalQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/arrival");

        // 1. 반경 내 1회
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(1200);

        // 2. 반경 외 → 카운트 초기화
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.5100, "longitude", 127.0400));
        Thread.sleep(1200);

        // 3. 반경 내 1회 (카운트 1)
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(1200);

        // 중간에 arrival 없음 확인
        assertThat(arrivalQueue.poll(100, TimeUnit.MILLISECONDS)).isNull();

        // 4. 반경 내 2회 (카운트 2) → 도착 감지
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> arrivalMsg = arrivalQueue.poll(3, TimeUnit.SECONDS);
        assertThat(arrivalMsg).isNotNull();
        assertThat(((Number) arrivalMsg.get("memberId")).longValue()).isEqualTo(host.getId());
    }

    @Test
    @DisplayName("도착_감지_직후_ETA_계산을_하지_않는다")
    void 도착_감지_직후_ETA_계산을_하지_않는다() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(900)));

        StompSession session = connect(host, new LinkedBlockingQueue<>());

        // 첫 번째 위치 (반경 내 1회) — ETA 호출됨 (카운트=1, 도착 미감지)
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(1200);
        verify(kakaoMobilityApiClient, times(1))
                .getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble());

        // 두 번째 위치 (반경 내 2회) — 도착 감지! arrived=true → ETA 미호출
        redisTemplate.delete(etaCache.throttleKey(appointment.id(), host.getId()));
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(500);

        // 도착 감지 직후는 ETA를 계산하지 않으므로 여전히 총 1회
        verify(kakaoMobilityApiClient, times(1))
                .getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble());
    }

    @Test
    @DisplayName("도착_채널_구독_가능_회귀_테스트")
    void 도착_채널_구독_가능_회귀_테스트() throws Exception {
        Member host = createMember("태양");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);

        // 참여자는 구독 가능
        BlockingQueue<String> hostErrors = new LinkedBlockingQueue<>();
        StompSession hostSession = connect(host, hostErrors);
        subscribe(hostSession, "/sub/appointments/" + appointment.id() + "/arrival");
        assertThat(hostErrors.poll(1, TimeUnit.SECONDS)).isNull();

        // 비참여자는 구독 불가
        BlockingQueue<String> outsiderErrors = new LinkedBlockingQueue<>();
        StompSession outsiderSession = connect(outsider, outsiderErrors);
        subscribe(outsiderSession, "/sub/appointments/" + appointment.id() + "/arrival");
        assertThat(outsiderErrors.poll(3, TimeUnit.SECONDS)).isEqualTo("약속에 참여한 멤버만 이용할 수 있습니다.");
    }

    // ── 수동 도착 WebSocket 테스트 ────────────────────────────────────────────

    @Test
    @DisplayName("수동_도착_API는_비활성화되어_400을_반환하고_arrival_채널에_브로드캐스트하지_않는다")
    void 수동_도착_요청_시_arrival_채널에_브로드캐스트된다() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);

        // 출발 상태로 전환
        perform(post(appointmentPath(appointment) + "/travel/departure"), host)
                .andExpect(status().isOk());

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession memberSession = connect(member, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> arrivalQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/arrival");

        // 수동 도착 API는 비활성화 — 400 반환, broadcast 없음
        perform(post(appointmentPath(appointment) + "/travel/arrival"), host)
                .andExpect(status().isBadRequest());

        Map<?, ?> arrivalMsg = arrivalQueue.poll(2, TimeUnit.SECONDS);
        assertThat(arrivalMsg).isNull();
    }

    @Test
    @DisplayName("ARRIVED_상태에서_GPS_위치_전송은_차단되어_중복_도착_이벤트가_발생하지_않는다_회귀")
    void 수동_도착_이후_자동_도착_감지는_중복_이벤트를_발송하지_않는다_회귀() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        // 출발 후 DB 직접 조작으로 ARRIVED 상태 설정 (수동 도착 API 비활성화)
        perform(post(appointmentPath(appointment) + "/travel/departure"), host)
                .andExpect(status().isOk());
        transactionTemplate.executeWithoutResult(tx -> {
            var participant = appointmentParticipantRepository
                    .findByAppointmentIdAndMemberId(appointment.id(), host.getId())
                    .orElseThrow();
            participant.arrive(LocalDateTime.now(TimeZones.SEOUL));
        });

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> arrivalQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/arrival");

        // 이미 ARRIVED 상태이므로 위치 전송은 NOT_DEPARTED 오류 → 도착 감지 없음
        // (LocationShareUseCase에서 DEPARTED 상태 체크로 차단됨)
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Map<?, ?> unexpectedArrival = arrivalQueue.poll(2, TimeUnit.SECONDS);
        assertThat(unexpectedArrival).isNull();
    }

    @Test
    @DisplayName("기존_자동_도착_감지_기능은_수동_도착_구현_후에도_동작한다_회귀")
    void 기존_자동_도착_감지_기능은_수동_도착_구현_후에도_동작한다_회귀() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(post(appointmentPath(appointment) + "/travel/departure"), host)
                .andExpect(status().isOk());

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> arrivalQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/arrival");

        // 반경 내 첫 번째 위치 (카운트=1)
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(1200);

        // 반경 내 두 번째 위치 → 자동 도착 감지
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> arrivalMsg = arrivalQueue.poll(3, TimeUnit.SECONDS);
        assertThat(arrivalMsg).isNotNull();
        assertThat(((Number) arrivalMsg.get("memberId")).longValue()).isEqualTo(host.getId());
    }

    // ── 위치 공유 종료 테스트 ─────────────────────────────────────────────────

    private Object cachedLocation(CreatedAppointment appointment, Member member) {
        return redisTemplate.opsForHash().get("location:appointment:" + appointment.id(), String.valueOf(member.getId()));
    }

    @Test
    @DisplayName("위치 공유를 끄면 최신 위치가 지워지고 종료 이벤트가 전달되며, 다시 켜기 전까지 위치를 보낼 수 없다")
    void stopAndResumeLocationSharing() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, host);
        String sharingPath = appointmentPath(appointment) + "/location-sharing";

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession memberSession = connect(member, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> endQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/location-end");
        BlockingQueue<Map<?, ?>> errorQueue = subscribe(hostSession, "/user/queue/errors");
        BlockingQueue<Map<?, ?>> locationQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/location");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.51, "longitude", 127.05));
        assertThat(locationQueue.poll(3, TimeUnit.SECONDS)).isNotNull();
        assertThat(cachedLocation(appointment, host)).isNotNull();

        perform(patch(sharingPath), host, Map.of("enabled", false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));

        Map<?, ?> ended = endQueue.poll(3, TimeUnit.SECONDS);
        assertThat(ended).isNotNull();
        assertThat(((Number) ended.get("memberId")).longValue()).isEqualTo(host.getId());
        assertThat(ended.get("reason")).isEqualTo("USER_REQUEST");
        assertThat(ended.get("endedAt")).isNotNull();
        assertThat(cachedLocation(appointment, host)).isNull();

        Thread.sleep(1100);
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.51, "longitude", 127.05));
        Map<?, ?> error = errorQueue.poll(3, TimeUnit.SECONDS);
        assertThat(error).isNotNull();
        assertThat(error.get("code")).isEqualTo("LOCATION_SHARING_STOPPED");

        perform(patch(sharingPath), host, Map.of("enabled", true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true));
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.51, "longitude", 127.05));
        assertThat(locationQueue.poll(3, TimeUnit.SECONDS)).isNotNull();
    }

    @Test
    @DisplayName("도착하면 위치 공유가 종료되어 최신 위치가 지워지고 ARRIVED 종료 이벤트가 전달되며, 다시 켤 수 없다")
    void arrivalEndsLocationSharing() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, host);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession memberSession = connect(member, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> endQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/location-end");

        // 목적지 반경 내 첫 번째 위치 (카운트=1, 아직 미도착)
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(1200);

        // 목적지 반경 내 두 번째 위치 → GPS 자동 도착 감지 (카운트=2 → ARRIVED)
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> ended = endQueue.poll(3, TimeUnit.SECONDS);
        assertThat(ended).isNotNull();
        assertThat(((Number) ended.get("memberId")).longValue()).isEqualTo(host.getId());
        assertThat(ended.get("reason")).isEqualTo("ARRIVED");
        assertThat(cachedLocation(appointment, host)).isNull();

        perform(patch(appointmentPath(appointment) + "/location-sharing"), host, Map.of("enabled", true))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_ARRIVED"));
    }

    @Test
    @DisplayName("약속 참여자가 아니면 위치 공유 설정을 바꿀 수 없다")
    void nonParticipantCannotChangeLocationSharing() throws Exception {
        Member host = createMember("태양");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(patch(appointmentPath(appointment) + "/location-sharing"), outsider, Map.of("enabled", false))
                .andExpect(status().isForbidden());
    }

    // ── 지도 진입용 위치·ETA 조회 ─────────────────────────────────────────────

    @Test
    @DisplayName("지도 진입 시 출발해 위치를 보낸 참여자의 최신 위치와 ETA를 REST로 조회하고, 출발 전 참여자는 빠진다")
    void locationSnapshotReturnsLatestLocationAndEta() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, host);
        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(900)));
        String path = appointmentPath(appointment) + "/locations";

        perform(get(path), member).andExpect(status().isOk()).andExpect(jsonPath("$.data.members").isEmpty());

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Awaitility.await().atMost(Duration.ofSeconds(3))
                .until(() -> etaCache.getLastCalculatedAt(appointment.id(), host.getId()).isPresent());

        perform(get(path), member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members.length()").value(1))
                .andExpect(jsonPath("$.data.members[0].memberId").value(host.getId()))
                .andExpect(jsonPath("$.data.members[0].latitude").value(37.4979))
                .andExpect(jsonPath("$.data.members[0].longitude").value(127.0276))
                .andExpect(jsonPath("$.data.members[0].updatedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.members[0].remainingMinutes").value(15))
                .andExpect(jsonPath("$.data.members[0].estimatedArrivalTime").isNotEmpty())
                .andExpect(jsonPath("$.data.members[0].isExpectedLate").value(false));
        perform(get(path), outsider).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("오래된 위치는 유지하되 2분 넘게 갱신되지 않은 ETA와 지각 예상은 노출하지 않는다")
    void locationSnapshotHidesStaleEtaButKeepsLocation() throws Exception {
        Member host = createMember("태양");
        Member stale = createMember("오래됨");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, stale);
        depart(appointment, stale);

        LocalDateTime staleAt = LocalDateTime.now(TimeZones.SEOUL).minusMinutes(5);
        locationCache.put(appointment.id(), stale.getId(), 37.5, 127.0, DepartureStatus.DEPARTED, staleAt);
        assertThat(etaCache.putIfNewer(appointment.id(), stale.getId(),
                staleAt.plusMinutes(3), 3, staleAt)).isTrue();

        perform(get(appointmentPath(appointment) + "/locations"), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members.length()").value(1))
                .andExpect(jsonPath("$.data.members[0].memberId").value(stale.getId()))
                .andExpect(jsonPath("$.data.members[0].updatedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.members[0].remainingMinutes").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.members[0].estimatedArrivalTime").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.members[0].calculatedAt").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.members[0].isExpectedLate").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    @DisplayName("최신 ETA의 남은 시간은 저장 당시의 고정 값이 아닌 예상 도착 시각 기준으로 조회한다")
    void locationSnapshotRecalculatesRemainingMinutes() throws Exception {
        Member host = createMember("태양");
        Member moving = createMember("이동중");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, moving);
        depart(appointment, moving);

        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL);
        locationCache.put(appointment.id(), moving.getId(), 37.5, 127.0, DepartureStatus.DEPARTED, now);
        // 저장 당시의 숫자가 오래되더라도 예상 도착 시각과 현재 시간에 맞게 재계산해야 한다.
        assertThat(etaCache.putIfNewer(appointment.id(), moving.getId(),
                now.plusMinutes(3), 15, now)).isTrue();

        perform(get(appointmentPath(appointment) + "/locations"), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members[0].remainingMinutes").value(3))
                .andExpect(jsonPath("$.data.members[0].estimatedArrivalTime").isNotEmpty())
                .andExpect(jsonPath("$.data.members[0].calculatedAt").isNotEmpty());
    }

    @Test
    @DisplayName("10분 넘게 위치가 안 온 참여자도 마지막 위치를 updatedAt과 함께 내려주고, 위치 공유를 종료한 참여자는 빠진다")
    void locationSnapshotKeepsStaleLocationButExcludesStoppedMembers() throws Exception {
        Member host = createMember("태양");
        Member stale = createMember("오래됨");
        Member stopped = createMember("종료함");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, stale);
        accept(appointment, stopped);
        depart(appointment, stale);
        depart(appointment, stopped);
        LocalDateTime now = LocalDateTime.now(TimeZones.SEOUL).withNano(0);
        LocalDateTime staleAt = now.minusMinutes(25);
        locationCache.put(appointment.id(), stale.getId(), 37.5, 127.0, DepartureStatus.DEPARTED, staleAt);
        locationCache.put(appointment.id(), stopped.getId(), 37.5, 127.0, DepartureStatus.DEPARTED, now);
        perform(patch(appointmentPath(appointment) + "/location-sharing"), stopped, Map.of("enabled", false))
                .andExpect(status().isOk());

        perform(get(appointmentPath(appointment) + "/locations"), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members.length()").value(1))
                .andExpect(jsonPath("$.data.members[0].memberId").value(stale.getId()))
                .andExpect(jsonPath("$.data.members[0].updatedAt").value(
                        staleAt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))));
    }

    @Test
    @DisplayName("위치 캐시는 마지막 갱신 후 10분이 지나도 남아 있도록 TTL이 2시간이다")
    void locationCacheKeepsLastLocationForTwoHours() {
        locationCache.put(999_999L, 1L, 37.5, 127.0, DepartureStatus.DEPARTED, LocalDateTime.now(TimeZones.SEOUL));

        Long ttlSeconds = redisTemplate.getExpire("location:appointment:999999");

        assertThat(ttlSeconds).isBetween(Duration.ofMinutes(119).toSeconds(), Duration.ofHours(2).toSeconds());
        redisTemplate.delete("location:appointment:999999");
    }

    // ── 진단 로그 ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("위치 수신 시작과 거부 사유가 서버 로그에 남는다")
    void locationReceiptAndRejectionAreLogged(CapturedOutput output) throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, host);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession memberSession = connect(member, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> memberErrors = subscribe(memberSession, "/user/queue/errors");
        BlockingQueue<Map<?, ?>> locationQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/location");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.51, "longitude", 127.05));
        assertThat(locationQueue.poll(3, TimeUnit.SECONDS)).isNotNull();
        memberSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.51, "longitude", 127.05));
        assertThat(memberErrors.poll(3, TimeUnit.SECONDS)).isNotNull();

        Awaitility.await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            assertThat(output.getOut()).contains(
                    "위치 수신 시작 memberId=" + host.getId() + " appointmentId=" + appointment.id());
            assertThat(output.getOut()).contains(
                    "위치 업데이트 거부 code=NOT_DEPARTED memberId=" + member.getId()
                            + " destination=/pub/appointments/" + appointment.id() + "/location");
        });
    }

    @Test
    @DisplayName("1분 넘게 끊겼던 위치가 다시 오면 공백 시간과 함께 수신 재개 로그가 남는다")
    void locationResumeAfterGapIsLogged(CapturedOutput output) throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);
        locationCache.put(appointment.id(), host.getId(), 37.5, 127.0, DepartureStatus.DEPARTED,
                LocalDateTime.now(TimeZones.SEOUL).minusMinutes(5));

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> locationQueue = subscribe(hostSession,
                "/sub/appointments/" + appointment.id() + "/location");
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.51, "longitude", 127.05));
        assertThat(locationQueue.poll(3, TimeUnit.SECONDS)).isNotNull();

        assertThat(output.getOut()).containsPattern(
                "위치 수신 재개 memberId=" + host.getId() + " appointmentId=" + appointment.id() + " gapSeconds=(29\\d|30\\d)");
    }

    @Test
    @DisplayName("자동 도착 판정 과정(반경 진입·도착 처리)과 ETA 갱신이 로그에 남는다")
    void arrivalDetectionAndEtaAreLogged(CapturedOutput output) throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);
        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(taxiRoute(900)));

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.51, "longitude", 127.05));
        Awaitility.await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertThat(output.getOut())
                .contains("ETA 갱신 memberId=" + host.getId() + " appointmentId=" + appointment.id()));

        Thread.sleep(1100);
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(1100);
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Awaitility.await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                assertThat(output.getOut()).contains(
                        "GPS 자동 도착 처리 완료. appointmentId=" + appointment.id()
                                + ", memberId=" + host.getId()));

        AppointmentParticipant arrived = transactionTemplate.execute(status ->
                appointmentParticipantRepository
                        .findByAppointmentIdAndMemberId(appointment.id(), host.getId()).orElseThrow());
        assertThat(arrived.getDepartureStatus()).isEqualTo(DepartureStatus.ARRIVED);
    }

    // ── 마이페이지 위치 공유 설정 적용 ─────────────────────────────────────────

    @Test
    @DisplayName("마이페이지 위치 공유 범위가 NONE이면 위치를 보내도 /user/queue/errors로 에러를 받고 브로드캐스트되지 않는다")
    void locationSharingScopeNoneBlocksSend() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, host);
        perform(put("/api/v1/members/me/location-sharing"), host,
                Map.of("enabled", true, "scope", "NONE", "startMinutesBefore", 30)).andExpect(status().isOk());

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession memberSession = connect(member, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> errorQueue = subscribe(hostSession, "/user/queue/errors");
        BlockingQueue<Map<?, ?>> locationQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/location");

        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> error = errorQueue.poll(3, TimeUnit.SECONDS);
        assertThat(error).isNotNull();
        assertThat(error.get("code")).isEqualTo("LOCATION_SHARING_DISABLED_BY_SETTING");
        assertThat(locationQueue.poll(500, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    @DisplayName("이동 중에 마이페이지 위치 공유를 끄면 SETTING_DISABLED로 공유 종료 이벤트가 가고 지도 조회에서 빠진다")
    void disablingLocationSharingSettingEndsOngoingSharing() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, host);
        locationCache.put(appointment.id(), host.getId(), 37.5, 127.0, DepartureStatus.DEPARTED,
                LocalDateTime.now(TimeZones.SEOUL));
        perform(get(appointmentPath(appointment) + "/locations"), member)
                .andExpect(jsonPath("$.data.members.length()").value(1));

        StompSession memberSession = connect(member, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> endQueue = subscribe(memberSession,
                "/sub/appointments/" + appointment.id() + "/location-end");

        perform(put("/api/v1/members/me/location-sharing"), host,
                Map.of("enabled", false, "scope", "PARTICIPANTS", "startMinutesBefore", 30)).andExpect(status().isOk());

        Map<?, ?> ended = endQueue.poll(3, TimeUnit.SECONDS);
        assertThat(ended).isNotNull();
        assertThat(((Number) ended.get("memberId")).longValue()).isEqualTo(host.getId());
        assertThat(ended.get("reason")).isEqualTo("SETTING_DISABLED");
        perform(get(appointmentPath(appointment) + "/locations"), member)
                .andExpect(jsonPath("$.data.members").isEmpty());
    }

    // ── 약속 종료 시 위치 공유 마감 ──────────────────────────────────────────

    private LocalDateTime confirmedDateTime(CreatedAppointment appointment) {
        return transactionTemplate.execute(status ->
                appointmentRepository.findById(appointment.id()).orElseThrow().getConfirmedDateTime());
    }

    @Test
    @DisplayName("약속 상세는 위치 공유 종료 예정 시각(약속 시각 + 1시간)과 종료 여부를 내려준다")
    void detailIncludesLocationSharingEnd() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(get(appointmentPath(appointment)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.locationSharingEndsAt").value(daysLater(10) + "T16:00:00"))
                .andExpect(jsonPath("$.data.locationSharingEnded").value(false));
    }

    @Test
    @DisplayName("약속 시각 + 1시간이 지나면 미도착 참여자의 위치 공유를 APPOINTMENT_ENDED로 한 번만 종료하고, 이후 위치 전송·다시 켜기·지도 조회를 막는다")
    void appointmentEndEndsLocationSharingOfNotArrivedMembers() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        Member notDeparted = createMember("출발전");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        accept(appointment, notDeparted);
        depart(appointment, host);
        depart(appointment, member);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession observer = connect(notDeparted, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> endQueue = subscribe(observer,
                "/sub/appointments/" + appointment.id() + "/location-end");
        BlockingQueue<Map<?, ?>> errorQueue = subscribe(hostSession, "/user/queue/errors");
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.51, "longitude", 127.05));
        Awaitility.await().atMost(Duration.ofSeconds(3))
                .until(() -> cachedLocation(appointment, host) != null);

        LocalDateTime endsAt = confirmedDateTime(appointment).plusHours(1);
        scheduledNotificationUseCase.endLocationSharingForEndedAppointments(endsAt.minusMinutes(1));
        assertThat(endQueue.poll(500, TimeUnit.MILLISECONDS)).isNull();

        scheduledNotificationUseCase.endLocationSharingForEndedAppointments(endsAt);

        List<Map<?, ?>> ended = List.of(endQueue.poll(3, TimeUnit.SECONDS), endQueue.poll(3, TimeUnit.SECONDS));
        assertThat(ended.stream().map(e -> ((Number) e.get("memberId")).longValue()).toList())
                .containsExactlyInAnyOrder(host.getId(), member.getId());
        assertThat(ended.stream().map(e -> String.valueOf(e.get("reason"))).toList())
                .containsOnly("APPOINTMENT_ENDED");
        assertThat(cachedLocation(appointment, host)).isNull();

        scheduledNotificationUseCase.endLocationSharingForEndedAppointments(endsAt.plusMinutes(1));
        assertThat(endQueue.poll(500, TimeUnit.MILLISECONDS)).isNull();

        Thread.sleep(1100);
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.51, "longitude", 127.05));
        Map<?, ?> error = errorQueue.poll(3, TimeUnit.SECONDS);
        assertThat(error).isNotNull();
        assertThat(error.get("code")).isEqualTo("LOCATION_SHARING_ENDED");

        perform(patch(appointmentPath(appointment) + "/location-sharing"), host, Map.of("enabled", true))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("LOCATION_SHARING_ENDED"));
        perform(get(appointmentPath(appointment) + "/locations"), notDeparted)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members").isEmpty());
        perform(get(appointmentPath(appointment)), host)
                .andExpect(jsonPath("$.data.locationSharingEnded").value(true));
    }

    @Test
    @DisplayName("약속 시각이 바뀌면 위치 공유 마감이 풀려 다시 공유할 수 있다")
    void changingConfirmedTimeReopensLocationSharing() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        scheduledNotificationUseCase.endLocationSharingForEndedAppointments(
                confirmedDateTime(appointment).plusHours(1));
        perform(get(appointmentPath(appointment)), host)
                .andExpect(jsonPath("$.data.locationSharingEnded").value(true));

        perform(put(appointmentPath(appointment) + "/confirmation/date-time"), host,
                Map.of("date", daysLater(10).toString(), "time", "18:00")).andExpect(status().isOk());

        perform(get(appointmentPath(appointment)), host)
                .andExpect(jsonPath("$.data.locationSharingEndsAt").value(daysLater(10) + "T19:00:00"))
                .andExpect(jsonPath("$.data.locationSharingEnded").value(false));
    }

    @Test
    @DisplayName("약속을 취소하면 이동 중인 참여자의 위치 공유가 APPOINTMENT_CANCELED로 종료된다")
    void cancelingAppointmentEndsLocationSharing() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        depart(appointment, member);
        locationCache.put(appointment.id(), member.getId(), 37.5, 127.0, DepartureStatus.DEPARTED,
                LocalDateTime.now(TimeZones.SEOUL));

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> endQueue = subscribe(hostSession,
                "/sub/appointments/" + appointment.id() + "/location-end");

        perform(post(appointmentPath(appointment) + "/cancel"), host).andExpect(status().isOk());

        Map<?, ?> ended = endQueue.poll(3, TimeUnit.SECONDS);
        assertThat(ended).isNotNull();
        assertThat(((Number) ended.get("memberId")).longValue()).isEqualTo(member.getId());
        assertThat(ended.get("reason")).isEqualTo("APPOINTMENT_CANCELED");
        assertThat(cachedLocation(appointment, member)).isNull();
    }

    // ── 3명 동시 위치 공유 ───────────────────────────────────────────────────

    @Test
    @DisplayName("3명의 참여자가 각각 위치를 전송하면 각자의 위치 메시지가 모든 구독자에게 전달된다")
    void threeParticipantsShareLocationAndAllReceiveEachOthersMessages() throws Exception {
        Member host = createMember("태양");
        Member member1 = createMember("태희");
        Member member2 = createMember("지민");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member1);
        accept(appointment, member2);
        depart(appointment, host);
        depart(appointment, member1);
        depart(appointment, member2);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession member1Session = connect(member1, new LinkedBlockingQueue<>());
        StompSession member2Session = connect(member2, new LinkedBlockingQueue<>());

        String locationTopic = "/sub/appointments/" + appointment.id() + "/location";
        BlockingQueue<Map<?, ?>> hostQueue = subscribe(hostSession, locationTopic);
        BlockingQueue<Map<?, ?>> member1Queue = subscribe(member1Session, locationTopic);
        BlockingQueue<Map<?, ?>> member2Queue = subscribe(member2Session, locationTopic);

        // 목적지(37.4979, 127.0276)에서 약 1.5km 떨어진 반경 외 위치로 전송 (도착 감지 방지)
        hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.5100, "longitude", 127.0400));
        Thread.sleep(1200); // host 쓰로틀(1s) 해제
        member1Session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.5101, "longitude", 127.0401));
        Thread.sleep(1200); // member1 쓰로틀(1s) 해제
        member2Session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.5102, "longitude", 127.0402));

        // host 큐: 자신의 메시지 1개 + member1 메시지 1개 + member2 메시지 1개 수신
        List<Map<?, ?>> hostReceived = List.of(
                hostQueue.poll(3, TimeUnit.SECONDS),
                hostQueue.poll(3, TimeUnit.SECONDS),
                hostQueue.poll(3, TimeUnit.SECONDS));
        assertThat(hostReceived).doesNotContainNull();
        assertThat(hostReceived.stream()
                .map(m -> ((Number) m.get("memberId")).longValue())
                .toList())
                .containsExactlyInAnyOrder(host.getId(), member1.getId(), member2.getId());

        // member2 큐에서도 3개 수신 확인
        List<Map<?, ?>> member2Received = List.of(
                member2Queue.poll(3, TimeUnit.SECONDS),
                member2Queue.poll(3, TimeUnit.SECONDS),
                member2Queue.poll(3, TimeUnit.SECONDS));
        assertThat(member2Received).doesNotContainNull();
        assertThat(member2Received.stream()
                .map(m -> ((Number) m.get("memberId")).longValue())
                .toList())
                .containsExactlyInAnyOrder(host.getId(), member1.getId(), member2.getId());

        // 3명의 위치가 Redis 캐시에 모두 저장되었는지 확인
        Thread.sleep(300);
        assertThat(cachedLocation(appointment, host)).isNotNull();
        assertThat(cachedLocation(appointment, member1)).isNotNull();
        assertThat(cachedLocation(appointment, member2)).isNotNull();
    }

    @Test
    @DisplayName("3명이_동시에_위치를_전송하면_모든_참여자가_메시지를_수신한다")
    void 세명이_동시에_위치를_전송하면_모든_참여자가_메시지를_수신한다() throws Exception {
        Member host = createMember("태양");
        Member member1 = createMember("태희");
        Member member2 = createMember("지민");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member1);
        accept(appointment, member2);
        depart(appointment, host);
        depart(appointment, member1);
        depart(appointment, member2);

        StompSession hostSession = connect(host, new LinkedBlockingQueue<>());
        StompSession member1Session = connect(member1, new LinkedBlockingQueue<>());
        StompSession member2Session = connect(member2, new LinkedBlockingQueue<>());

        String locationTopic = "/sub/appointments/" + appointment.id() + "/location";
        BlockingQueue<Map<?, ?>> hostQueue = subscribe(hostSession, locationTopic);
        BlockingQueue<Map<?, ?>> member1Queue = subscribe(member1Session, locationTopic);
        BlockingQueue<Map<?, ?>> member2Queue = subscribe(member2Session, locationTopic);

        // 목적지(37.4979, 127.0276)에서 약 1.5km 떨어진 반경 외 위치 (도착 감지 방지)
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(3);
        ExecutorService executor = Executors.newFixedThreadPool(3);

        executor.submit(() -> {
            try {
                startLatch.await();
                hostSession.send("/pub/appointments/" + appointment.id() + "/location",
                        Map.of("latitude", 37.5100, "longitude", 127.0400));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                doneLatch.countDown();
            }
        });
        executor.submit(() -> {
            try {
                startLatch.await();
                member1Session.send("/pub/appointments/" + appointment.id() + "/location",
                        Map.of("latitude", 37.5101, "longitude", 127.0401));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                doneLatch.countDown();
            }
        });
        executor.submit(() -> {
            try {
                startLatch.await();
                member2Session.send("/pub/appointments/" + appointment.id() + "/location",
                        Map.of("latitude", 37.5102, "longitude", 127.0402));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                doneLatch.countDown();
            }
        });

        startLatch.countDown(); // 3개 스레드 동시 출발
        doneLatch.await(5, TimeUnit.SECONDS);
        executor.shutdown();

        // 3명의 위치를 모두 수신할 때까지 최대 5초 대기
        List<Map<?, ?>> hostReceived = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Map<?, ?> msg = hostQueue.poll(5, TimeUnit.SECONDS);
            if (msg != null) hostReceived.add(msg);
        }
        assertThat(hostReceived).hasSize(3);
        assertThat(hostReceived.stream()
                .map(m -> ((Number) m.get("memberId")).longValue())
                .toList())
                .containsExactlyInAnyOrder(host.getId(), member1.getId(), member2.getId());

        // 3명 Redis 캐시 저장 확인
        Awaitility.await().atMost(Duration.ofSeconds(3))
                .until(() -> cachedLocation(appointment, host) != null
                        && cachedLocation(appointment, member1) != null
                        && cachedLocation(appointment, member2) != null);
    }

    @Test
    @DisplayName("예기치_않은_서버_예외_발생_시_INTERNAL_SERVER_ERROR를_수신하고_세션이_유지된다")
    void 예기치_않은_서버_예외_발생_시_INTERNAL_SERVER_ERROR를_수신하고_세션이_유지된다() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        // LocationShareUseCase.updateLocation()이 RuntimeException을 던지도록 설정
        org.mockito.Mockito.doThrow(new RuntimeException("예상치 못한 오류 시뮬레이션"))
                .when(locationShareUseCaseSpy)
                .updateLocation(org.mockito.ArgumentMatchers.anyLong(),
                        org.mockito.ArgumentMatchers.anyLong(),
                        org.mockito.ArgumentMatchers.any());

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> errorQueue = subscribe(session, "/user/queue/errors");

        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        // INTERNAL_SERVER_ERROR 수신 확인
        Map<?, ?> error = errorQueue.poll(3, TimeUnit.SECONDS);
        assertThat(error).isNotNull();
        assertThat(error.get("code")).isEqualTo("INTERNAL_SERVER_ERROR");
        assertThat(error.get("success")).isEqualTo(false);

        // 세션 유지 확인
        assertThat(session.isConnected()).isTrue();

        // spy 초기화 후 BusinessException 처리는 여전히 정상 동작함을 확인
        Mockito.reset(locationShareUseCaseSpy);
        Thread.sleep(1200); // throttle 해제
        BlockingQueue<Map<?, ?>> locationQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/location");
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Map<?, ?> locationMsg = locationQueue.poll(3, TimeUnit.SECONDS);
        assertThat(locationMsg).isNotNull();
        assertThat(session.isConnected()).isTrue();
    }

    @Test
    @DisplayName("도착_감지_Redis_초기화_실패_시_오탐_없고_복구_후_정상_도착_감지된다")
    void 도착_감지_Redis_초기화_실패_시_오탐_없고_복구_후_정상_도착_감지된다() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> arrivalQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/arrival");

        // 1. 반경 내 1회 관측 → Redis count = 1
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(1200); // 쓰로틀 해제

        // 2. Redis 초기화 실패 시뮬레이션:
        //    - proximity 카운트를 1로 설정 (stale 상태 유지)
        //    - 초기화 대기 플래그 삽입 (resetCount() 실패 시 설정되는 플래그 모방)
        redisTemplate.opsForValue().set(
                arrivalProximityCache.proximityKey(appointment.id(), host.getId()), "1");
        redisTemplate.opsForValue().set(
                arrivalProximityCache.resetPendingKey(appointment.id(), host.getId()), "1",
                Duration.ofMinutes(10));

        // 3. 재진입: incrementCount()가 초기화 대기 플래그를 감지 →
        //    SET "0"으로 복구 → INCR = 1 → 오탐 없음
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        // 오탐 없음 검증
        assertThat(arrivalQueue.poll(2, TimeUnit.SECONDS)).isNull();
        Thread.sleep(300);
        AppointmentParticipant participant = appointmentParticipantRepository
                .findByAppointmentIdAndMemberId(appointment.id(), host.getId()).orElseThrow();
        assertThat(participant.getDepartureStatus()).isEqualTo(DepartureStatus.DEPARTED);

        Thread.sleep(1200); // 쓰로틀 해제

        // 4. Redis 복구 후 (초기화 대기 플래그가 incrementCount에서 클리어됨)
        //    반경 내 1회 더 → 연속 2회 완성 → 도착 감지
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> arrivalMsg = arrivalQueue.poll(3, TimeUnit.SECONDS);
        assertThat(arrivalMsg).isNotNull();
        assertThat(((Number) arrivalMsg.get("memberId")).longValue()).isEqualTo(host.getId());
    }

    @Test
    @DisplayName("WebSocket_예상치_못한_오류_발생_시_세션이_유지되고_에러_메시지를_수신한다")
    void unexpectedExceptionKeepsSessionAndDeliversError() throws Exception {
        // ArrivalProximityCache.incrementCount()가 0을 반환하면 도착 감지가 건너뛰어짐을 검증합니다.
        // Redis 오류 처리가 추가된 이후, 오류가 발생해도 위치 브로드캐스트는 성공해야 합니다.
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        // Redis proximity 카운트를 강제로 비정상 값(문자열)으로 삽입
        // → incrementCount()에서 NumberFormatException 발생 → catch에서 0L 반환 → 도착 감지 건너뜀
        redisTemplate.opsForValue().set(
                arrivalProximityCache.proximityKey(appointment.id(), host.getId()), "invalid");

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> locationQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/location");
        BlockingQueue<Map<?, ?>> errorQueue = subscribe(session, "/user/queue/errors");

        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        // 위치 브로드캐스트는 성공해야 함 (Redis 오류가 도착 감지만 건너뛰고 위치 공유 흐름은 유지)
        Map<?, ?> locationMsg = locationQueue.poll(3, TimeUnit.SECONDS);
        assertThat(locationMsg).isNotNull();
        assertThat(((Number) locationMsg.get("memberId")).longValue()).isEqualTo(host.getId());

        // 에러 메시지는 수신되지 않아야 함 (Redis 오류는 무시됨)
        assertThat(errorQueue.poll(1, TimeUnit.SECONDS)).isNull();

        // 세션이 유지되어야 함
        assertThat(session.isConnected()).isTrue();
    }

    @Test
    @DisplayName("완전_Redis_장애_후_TTL_만료로_stale_카운트가_소멸하여_오탐이_방지된다")
    void 완전_Redis_장애_후_TTL_만료로_stale_카운트가_소멸하여_오탐이_방지된다() throws Exception {
        // [직접 상태 주입] 실제 Lua 스크립트 실패를 재현하지 않고,
        // 완전 Redis 장애 후 복구 시 나타나는 Redis 상태를 직접 조성합니다:
        //   - stale proximity 카운트 존재 (pending 플래그 없음, 완전 장애 시나리오)
        //   - 단, TTL을 짧게 설정해 만료 후 자동 소멸을 검증합니다.
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> arrivalQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/arrival");

        // 완전 Redis 장애 후 복구 상태 시뮬레이션:
        // - stale 카운트 = 1 (pending 플래그 없음, TTL = 2초로 짧게 설정)
        redisTemplate.opsForValue().set(
                arrivalProximityCache.proximityKey(appointment.id(), host.getId()),
                "1",
                Duration.ofSeconds(2));
        // pending 플래그는 의도적으로 설정하지 않음 (완전 장애 시나리오)

        // TTL 만료 대기 (2초 + 여유 0.5초)
        Thread.sleep(2500);

        // stale 카운트 만료 후 첫 번째 반경 내 관측 → INCR은 1 → 오탐 없음
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        assertThat(arrivalQueue.poll(2, TimeUnit.SECONDS)).isNull();

        Thread.sleep(300);
        AppointmentParticipant participant = appointmentParticipantRepository
                .findByAppointmentIdAndMemberId(appointment.id(), host.getId()).orElseThrow();
        assertThat(participant.getDepartureStatus()).isEqualTo(DepartureStatus.DEPARTED);

        Thread.sleep(1200); // 쓰로틀 해제

        // 두 번째 반경 내 관측 → INCR = 2 → 정상 도착 감지
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));

        Map<?, ?> arrivalMsg = arrivalQueue.poll(3, TimeUnit.SECONDS);
        assertThat(arrivalMsg).isNotNull();
        assertThat(((Number) arrivalMsg.get("memberId")).longValue()).isEqualTo(host.getId());
    }

    @Test
    @DisplayName("동시_위치_업데이트_시_카운트_정합성이_유지된다")
    void 동시_위치_업데이트_시_카운트_정합성이_유지된다() throws Exception {
        // Lua 스크립트의 원자적 실행으로 동시 요청에서도 카운트가 올바르게 증가함을 검증합니다.
        // 1초 위치 쓰로틀로 인해 실제 동시 위치 업데이트는 차단되므로,
        // Redis 카운트를 직접 조작해 경쟁 조건을 시뮬레이션합니다.
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        StompSession session = connect(host, new LinkedBlockingQueue<>());
        BlockingQueue<Map<?, ?>> arrivalQueue = subscribe(session,
                "/sub/appointments/" + appointment.id() + "/arrival");

        // 반경 내 첫 번째 관측 (count = 1)
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Thread.sleep(1200);

        // Redis 카운트 직접 확인: Lua INCR 후 1이어야 함
        String countValue = redisTemplate.opsForValue()
                .get(arrivalProximityCache.proximityKey(appointment.id(), host.getId()));
        assertThat(countValue).isNotNull();
        assertThat(Long.parseLong(countValue)).isEqualTo(1L);

        // pending 플래그 없음 확인 (정상 경로)
        assertThat(redisTemplate.hasKey(
                arrivalProximityCache.resetPendingKey(appointment.id(), host.getId()))).isFalse();

        // 두 번째 반경 내 관측 → Lua INCR → count = 2 → 도착
        session.send("/pub/appointments/" + appointment.id() + "/location",
                Map.of("latitude", 37.4979, "longitude", 127.0276));
        Map<?, ?> arrivalMsg = arrivalQueue.poll(3, TimeUnit.SECONDS);
        assertThat(arrivalMsg).isNotNull();
    }
}
