package com.jigmnnaga.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.entity.ChatMessageType;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.domain.entity.NotificationType;
import com.jigmnnaga.domain.repository.AppointmentParticipantRepository;
import com.jigmnnaga.domain.repository.ArrivalApprovalRequestRepository;
import com.jigmnnaga.domain.repository.ChatMessageRepository;
import com.jigmnnaga.domain.repository.NotificationRepository;
import com.jigmnnaga.support.IntegrationTestSupport;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 수동 도착 확인 요청·승인·거절·취소·조회 REST API 통합 테스트.
 */
class ArrivalApprovalIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private ArrivalApprovalRequestRepository arrivalApprovalRequestRepository;

    @Autowired
    private AppointmentParticipantRepository appointmentParticipantRepository;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    private static final String BASE_PATH_SUFFIX = "/arrival-approvals";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    // ── 공통 헬퍼 ─────────────────────────────────────────────────────────────

    private CreatedAppointment confirmedAppointment(Member host) throws Exception {
        CreatedAppointment appointment = createAppointment(host);
        perform(put(appointmentPath(appointment) + "/confirmation/date-time"), host,
                Map.of("date", daysLater(10).toString(), "time", "15:00"));
        perform(put(appointmentPath(appointment) + "/confirmation/location"), host, Map.of(
                "locationId", appointment.locationIds().getFirst(),
                "detailPlace", Map.of("placeName", "강남역 카페거리", "latitude", 37.4979, "longitude", 127.0276)));
        perform(post(appointmentPath(appointment) + "/confirmation"), host);
        return appointment;
    }

    private void depart(CreatedAppointment appointment, Member member) throws Exception {
        perform(post(appointmentPath(appointment) + "/travel/departure"), member);
    }

    /** 직접 DB 조작으로 participant를 ARRIVED 상태로 전환 (travel/arrival API 비활성화 대응) */
    private void arrive(CreatedAppointment appointment, Member member) {
        transactionTemplate.executeWithoutResult(tx -> {
            var participant = appointmentParticipantRepository
                    .findByAppointmentIdAndMemberId(appointment.id(), member.getId())
                    .orElseThrow();
            participant.arrive(LocalDateTime.now(SEOUL));
        });
    }

    /** 약속 확정일을 오늘(Seoul 기준)로 설정한 약속 생성·확정 헬퍼. CORRECTION 테스트용. */
    private CreatedAppointment confirmedTodayAppointment(Member host) throws Exception {
        LocalDate today = LocalDate.now(SEOUL);
        Map<String, Object> req = new HashMap<>();
        req.put("title", "오늘 약속");
        req.put("dateSelectionType", "SINGLE");
        req.put("candidateDates", List.of(today.toString()));
        req.put("candidateLocations", List.of(location("강남역"), location("잠실역")));
        req.put("responseDeadline", today + "T23:59:00");
        CreatedAppointment appointment = createAppointment(host, req);
        perform(put(appointmentPath(appointment) + "/confirmation/date-time"), host,
                Map.of("date", today.toString(), "time", "23:59"));
        perform(put(appointmentPath(appointment) + "/confirmation/location"), host, Map.of(
                "locationId", appointment.locationIds().getFirst(),
                "detailPlace", Map.of("placeName", "강남역 카페거리", "latitude", 37.4979, "longitude", 127.0276)));
        perform(post(appointmentPath(appointment) + "/confirmation"), host);
        return appointment;
    }

    private ResultActions createApproval(CreatedAppointment appointment, Member requester,
                                         ArrivalApprovalType type) throws Exception {
        return perform(post(appointmentPath(appointment) + BASE_PATH_SUFFIX), requester,
                Map.of("type", type.name()));
    }

    /** CORRECTION 전용 — targetMemberId, proposedArrivedAt 포함. */
    private Long createCorrectionAndGetId(CreatedAppointment appointment, Member requester,
                                          Long targetMemberId, LocalDateTime proposedArrivedAt) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("type", ArrivalApprovalType.CORRECTION.name());
        body.put("targetMemberId", targetMemberId);
        body.put("proposedArrivedAt", proposedArrivedAt.toString());
        return data(perform(post(appointmentPath(appointment) + BASE_PATH_SUFFIX), requester, body)
                .andExpect(status().isOk()))
                .get("approvalId").asLong();
    }

    private Long createApprovalAndGetId(CreatedAppointment appointment, Member requester,
                                        ArrivalApprovalType type) throws Exception {
        return data(createApproval(appointment, requester, type)
                .andExpect(status().isOk()))
                .get("approvalId").asLong();
    }

    private ResultActions approveRequest(CreatedAppointment appointment, Member approver,
                                          Long approvalId, LocalDateTime arrivedAt) throws Exception {
        Map<String, Object> body = new HashMap<>();
        if (arrivedAt != null) {
            body.put("arrivedAt", arrivedAt.toString());
        }
        return perform(post(approvalPath(appointment, approvalId) + "/approve"), approver, body);
    }

    private ResultActions rejectRequest(CreatedAppointment appointment, Member rejecter,
                                         Long approvalId) throws Exception {
        return perform(post(approvalPath(appointment, approvalId) + "/reject"), rejecter);
    }

    private ResultActions cancelRequest(CreatedAppointment appointment, Member requester,
                                         Long approvalId) throws Exception {
        return perform(delete(approvalPath(appointment, approvalId)), requester);
    }

    private String approvalPath(CreatedAppointment appointment, Long approvalId) {
        return appointmentPath(appointment) + BASE_PATH_SUFFIX + "/" + approvalId;
    }

    // ── POST /arrival-approvals (생성) ────────────────────────────────────────

    @Test
    @DisplayName("DEPARTED 참여자는 ARRIVAL 타입 요청을 생성할 수 있다")
    void createArrivalApproval_departed_arrival_success() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        createApproval(appointment, host, ArrivalApprovalType.ARRIVAL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approvalId").isNumber())
                .andExpect(jsonPath("$.message").value("도착 확인 요청을 전송했습니다."));
    }

    @Test
    @DisplayName("ARRIVED 참여자는 CORRECTION 타입 요청을 생성할 수 있다")
    void createArrivalApproval_arrived_correction_success() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        // CORRECTION: proposedArrivedAt은 약속 당일(오늘)이어야 하므로 today-confirmed 약속 사용
        CreatedAppointment appointment = confirmedTodayAppointment(host);
        accept(appointment, other);
        depart(appointment, host);
        arrive(appointment, host);

        LocalDateTime proposed = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.SECONDS);
        createCorrectionAndGetId(appointment, host, host.getId(), proposed);
        // createCorrectionAndGetId 내부에서 status().isOk() 를 검증함
    }

    @Test
    @DisplayName("약속에 참여하지 않은 멤버의 도착 확인 요청은 403을 반환한다")
    void createArrivalApproval_nonParticipant_returns403() throws Exception {
        Member host = createMember("방장");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);

        createApproval(appointment, outsider, ArrivalApprovalType.ARRIVAL)
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("취소된 약속에서 도착 확인 요청하면 400을 반환한다")
    void createArrivalApproval_canceledAppointment_returns400() throws Exception {
        Member host = createMember("방장");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);
        perform(post(appointmentPath(appointment) + "/cancel"), host);

        createApproval(appointment, host, ArrivalApprovalType.ARRIVAL)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("약속이 확정되지 않은 경우 도착 확인 요청하면 400을 반환한다")
    void createArrivalApproval_notConfirmed_returns400() throws Exception {
        Member host = createMember("방장");
        Member other = createMember("참여자");
        CreatedAppointment appointment = createAppointment(host);
        accept(appointment, other);

        createApproval(appointment, host, ArrivalApprovalType.ARRIVAL)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("BEFORE_DEPARTURE 상태에서 ARRIVAL 요청하면 400을 반환한다")
    void createArrivalApproval_beforeDeparture_returns400() throws Exception {
        Member host = createMember("방장");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);

        createApproval(appointment, host, ArrivalApprovalType.ARRIVAL)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("ARRIVED 상태에서 ARRIVAL 요청하면 409를 반환한다")
    void createArrivalApproval_alreadyArrived_returns409() throws Exception {
        Member host = createMember("방장");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);
        arrive(appointment, host);

        createApproval(appointment, host, ArrivalApprovalType.ARRIVAL)
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("DEPARTED 상태에서 CORRECTION 요청하면 400을 반환한다")
    void createArrivalApproval_departed_correction_returns400() throws Exception {
        Member host = createMember("방장");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        createApproval(appointment, host, ArrivalApprovalType.CORRECTION)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("같은 타입의 PENDING 요청이 이미 있으면 409를 반환한다")
    void createArrivalApproval_duplicatePending_returns409() throws Exception {
        Member host = createMember("방장");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        createApproval(appointment, host, ArrivalApprovalType.ARRIVAL)
                .andExpect(status().isOk());

        createApproval(appointment, host, ArrivalApprovalType.ARRIVAL)
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("승인 가능한 다른 참여자가 없으면 400을 반환한다")
    void createArrivalApproval_noApprover_returns400() throws Exception {
        Member host = createMember("방장");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        createApproval(appointment, host, ArrivalApprovalType.ARRIVAL)
                .andExpect(status().isBadRequest());
    }

    // ── POST /{approvalId}/approve (승인) ─────────────────────────────────────

    @Test
    @DisplayName("ARRIVAL 타입 요청을 승인하면 요청자의 departureStatus가 ARRIVED로 전이된다")
    void approveArrival_arrival_departureStatusBecomesArrived() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime arrivedAt = LocalDateTime.now(SEOUL).minusMinutes(2).withNano(0);

        approveRequest(appointment, approver, approvalId, arrivedAt)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("도착을 확인했습니다."));

        DepartureStatus saved = transactionTemplate.execute(tx ->
                appointmentParticipantRepository
                        .findByAppointmentIdAndMemberId(appointment.id(), host.getId())
                        .orElseThrow()
                        .getDepartureStatus()
        );
        assertThat(saved).isEqualTo(DepartureStatus.ARRIVED);
    }

    @Test
    @DisplayName("CORRECTION 타입 요청 승인 시 proposedArrivedAt 으로 arrivedAt 이 보정된다")
    void approveArrival_correction_arrivedAtCorrected() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        // CORRECTION: proposedArrivedAt 이 약속 당일이어야 하므로 today-confirmed 약속 사용
        CreatedAppointment appointment = confirmedTodayAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);
        arrive(appointment, host);

        // proposedArrivedAt 을 생성 시 지정 (오늘, 현재 이전)
        LocalDateTime proposedArrivedAt = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.SECONDS);
        Long approvalId = createCorrectionAndGetId(appointment, host, host.getId(), proposedArrivedAt);

        approveRequest(appointment, approver, approvalId, null)
                .andExpect(status().isOk());

        LocalDateTime savedArrivedAt = transactionTemplate.execute(tx ->
                appointmentParticipantRepository
                        .findByAppointmentIdAndMemberId(appointment.id(), host.getId())
                        .orElseThrow()
                        .getArrivedAt()
        );
        assertThat(savedArrivedAt.truncatedTo(ChronoUnit.SECONDS)).isEqualTo(proposedArrivedAt);
    }

    @Test
    @DisplayName("요청자 본인이 승인하면 403을 반환한다")
    void approveArrival_selfApprove_returns403() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime arrivedAt = LocalDateTime.now().minusMinutes(2).withNano(0);

        approveRequest(appointment, host, approvalId, arrivedAt)
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("약속 비참여자가 승인하면 403을 반환한다")
    void approveArrival_nonParticipant_returns403() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime arrivedAt = LocalDateTime.now().minusMinutes(2).withNano(0);

        approveRequest(appointment, outsider, approvalId, arrivedAt)
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("arrivedAt이 요청 시각 10분 이전이면 400을 반환한다")
    void approveArrival_arrivedAtTooEarly_returns400() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime tooEarlyArrivedAt = LocalDateTime.now().minusMinutes(20).withNano(0);

        approveRequest(appointment, approver, approvalId, tooEarlyArrivedAt)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("arrivedAt이 현재 시각 이후이면 400을 반환한다")
    void approveArrival_arrivedAtInFuture_returns400() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime futureArrivedAt = LocalDateTime.now().plusMinutes(5).withNano(0);

        approveRequest(appointment, approver, approvalId, futureArrivedAt)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("이미 승인된 요청에 재승인하면 409를 반환한다")
    void approveArrival_alreadyApproved_returns409() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime arrivedAt = LocalDateTime.now(SEOUL).minusMinutes(2).withNano(0);

        approveRequest(appointment, approver, approvalId, arrivedAt).andExpect(status().isOk());
        approveRequest(appointment, approver, approvalId, arrivedAt).andExpect(status().isConflict());
    }

    // ── POST /{approvalId}/reject (거절) ──────────────────────────────────────

    @Test
    @DisplayName("거절 성공 시 요청 상태가 REJECTED로 변경된다")
    void rejectArrival_success_statusBecomesRejected() throws Exception {
        Member host = createMember("도착자");
        Member rejecter = createMember("거절자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, rejecter);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        rejectRequest(appointment, rejecter, approvalId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("도착 확인 요청을 거절했습니다."));

        ArrivalApprovalStatus saved = transactionTemplate.execute(tx ->
                arrivalApprovalRequestRepository.findById(approvalId).orElseThrow().getStatus()
        );
        assertThat(saved).isEqualTo(ArrivalApprovalStatus.REJECTED);
    }

    @Test
    @DisplayName("요청자 본인이 거절하면 403을 반환한다")
    void rejectArrival_selfReject_returns403() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        rejectRequest(appointment, host, approvalId)
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("이미 처리된 요청을 거절하면 409를 반환한다")
    void rejectArrival_alreadyProcessed_returns409() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        rejectRequest(appointment, other, approvalId).andExpect(status().isOk());
        rejectRequest(appointment, other, approvalId).andExpect(status().isConflict());
    }

    // ── DELETE /{approvalId} (취소) ───────────────────────────────────────────

    @Test
    @DisplayName("요청자 본인이 PENDING 요청을 취소하면 상태가 CANCELLED로 변경된다")
    void cancelArrival_success_statusBecomesCancelled() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        cancelRequest(appointment, host, approvalId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("도착 확인 요청을 취소했습니다."));

        ArrivalApprovalStatus saved = transactionTemplate.execute(tx ->
                arrivalApprovalRequestRepository.findById(approvalId).orElseThrow().getStatus()
        );
        assertThat(saved).isEqualTo(ArrivalApprovalStatus.CANCELLED);
    }

    @Test
    @DisplayName("타인이 요청을 취소하려 하면 403을 반환한다")
    void cancelArrival_notRequester_returns403() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        cancelRequest(appointment, other, approvalId)
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("이미 처리된 요청을 취소하려 하면 409를 반환한다")
    void cancelArrival_alreadyProcessed_returns409() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        rejectRequest(appointment, other, approvalId).andExpect(status().isOk());

        cancelRequest(appointment, host, approvalId)
                .andExpect(status().isConflict());
    }

    // ── GET /arrival-approvals (목록 조회) ────────────────────────────────────

    @Test
    @DisplayName("참여자는 약속의 PENDING 요청 목록을 조회할 수 있다")
    void getPendingApprovals_success() throws Exception {
        Member host = createMember("도착자1");
        Member other = createMember("도착자2");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);
        depart(appointment, other);

        createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        createApprovalAndGetId(appointment, other, ArrivalApprovalType.ARRIVAL);

        perform(get(appointmentPath(appointment) + BASE_PATH_SUFFIX), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].type").value("ARRIVAL"))
                .andExpect(jsonPath("$.data[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data[0].requesterNickname").isString());
    }

    @Test
    @DisplayName("약속 비참여자가 목록을 조회하면 403을 반환한다")
    void getPendingApprovals_nonParticipant_returns403() throws Exception {
        Member host = createMember("방장");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(get(appointmentPath(appointment) + BASE_PATH_SUFFIX), outsider)
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("거절 후 취소 후 재요청 흐름 — 쿨타임 없이 취소된 경우 즉시 재요청 가능하다")
    void cancelAndRecreate_success() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long firstId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        cancelRequest(appointment, host, firstId).andExpect(status().isOk());

        // 취소 후 즉시 재요청 가능
        createApproval(appointment, host, ArrivalApprovalType.ARRIVAL)
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("인증 없이 도착 확인 요청을 생성하면 401을 반환한다")
    void createArrivalApproval_noAuth_returns401() throws Exception {
        Member host = createMember("방장");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(post(appointmentPath(appointment) + BASE_PATH_SUFFIX), null,
                Map.of("type", "ARRIVAL"))
                .andExpect(status().isUnauthorized());
    }

    // ── 승인 결과 안내 (채팅 시스템 메시지·알림) ────────────────────────────────

    @Test
    @DisplayName("ARRIVAL 승인 시 채팅 시스템 메시지가 DB에 저장된다")
    void approveArrival_arrival_systemMessageSavedToDb() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime arrivedAt = LocalDateTime.now(SEOUL).minusMinutes(2).withNano(0);

        approveRequest(appointment, approver, approvalId, arrivedAt)
                .andExpect(status().isOk());

        boolean systemMessageSaved = transactionTemplate.execute(tx ->
                chatMessageRepository.findAll().stream()
                        .anyMatch(msg ->
                                msg.getAppointment().getId().equals(appointment.id())
                                && msg.getType() == ChatMessageType.SYSTEM
                                && msg.getContent().contains("승인자")
                                && msg.getContent().contains("도착자")
                                && msg.getContent().contains("도착")
                        )
        );
        assertThat(systemMessageSaved).isTrue();
    }

    @Test
    @DisplayName("ARRIVAL 승인 시 모든 참여자(승인자 제외)에게 알림이 생성된다")
    void approveArrival_arrival_notificationSentToAllParticipantsExceptApprover() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        Member third = createMember("참여자3");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        accept(appointment, third);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime arrivedAt = LocalDateTime.now(SEOUL).minusMinutes(2).withNano(0);

        approveRequest(appointment, approver, approvalId, arrivedAt)
                .andExpect(status().isOk());

        // 도착자와 third에게는 ARRIVAL_APPROVED 알림이 있어야 한다
        boolean hostNotified = transactionTemplate.execute(tx ->
                notificationRepository.findAll().stream()
                        .anyMatch(n -> n.getMember().getId().equals(host.getId())
                                && n.getType() == NotificationType.ARRIVAL_APPROVED
                                && Long.valueOf(appointment.id()).equals(n.getAppointmentId()))
        );
        boolean thirdNotified = transactionTemplate.execute(tx ->
                notificationRepository.findAll().stream()
                        .anyMatch(n -> n.getMember().getId().equals(third.getId())
                                && n.getType() == NotificationType.ARRIVAL_APPROVED
                                && Long.valueOf(appointment.id()).equals(n.getAppointmentId()))
        );
        // 승인자에게는 알림 없음
        boolean approverNotified = transactionTemplate.execute(tx ->
                notificationRepository.findAll().stream()
                        .anyMatch(n -> n.getMember().getId().equals(approver.getId())
                                && n.getType() == NotificationType.ARRIVAL_APPROVED
                                && Long.valueOf(appointment.id()).equals(n.getAppointmentId()))
        );

        assertThat(hostNotified).isTrue();
        assertThat(thirdNotified).isTrue();
        assertThat(approverNotified).isFalse();
    }

    @Test
    @DisplayName("CORRECTION 승인 시 채팅 시스템 메시지가 DB에 저장된다")
    void approveArrival_correction_systemMessageSavedToDb() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment appointment = confirmedTodayAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);
        arrive(appointment, host);

        LocalDateTime proposed = LocalDateTime.now(SEOUL).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        Long approvalId = createCorrectionAndGetId(appointment, host, host.getId(), proposed);

        approveRequest(appointment, approver, approvalId, null)
                .andExpect(status().isOk());

        boolean systemMessageSaved = transactionTemplate.execute(tx ->
                chatMessageRepository.findAll().stream()
                        .anyMatch(msg ->
                                msg.getAppointment().getId().equals(appointment.id())
                                && msg.getType() == ChatMessageType.SYSTEM
                                && msg.getContent().contains("승인자")
                                && msg.getContent().contains("도착자")
                                && msg.getContent().contains("도착 시각 수정")
                        )
        );
        assertThat(systemMessageSaved).isTrue();
    }
}
