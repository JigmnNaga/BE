package com.jigmnnaga.integration;

import static org.hamcrest.Matchers.closeTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jigmnnaga.application.dto.response.DepartureBroadcastResponse;
import com.jigmnnaga.application.dto.response.kakao.KakaoCarRouteResponse;
import com.jigmnnaga.application.dto.response.kakao.KakaoTransitRouteResponse;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.domain.entity.NotificationType;
import com.jigmnnaga.domain.repository.AppointmentParticipantRepository;
import com.jigmnnaga.domain.repository.AppointmentRepository;
import com.jigmnnaga.domain.repository.NotificationRepository;
import com.jigmnnaga.global.client.kakao.KakaoMobilityApiClient;
import com.jigmnnaga.global.client.kakao.KakaoTransitApiClient;
import com.jigmnnaga.support.IntegrationTestSupport;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

class TravelIntegrationTest extends IntegrationTestSupport {

    @MockitoBean
    private KakaoTransitApiClient kakaoTransitApiClient;

    @MockitoBean
    private KakaoMobilityApiClient kakaoMobilityApiClient;

    @Autowired
    private AppointmentParticipantRepository appointmentParticipantRepository;

    @MockitoSpyBean
    private SimpMessagingTemplate messagingTemplate;

    @Autowired
    private AppointmentRepository appointmentRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    private final double latitude = 37.4 + ThreadLocalRandom.current().nextDouble(0.1);
    private final double longitude = 127.0 + ThreadLocalRandom.current().nextDouble(0.1);

    private KakaoTransitRouteResponse.Route transitRoute(String type, int totalSeconds, List<String[]> steps) {
        return new KakaoTransitRouteResponse.Route(
                new KakaoTransitRouteResponse.RouteProperties(type, 5000, totalSeconds, 0),
                steps.stream().map(step -> new KakaoTransitRouteResponse.Step(
                        new KakaoTransitRouteResponse.StepProperties("안내", step[0], 100, Integer.parseInt(step[1]),
                                List.of(), step.length > 2 ? List.of(new KakaoTransitRouteResponse.Vehicle(step[2], step[0])) : List.of()),
                        new KakaoTransitRouteResponse.Path(List.of(List.of(127.0, 37.5), List.of(127.01, 37.51)))))
                        .toList());
    }

    private void givenTransitRoutes(KakaoTransitRouteResponse.Route... routes) {
        when(kakaoTransitApiClient.getRoutes(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(new KakaoTransitRouteResponse("OK", null, List.of(routes)));
    }

    private void givenTaxiRoute(int durationSeconds) {
        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(new KakaoCarRouteResponse.Route(0,
                        new KakaoCarRouteResponse.Summary(6710, durationSeconds),
                        List.of(new KakaoCarRouteResponse.Section(List.of(
                                new KakaoCarRouteResponse.Road(List.of(127.0, 37.5, 127.05, 37.51))))))));
    }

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

    private ResultActions getOptions(CreatedAppointment appointment, Member member) throws Exception {
        return perform(get(appointmentPath(appointment) + "/travel/options")
                .param("latitude", String.valueOf(latitude))
                .param("longitude", String.valueOf(longitude)), member);
    }

    private ResultActions depart(CreatedAppointment appointment, Member member) throws Exception {
        return perform(post(appointmentPath(appointment) + "/travel/departure"), member);
    }

    // ── 기존 테스트 ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("세부 장소가 확정되기 전에는 이동수단 후보를 조회할 수 없다")
    void requiresConfirmedAppointment() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = createAppointment(host);

        getOptions(appointment, host).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("버스·지하철은 가장 빠른 경로를, 지하철 전용 경로가 없으면 버스+지하철 경로를, 택시는 자동차 경로를 반환한다")
    void travelOptions() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        givenTransitRoutes(
                transitRoute("BUS", 1500, List.of(new String[]{"WALKING", "300"}, new String[]{"BUS", "900", "360"})),
                transitRoute("BUS", 1190, List.of(new String[]{"WALKING", "290"}, new String[]{"BUS", "480", "341"},
                        new String[]{"WALKING", "420"})),
                transitRoute("BUS_AND_SUBWAY", 1450, List.of(new String[]{"SUBWAY", "720", "2호선"},
                        new String[]{"BUS", "600", "3314"})));
        givenTaxiRoute(900);
        LocalDateTime before = LocalDateTime.now(ZoneId.of("Asia/Seoul"));

        JsonNode data = data(getOptions(appointment, host).andExpect(status().isOk()));

        assertThat(data.get("destinationName").asString()).isEqualTo("강남역 카페거리");
        JsonNode options = data.get("options");
        assertThat(options).hasSize(3);
        assertThat(options.get(0).get("mode").asString()).isEqualTo("BUS");
        assertThat(options.get(0).get("durationMinutes").asInt()).isEqualTo(20);
        assertThat(options.get(0).get("steps").get(1).get("name").asString()).isEqualTo("341");
        assertThat(options.get(1).get("mode").asString()).isEqualTo("SUBWAY");
        assertThat(options.get(1).get("durationMinutes").asInt()).isEqualTo(25);
        assertThat(options.get(2).get("mode").asString()).isEqualTo("TAXI");
        assertThat(options.get(2).get("durationMinutes").asInt()).isEqualTo(15);
        assertThat(options.get(2).get("path")).hasSize(2);
        assertThat(LocalDateTime.parse(options.get(2).get("estimatedArrivalTime").asString()))
                .isAfterOrEqualTo(before.plusMinutes(15).withNano(0));
    }

    @Test
    @DisplayName("복수 경로 조회는 이동수단별 최대 3개를 소요 시간순으로 반환하며 기존 응답은 유지한다")
    void travelOptionsWithAlternatives() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        givenTransitRoutes(
                transitRoute("BUS", 1800, List.<String[]>of(new String[]{"BUS", "1800", "360"})),
                transitRoute("BUS", 1200, List.<String[]>of(new String[]{"BUS", "1200", "341"})),
                transitRoute("BUS", 1500, List.<String[]>of(new String[]{"BUS", "1500", "350"})),
                transitRoute("BUS", 1320, List.<String[]>of(new String[]{"BUS", "1320", "342"})),
                transitRoute("BUS", 1200, List.<String[]>of(new String[]{"BUS", "1200", "341"})),
                transitRoute("SUBWAY", 1800, List.<String[]>of(new String[]{"SUBWAY", "1800", "2호선"})),
                transitRoute("BUS_AND_SUBWAY", 1440, List.of(new String[]{"BUS", "600", "3314"},
                        new String[]{"SUBWAY", "840", "2호선"})),
                transitRoute("SUBWAY", 1560, List.<String[]>of(new String[]{"SUBWAY", "1560", "3호선"})));
        givenTaxiRoute(900);

        perform(get(appointmentPath(appointment) + "/travel/options")
                        .param("latitude", String.valueOf(latitude))
                        .param("longitude", String.valueOf(longitude))
                        .param("includeAlternatives", "true"), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.options.length()").value(7))
                .andExpect(jsonPath("$.data.options[0].mode").value("BUS"))
                .andExpect(jsonPath("$.data.options[0].durationMinutes").value(20))
                .andExpect(jsonPath("$.data.options[1].durationMinutes").value(22))
                .andExpect(jsonPath("$.data.options[2].durationMinutes").value(25))
                .andExpect(jsonPath("$.data.options[1].steps[0].name").value("342"))
                .andExpect(jsonPath("$.data.options[1].path.length()").value(2))
                .andExpect(jsonPath("$.data.options[3].mode").value("SUBWAY"))
                .andExpect(jsonPath("$.data.options[3].durationMinutes").value(24))
                .andExpect(jsonPath("$.data.options[3].steps[0].type").value("BUS"))
                .andExpect(jsonPath("$.data.options[3].steps[1].type").value("SUBWAY"))
                .andExpect(jsonPath("$.data.options[4].durationMinutes").value(26))
                .andExpect(jsonPath("$.data.options[5].durationMinutes").value(30))
                .andExpect(jsonPath("$.data.options[6].mode").value("TAXI"));

        getOptions(appointment, host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.options.length()").value(3))
                .andExpect(jsonPath("$.data.options[0].durationMinutes").value(20))
                .andExpect(jsonPath("$.data.options[1].mode").value("SUBWAY"))
                .andExpect(jsonPath("$.data.options[1].durationMinutes").value(26))
                .andExpect(jsonPath("$.data.options[2].mode").value("TAXI"));
    }

    @Test
    @DisplayName("등록된 출발 위치 기준 예상 이동시간도 복수 경로를 조회할 수 있다")
    void estimatedTravelTimeWithAlternatives() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "우리집", "latitude", latitude, "longitude", longitude));
        givenTransitRoutes(
                transitRoute("BUS", 1800, List.<String[]>of(new String[]{"BUS", "1800", "360"})),
                transitRoute("BUS", 1200, List.<String[]>of(new String[]{"BUS", "1200", "341"})));
        givenTaxiRoute(900);

        perform(get(appointmentPath(appointment) + "/travel/estimated-time")
                        .param("includeAlternatives", "true"), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.options.length()").value(3))
                .andExpect(jsonPath("$.data.options[0].mode").value("BUS"))
                .andExpect(jsonPath("$.data.options[0].durationMinutes").value(20))
                .andExpect(jsonPath("$.data.options[1].mode").value("BUS"))
                .andExpect(jsonPath("$.data.options[1].durationMinutes").value(30))
                .andExpect(jsonPath("$.data.options[2].mode").value("TAXI"));
    }

    @Test
    @DisplayName("대중교통 경로 조회가 실패해도 택시 후보는 반환한다")
    void partialOptionsWhenTransitFails() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        when(kakaoTransitApiClient.getRoutes(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenThrow(new com.jigmnnaga.application.exception.BusinessException(
                        com.jigmnnaga.application.exception.ErrorCode.TRANSIT_ROUTE_FAILED));
        givenTaxiRoute(600);

        getOptions(appointment, host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.options.length()").value(1))
                .andExpect(jsonPath("$.data.options[0].mode").value("TAXI"));
    }

    @Test
    @DisplayName("등록된 출발 위치 기준으로 예상 이동시간을 조회한다")
    void estimatedTravelTime() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "우리집", "latitude", latitude, "longitude", longitude));
        givenTransitRoutes(
                transitRoute("BUS", 1190, List.of(new String[]{"WALKING", "290"}, new String[]{"BUS", "480", "341"})));
        givenTaxiRoute(900);

        JsonNode data = data(perform(
                get(appointmentPath(appointment) + "/travel/estimated-time"), host)
                .andExpect(status().isOk()));

        assertThat(data.get("destinationName").asString()).isEqualTo("강남역 카페거리");
        JsonNode options = data.get("options");
        assertThat(options).hasSize(2);
        assertThat(options.get(0).get("mode").asString()).isEqualTo("BUS");
        assertThat(options.get(0).get("durationMinutes").asInt()).isEqualTo(20);
        assertThat(options.get(1).get("mode").asString()).isEqualTo("TAXI");
    }

    @Test
    @DisplayName("출발 위치를 수정하면 변경된 좌표로 예상 이동시간이 계산된다")
    void estimatedTravelTimeAfterUpdateDepartureLocation() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "우리집", "latitude", latitude, "longitude", longitude));

        double updatedLatitude = 37.5665;
        double updatedLongitude = 126.9780;
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "서울시청", "latitude", updatedLatitude, "longitude", updatedLongitude));

        givenTransitRoutes(
                transitRoute("SUBWAY", 1800, List.<String[]>of(new String[]{"SUBWAY", "1500", "2호선"})));
        givenTaxiRoute(1200);

        JsonNode data = data(perform(
                get(appointmentPath(appointment) + "/travel/estimated-time"), host)
                .andExpect(status().isOk()));

        assertThat(data.get("options").get(0).get("mode").asString()).isEqualTo("SUBWAY");
        assertThat(data.get("options").get(0).get("durationMinutes").asInt()).isEqualTo(30);
    }

    @Test
    @DisplayName("출발 위치가 미등록 상태에서 예상 이동시간을 조회하면 400을 반환한다")
    void estimatedTravelTimeWithoutDepartureLocation() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(get(appointmentPath(appointment) + "/travel/estimated-time"), host)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("등록된 출발 위치 기준 이동시간 조회 시 대중교통이 실패해도 택시는 반환한다")
    void estimatedTravelTimePartialWhenTransitFails() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "우리집", "latitude", latitude, "longitude", longitude));
        when(kakaoTransitApiClient.getRoutes(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenThrow(new com.jigmnnaga.application.exception.BusinessException(
                        com.jigmnnaga.application.exception.ErrorCode.TRANSIT_ROUTE_FAILED));
        givenTaxiRoute(600);

        perform(get(appointmentPath(appointment) + "/travel/estimated-time"), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.options.length()").value(1))
                .andExpect(jsonPath("$.data.options[0].mode").value("TAXI"));
    }

    @Test
    @DisplayName("기존 GET /travel/options는 현재 위치 파라미터 기반으로 동일하게 동작한다 (회귀)")
    void travelOptionsRegression() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        givenTransitRoutes(
                transitRoute("BUS", 1190, List.<String[]>of(new String[]{"BUS", "1190", "341"})));
        givenTaxiRoute(900);

        JsonNode data = data(getOptions(appointment, host).andExpect(status().isOk()));

        assertThat(data.get("destinationName").asString()).isEqualTo("강남역 카페거리");
        assertThat(data.get("options")).hasSize(2);
        assertThat(data.get("options").get(0).get("mode").asString()).isEqualTo("BUS");
    }

    @Test
    @DisplayName("이동수단을 선택하면 내 이동수단과 멤버 이동수단에 반영되고, 참여자가 아니면 선택할 수 없다")
    void selectTravelMode() throws Exception {
        Member host = createMember("태양");
        Member member = createMember("태희");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);
        String path = appointmentPath(appointment) + "/travel/mode";

        perform(put(path), member, Map.of("mode", "BUS", "durationMinutes", 20)).andExpect(status().isOk());

        perform(get(appointmentPath(appointment)), member).andExpect(jsonPath("$.data.myTravelMode").value("BUS"));
        perform(get(appointmentPath(appointment)), host)
                .andExpect(jsonPath("$.data.myTravelMode").isEmpty())
                .andExpect(jsonPath("$.data.members[1].travelMode").value("BUS"));
        perform(put(path), outsider, Map.of("mode", "BUS", "durationMinutes", 20)).andExpect(status().isForbidden());
        perform(put(path), member, Map.of("mode", "BUS", "durationMinutes", 0)).andExpect(status().isBadRequest());
    }

    // ── 출발하기 API 테스트 ───────────────────────────────────────────────────

    @Test
    @DisplayName("확정된 약속의 참여자는 출발하기를 요청할 수 있다")
    void departSuccess() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        depart(appointment, host).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("출발했습니다."))
                .andExpect(jsonPath("$.data").isEmpty());
        verify(kakaoMobilityApiClient, never()).getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble());
        verify(kakaoTransitApiClient, never()).getRoutes(anyDouble(), anyDouble(), anyDouble(), anyDouble());
    }

    @Test
    @DisplayName("현재 좌표로 택시 예상 소요 시간과 서버 계산 시각을 응답한다 (이동수단 미선택)")
    void departWithCurrentCoordinates() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        givenTaxiRoute(601);

        JsonNode result = data(perform(post(appointmentPath(appointment) + "/travel/departure"), host,
                Map.of("latitude", latitude, "longitude", longitude)).andExpect(status().isOk()));
        assertThat(result.get("durationMinutes").asInt()).isEqualTo(11);
        LocalDateTime calculatedAt = LocalDateTime.parse(result.get("calculatedAt").asString());
        assertThat(LocalDateTime.parse(result.get("estimatedArrivalTime").asString()))
                .isEqualTo(calculatedAt.plusMinutes(11));
        verify(kakaoMobilityApiClient).getCarRoute(eq(longitude), eq(latitude), eq(127.0276), eq(37.4979));
    }

    @Test
    @DisplayName("선택된 버스 이동수단의 현재 위치 기준 최단 경로를 계산하고 기존 선택 시간과 구분한다")
    void departUsesSelectedBusRoute() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        perform(put(appointmentPath(appointment) + "/travel/mode"), host,
                Map.of("mode", "BUS", "durationMinutes", 40)).andExpect(status().isOk());
        givenTransitRoutes(
                transitRoute("BUS", 1200, List.of(new String[]{"WALKING", "300"}, new String[]{"BUS", "900", "360"})),
                transitRoute("BUS", 601, List.of(new String[]{"WALKING", "300"}, new String[]{"BUS", "301", "341"})),
                transitRoute("BUS_AND_SUBWAY", 300, List.of(new String[]{"SUBWAY", "150", "2호선"}, new String[]{"BUS", "150", "360"})));

        perform(post(appointmentPath(appointment) + "/travel/departure"), host,
                Map.of("latitude", latitude, "longitude", longitude))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.durationMinutes").value(11));
        verify(kakaoTransitApiClient).getRoutes(eq(longitude), eq(latitude), eq(127.0276), eq(37.4979));
        verify(kakaoMobilityApiClient, never()).getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble());
    }

    @Test
    @DisplayName("잘못된 현재 좌표는 출발 상태를 변경하지 않는다")
    void departRejectsInvalidCoordinates() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        String path = appointmentPath(appointment) + "/travel/departure";
        perform(post(path), host, Map.of("latitude", 91, "longitude", longitude)).andExpect(status().isBadRequest());
        perform(post(path), host, Map.of("latitude", latitude, "longitude", 181)).andExpect(status().isBadRequest());
        perform(post(path), host, Map.of("latitude", latitude)).andExpect(status().isBadRequest());
        perform(post(path), host, Map.of()).andExpect(status().isBadRequest());
        // validation 오류 후 정상 출발 가능
        depart(appointment, host).andExpect(status().isOk());
    }

    @Test
    @DisplayName("경로 조회 실패 시에도 출발 상태는 저장되고 예상 시간 필드는 null이다")
    void departWithoutAvailableRoute() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        when(kakaoMobilityApiClient.getCarRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.empty());
        perform(post(appointmentPath(appointment) + "/travel/departure"), host,
                Map.of("latitude", latitude, "longitude", longitude))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.durationMinutes").isEmpty())
                .andExpect(jsonPath("$.data.estimatedArrivalTime").isEmpty())
                .andExpect(jsonPath("$.data.calculatedAt").isEmpty());
        depart(appointment, host).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("출발 후 DB의 departureStatus가 DEPARTED로 저장된다")
    void departSavesDepartedStatus() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        depart(appointment, host).andExpect(status().isOk());

        DepartureStatus saved = transactionTemplate.execute(tx ->
                appointmentParticipantRepository
                        .findByAppointmentIdAndMemberId(appointment.id(), host.getId())
                        .orElseThrow()
                        .getDepartureStatus()
        );
        assertThat(saved).isEqualTo(DepartureStatus.DEPARTED);
    }

    @Test
    @DisplayName("출발하면 다른 참여자의 약속 상세 멤버 현황에 출발 상태가 보이고, 출발 이벤트가 브로드캐스트된다")
    void departIsVisibleToOtherMembers() throws Exception {
        Member host = createMember("선아");
        Member member = createMember("주희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);

        perform(get(appointmentPath(appointment)), member)
                .andExpect(jsonPath("$.data.members[0].departureStatus").value("BEFORE_DEPARTURE"))
                .andExpect(jsonPath("$.data.myDepartureStatus").value("BEFORE_DEPARTURE"));

        depart(appointment, host).andExpect(status().isOk());

        perform(get(appointmentPath(appointment)), member)
                .andExpect(jsonPath("$.data.members[0].memberId").value(host.getId()))
                .andExpect(jsonPath("$.data.members[0].departureStatus").value("DEPARTED"))
                .andExpect(jsonPath("$.data.members[1].departureStatus").value("BEFORE_DEPARTURE"))
                .andExpect(jsonPath("$.data.myDepartureStatus").value("BEFORE_DEPARTURE"));
        verify(messagingTemplate).convertAndSend(
                eq("/sub/appointments/" + appointment.id() + "/departure"),
                argThat((Object payload) -> payload instanceof DepartureBroadcastResponse response
                        && response.memberId().equals(host.getId())
                        && response.departedAt() != null));
    }

    @Test
    @DisplayName("출발 후 약속 상세로 이동 중 화면을 복원할 수 있도록 내 출발 시각·이동 시간·출발 위치를 내려준다")
    void detailRestoresMyTravelAfterDeparture() throws Exception {
        Member host = createMember("선아");
        Member member = createMember("주희");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);

        perform(get(appointmentPath(appointment)), member)
                .andExpect(jsonPath("$.data.myDepartedAt").isEmpty())
                .andExpect(jsonPath("$.data.myTravelDurationMinutes").isEmpty())
                .andExpect(jsonPath("$.data.myDepartureLocation").isEmpty());

        perform(put(appointmentPath(appointment) + "/travel/departure-location"), member,
                Map.of("name", "우리집", "latitude", latitude, "longitude", longitude)).andExpect(status().isOk());
        perform(put(appointmentPath(appointment) + "/travel/mode"), member,
                Map.of("mode", "BUS", "durationMinutes", 25)).andExpect(status().isOk());
        depart(appointment, member).andExpect(status().isOk());

        perform(get(appointmentPath(appointment)), member)
                .andExpect(jsonPath("$.data.myDepartureStatus").value("DEPARTED"))
                .andExpect(jsonPath("$.data.myDepartedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.myTravelMode").value("BUS"))
                .andExpect(jsonPath("$.data.myTravelDurationMinutes").value(25))
                .andExpect(jsonPath("$.data.myDepartureLocation.name").value("우리집"))
                .andExpect(jsonPath("$.data.myDepartureLocation.latitude").value(closeTo(latitude, 1e-6)))
                .andExpect(jsonPath("$.data.myDepartureLocation.longitude").value(closeTo(longitude, 1e-6)));

        // 다른 참여자에게도 멤버 현황의 출발 시각이 보이고, 출발하지 않은 멤버는 null이다
        perform(get(appointmentPath(appointment)), host)
                .andExpect(jsonPath("$.data.myDepartedAt").isEmpty())
                .andExpect(jsonPath("$.data.members[0].departedAt").isEmpty())
                .andExpect(jsonPath("$.data.members[1].memberId").value(member.getId()))
                .andExpect(jsonPath("$.data.members[1].departedAt").isNotEmpty());

        // 출발 후에도 등록된 출발 위치 기준 예상 이동시간 조회는 그대로 동작한다
        givenTransitRoutes();
        givenTaxiRoute(900);
        perform(get(appointmentPath(appointment) + "/travel/estimated-time"), member).andExpect(status().isOk());
    }

    @Test
    @DisplayName("이미 출발한 참여자가 출발하기를 다시 요청하면 409를 반환한다")
    void departDuplicate() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host).andExpect(status().isOk());

        depart(appointment, host).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("이미 도착한 참여자가 출발하기를 요청하면 409를 반환한다")
    void departWhenAlreadyArrived() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        transactionTemplate.executeWithoutResult(tx ->
                appointmentParticipantRepository
                        .findByAppointmentIdAndMemberId(appointment.id(), host.getId())
                        .ifPresent(p -> {
                            p.depart(LocalDateTime.now());
                            p.arrive(LocalDateTime.now());
                        })
        );

        depart(appointment, host).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("약속에 참여하지 않은 멤버의 출발 요청은 403을 반환한다")
    void departByNonParticipant() throws Exception {
        Member host = createMember("태양");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);

        depart(appointment, outsider).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("약속이 확정되지 않은 경우 출발 요청은 400을 반환한다")
    void departWhenAppointmentNotConfirmed() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = createAppointment(host);

        depart(appointment, host).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("취소된 약속에서 출발 요청은 400을 반환한다")
    void departWhenAppointmentCanceled() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        perform(post(appointmentPath(appointment) + "/cancel"), host).andExpect(status().isOk());

        depart(appointment, host).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("인증 없이 출발 요청하면 401을 반환한다")
    void departWithoutAuth() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(post(appointmentPath(appointment) + "/travel/departure"), null)
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("약속 시간이 지났더라도 출발 요청은 허용된다")
    void departAfterAppointmentTimePassed() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        transactionTemplate.executeWithoutResult(tx -> {
            Appointment appt = appointmentRepository.findById(appointment.id()).orElseThrow();
            appt.confirmDateTime(LocalDate.now().minusDays(1), LocalTime.of(10, 0));
        });

        depart(appointment, host).andExpect(status().isOk());
    }

    @Test
    @DisplayName("출발 후에도 기존 이동수단 후보 조회 API는 정상 동작한다 (회귀)")
    void travelOptionsAfterDepartureRegression() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        givenTransitRoutes(
                transitRoute("BUS", 1190, List.<String[]>of(new String[]{"BUS", "1190", "341"})));
        givenTaxiRoute(900);
        depart(appointment, host).andExpect(status().isOk());

        getOptions(appointment, host).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.destinationName").value("강남역 카페거리"));
    }

    // ── 도착하기 API 테스트 ───────────────────────────────────────────────────

    private ResultActions arrive(CreatedAppointment appointment, Member member) throws Exception {
        return perform(post(appointmentPath(appointment) + "/travel/arrival"), member);
    }

    @Test
    @DisplayName("도착하기 API는 비활성화 — 도착 확인 요청 API를 사용해야 하며 400을 반환한다")
    void arriveSuccess() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host).andExpect(status().isOk());

        arrive(appointment, host)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("도착하기 API 비활성화 후 departureStatus가 ARRIVED로 변경되지 않는다")
    void arrivalSavesArrivedStatus() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host).andExpect(status().isOk());
        arrive(appointment, host).andExpect(status().isBadRequest());

        DepartureStatus saved = transactionTemplate.execute(tx ->
                appointmentParticipantRepository
                        .findByAppointmentIdAndMemberId(appointment.id(), host.getId())
                        .orElseThrow()
                        .getDepartureStatus()
        );
        assertThat(saved).isEqualTo(DepartureStatus.DEPARTED);
    }

    @Test
    @DisplayName("인증 없이 도착 요청하면 401을 반환한다")
    void arriveWithoutAuth() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(post(appointmentPath(appointment) + "/travel/arrival"), null)
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("약속에 참여하지 않은 멤버의 도착 요청은 403을 반환한다")
    void arriveByNonParticipant() throws Exception {
        Member host = createMember("태양");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host).andExpect(status().isOk());

        arrive(appointment, outsider).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("초대를 수락하지 않은(PENDING) 참여자의 도착 요청은 403을 반환한다")
    void arriveByNonAcceptedParticipant() throws Exception {
        Member host = createMember("태양");
        Member pending = createMember("대기자");
        CreatedAppointment appointment = confirmedAppointment(host);
        // pending 멤버는 초대만 생성되고 수락하지 않은 상태 (PENDING)
        // accept()를 호출하지 않으면 ACCEPTED 상태가 아니므로 403

        arrive(appointment, pending).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("약속이 확정되지 않은 경우 도착 요청은 400을 반환한다")
    void arriveWhenAppointmentNotConfirmed() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = createAppointment(host);

        arrive(appointment, host).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("취소된 약속에서 도착 요청은 400을 반환한다")
    void arriveWhenAppointmentCanceled() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host).andExpect(status().isOk());
        perform(post(appointmentPath(appointment) + "/cancel"), host).andExpect(status().isOk());

        arrive(appointment, host).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("BEFORE_DEPARTURE 상태에서 도착 요청하면 400을 반환한다")
    void arriveBeforeDeparture() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        // 출발하기 없이 바로 도착 요청

        arrive(appointment, host).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("도착하기 API는 비활성화 — 반복 요청도 모두 400을 반환한다")
    void arriveDuplicate() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host).andExpect(status().isOk());
        arrive(appointment, host).andExpect(status().isBadRequest());

        arrive(appointment, host).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GPS 도착 이후 도착하기 API 호출도 400을 반환한다 (비활성화)")
    void arriveAfterAutoArrival() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        // DB를 직접 ARRIVED로 설정해 자동 도착 완료 상황 시뮬레이션
        transactionTemplate.executeWithoutResult(tx ->
                appointmentParticipantRepository
                        .findByAppointmentIdAndMemberId(appointment.id(), host.getId())
                        .ifPresent(p -> {
                            p.depart(LocalDateTime.now());
                            p.arrive(LocalDateTime.now());
                        })
        );

        arrive(appointment, host).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("기존 출발하기 API는 도착하기 API 추가 후에도 정상 동작한다 (회귀)")
    void departureRegressionAfterArrivalImpl() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        depart(appointment, host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("출발했습니다."));
    }

    // ── 출발 위치 변경 시 이동 정보 초기화 ────────────────────────────────────

    @Test
    @DisplayName("출발 위치를 최초 등록하면 200을 반환하고 위치가 저장된다")
    void registerDepartureLocation_firstTime_success() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "강남역", "latitude", latitude, "longitude", longitude))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("강남역"))
                .andExpect(jsonPath("$.data.latitude").isNumber())
                .andExpect(jsonPath("$.data.longitude").isNumber());
    }

    @Test
    @DisplayName("동일 좌표로 재등록하면 기존 이동수단이 그대로 유지된다")
    void registerDepartureLocation_sameCoordinates_travelModeRetained() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        // 위치 최초 등록
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "강남역", "latitude", latitude, "longitude", longitude));
        // 이동수단 선택
        perform(put(appointmentPath(appointment) + "/travel/mode"), host,
                Map.of("mode", "BUS", "durationMinutes", 20));
        // 동일 좌표로 재등록 (이름만 변경)
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "강남역 2번 출구", "latitude", latitude, "longitude", longitude));

        // 이동수단 유지 확인
        perform(get(appointmentPath(appointment)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.myTravelMode").value("BUS"));
    }

    @Test
    @DisplayName("다른 좌표로 출발 위치를 변경하면 이동수단이 초기화된다")
    void registerDepartureLocation_differentCoordinates_travelModeReset() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        // 위치 최초 등록 + 이동수단 선택
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "강남역", "latitude", latitude, "longitude", longitude));
        perform(put(appointmentPath(appointment) + "/travel/mode"), host,
                Map.of("mode", "SUBWAY", "durationMinutes", 30));

        // 다른 좌표로 출발 위치 변경
        double newLatitude = 37.5665;
        double newLongitude = 126.9780;
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "서울시청", "latitude", newLatitude, "longitude", newLongitude));

        // 이동수단 초기화 확인
        perform(get(appointmentPath(appointment)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.myTravelMode").isEmpty());
    }

    @Test
    @DisplayName("좌표 변경 후 예상 이동시간을 조회하면 departureTime이 null이다")
    void registerDepartureLocation_differentCoordinates_departureTimeBecomesNull() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        givenTransitRoutes(
                transitRoute("BUS", 1200, List.<String[]>of(new String[]{"BUS", "1200", "341"})));
        givenTaxiRoute(900);

        // 위치 최초 등록 + 이동수단 선택
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "강남역", "latitude", latitude, "longitude", longitude));
        perform(put(appointmentPath(appointment) + "/travel/mode"), host,
                Map.of("mode", "BUS", "durationMinutes", 20));

        // 다른 좌표로 변경 → travelMode null → departureTime null
        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "서울시청", "latitude", 37.5665, "longitude", 126.9780));

        perform(get(appointmentPath(appointment) + "/travel/estimated-time"), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departureTime").doesNotExist())
                .andExpect(jsonPath("$.data.myTravelMode").doesNotExist());
    }

    @Test
    @DisplayName("DEPARTED 상태에서 출발 위치 변경을 시도하면 409를 반환한다")
    void registerDepartureLocation_whenDeparted_returns409() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);

        depart(appointment, host).andExpect(status().isOk());

        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "서울시청", "latitude", 37.5665, "longitude", 126.9780))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("ARRIVED 상태에서 출발 위치 변경을 시도하면 409를 반환한다")
    void registerDepartureLocation_whenArrived_returns409() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host).andExpect(status().isOk());
        // 수동 도착 API는 비활성화 — DB 직접 조작으로 ARRIVED 상태 설정
        transactionTemplate.executeWithoutResult(tx -> {
            var participant = appointmentParticipantRepository
                    .findByAppointmentIdAndMemberId(appointment.id(), host.getId())
                    .orElseThrow();
            participant.arrive(LocalDateTime.now(ZoneId.of("Asia/Seoul")));
        });

        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "서울시청", "latitude", 37.5665, "longitude", 126.9780))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("기존 출발 위치 등록 API는 변경 없이 정상 동작한다 (회귀)")
    void registerDepartureLocation_regression() throws Exception {
        Member host = createMember("태양");
        CreatedAppointment appointment = confirmedAppointment(host);
        givenTransitRoutes(
                transitRoute("BUS", 1190, List.<String[]>of(new String[]{"BUS", "480", "341"})));
        givenTaxiRoute(900);

        perform(put(appointmentPath(appointment) + "/travel/departure-location"), host,
                Map.of("name", "우리집", "latitude", latitude, "longitude", longitude))
                .andExpect(status().isOk());

        perform(get(appointmentPath(appointment) + "/travel/estimated-time"), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.destinationName").value("강남역 카페거리"));
    }

    // ── 출발·도착 알림 발행 테스트 ────────────────────────────────────────────

    private List<String> receivedNotifNicknames(long appointmentId, NotificationType type) {
        return transactionTemplate.execute(status ->
                notificationRepository.findAll().stream()
                        .filter(n -> Long.valueOf(appointmentId).equals(n.getAppointmentId()))
                        .filter(n -> n.getType() == type)
                        .map(n -> n.getMember().getNickname())
                        .sorted()
                        .toList()
        );
    }

    @Test
    @DisplayName("출발 성공 시 다른 ACCEPTED+ATTENDING 참여자에게 DEPARTED 알림이 발행된다")
    void depart_success_notifPublished() throws Exception {
        Member host = createMember("출발자");
        Member member = createMember("수신자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);

        // 수신자를 ATTENDING으로 설정
        transactionTemplate.executeWithoutResult(tx -> {
            Appointment appt = appointmentRepository.findById(appointment.id()).orElseThrow();
            appt.findAcceptedParticipant(member.getId()).orElseThrow()
                    .respondAttendance(com.jigmnnaga.domain.entity.AttendanceStatus.ATTENDING);
        });

        depart(appointment, host).andExpect(status().isOk());

        // ATTENDING 수신자가 알림을 받는다
        List<String> recipients = receivedNotifNicknames(appointment.id(), NotificationType.DEPARTED);
        assertThat(recipients).containsExactly("수신자");
    }

    @Test
    @DisplayName("이미 출발한 참여자가 중복 출발 요청 시 409를 반환하고 알림이 추가 발행되지 않는다")
    void depart_whenAlreadyDeparted_returns409_noAdditionalNotif() throws Exception {
        Member host = createMember("출발자");
        Member member = createMember("수신자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);

        transactionTemplate.executeWithoutResult(tx -> {
            Appointment appt = appointmentRepository.findById(appointment.id()).orElseThrow();
            appt.findAcceptedParticipant(member.getId()).orElseThrow()
                    .respondAttendance(com.jigmnnaga.domain.entity.AttendanceStatus.ATTENDING);
        });

        // 첫 번째 출발 성공
        depart(appointment, host).andExpect(status().isOk());
        List<String> afterFirst = receivedNotifNicknames(appointment.id(), NotificationType.DEPARTED);

        // 두 번째 출발 시도 → 409
        depart(appointment, host).andExpect(status().isConflict());

        // 알림 수가 늘어나지 않아야 함
        List<String> afterSecond = receivedNotifNicknames(appointment.id(), NotificationType.DEPARTED);
        assertThat(afterSecond).hasSameSizeAs(afterFirst);
    }

    @Test
    @DisplayName("도착하기 API 비활성화 — ARRIVED 알림이 발행되지 않는다")
    void arrive_manual_success_notifPublished() throws Exception {
        Member host = createMember("도착자");
        Member member = createMember("수신자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);

        transactionTemplate.executeWithoutResult(tx -> {
            Appointment appt = appointmentRepository.findById(appointment.id()).orElseThrow();
            appt.findAcceptedParticipant(member.getId()).orElseThrow()
                    .respondAttendance(com.jigmnnaga.domain.entity.AttendanceStatus.ATTENDING);
        });

        depart(appointment, host).andExpect(status().isOk());
        arrive(appointment, host).andExpect(status().isBadRequest());

        // 도착하기 API 비활성화로 ARRIVED 알림이 발행되지 않아야 한다
        List<String> recipients = receivedNotifNicknames(appointment.id(), NotificationType.ARRIVED);
        assertThat(recipients).isEmpty();
    }

    @Test
    @DisplayName("도착하기 API는 비활성화 — 반복 요청 모두 400이고 알림이 발행되지 않는다")
    void arrive_whenAlreadyArrived_returns409_noAdditionalNotif() throws Exception {
        Member host = createMember("도착자");
        Member member = createMember("수신자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, member);

        transactionTemplate.executeWithoutResult(tx -> {
            Appointment appt = appointmentRepository.findById(appointment.id()).orElseThrow();
            appt.findAcceptedParticipant(member.getId()).orElseThrow()
                    .respondAttendance(com.jigmnnaga.domain.entity.AttendanceStatus.ATTENDING);
        });

        depart(appointment, host).andExpect(status().isOk());
        arrive(appointment, host).andExpect(status().isBadRequest());
        arrive(appointment, host).andExpect(status().isBadRequest());

        List<String> notifications = receivedNotifNicknames(appointment.id(), NotificationType.ARRIVED);
        assertThat(notifications).isEmpty();
    }
}
