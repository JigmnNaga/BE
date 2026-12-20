package com.jigmnnaga.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.domain.repository.AppointmentParticipantRepository;
import com.jigmnnaga.domain.repository.ArrivalApprovalRequestRepository;
import com.jigmnnaga.support.IntegrationTestSupport;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 도착 확인 요청 조회 API 통합 테스트.
 *
 * <ul>
 *   <li>GET /arrival-approvals/cooldown — 거절 후 재요청 가능 시각 조회</li>
 *   <li>GET /arrival-approvals/{approvalId} — 개별 요청 상태 조회</li>
 *   <li>GET /arrival-approvals/my-latest — 내 최근 요청 조회</li>
 * </ul>
 */
class ArrivalApprovalQueryIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private ArrivalApprovalRequestRepository arrivalApprovalRequestRepository;

    @Autowired
    private AppointmentParticipantRepository appointmentParticipantRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final String BASE_PATH_SUFFIX = "/arrival-approvals";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    // ── 헬퍼 ─────────────────────────────────────────────────────────────────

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

    private void depart(CreatedAppointment appointment, Member member) throws Exception {
        perform(post(appointmentPath(appointment) + "/travel/departure"), member);
    }

    private void arrive(CreatedAppointment appointment, Member member) {
        transactionTemplate.executeWithoutResult(tx -> {
            var participant = appointmentParticipantRepository
                    .findByAppointmentIdAndMemberId(appointment.id(), member.getId())
                    .orElseThrow();
            participant.arrive(LocalDateTime.now(SEOUL));
        });
    }

    private Long createApprovalAndGetId(CreatedAppointment appointment, Member requester,
                                        ArrivalApprovalType type) throws Exception {
        return data(perform(post(appointmentPath(appointment) + BASE_PATH_SUFFIX), requester,
                Map.of("type", type.name())).andExpect(status().isOk()))
                .get("approvalId").asLong();
    }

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

    private ResultActions rejectRequest(CreatedAppointment appointment, Member rejecter,
                                        Long approvalId) throws Exception {
        return perform(post(approvalPath(appointment, approvalId) + "/reject"), rejecter);
    }

    private ResultActions approveRequest(CreatedAppointment appointment, Member approver,
                                         Long approvalId, LocalDateTime arrivedAt) throws Exception {
        Map<String, Object> body = new HashMap<>();
        if (arrivedAt != null) {
            body.put("arrivedAt", arrivedAt.toString());
        }
        return perform(post(approvalPath(appointment, approvalId) + "/approve"), approver, body);
    }

    private ResultActions cancelRequest(CreatedAppointment appointment, Member requester,
                                        Long approvalId) throws Exception {
        return perform(delete(approvalPath(appointment, approvalId)), requester);
    }

    private String approvalPath(CreatedAppointment appointment, Long approvalId) {
        return appointmentPath(appointment) + BASE_PATH_SUFFIX + "/" + approvalId;
    }

    private String cooldownPath(CreatedAppointment appointment, ArrivalApprovalType type) {
        return appointmentPath(appointment) + BASE_PATH_SUFFIX + "/cooldown?type=" + type.name();
    }

    private String myLatestPath(CreatedAppointment appointment) {
        return appointmentPath(appointment) + BASE_PATH_SUFFIX + "/my-latest";
    }

    // ── GET /cooldown ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("거절 이력이 없으면 cooldown 조회 시 lastRejectedAt과 retryAvailableAt이 null이다")
    void getCooldown_noRejection_returnsNullFields() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);

        perform(get(cooldownPath(appointment, ArrivalApprovalType.ARRIVAL)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastRejectedAt").doesNotExist())
                .andExpect(jsonPath("$.data.retryAvailableAt").doesNotExist())
                .andExpect(jsonPath("$.data.serverNow").isNotEmpty());
    }

    @Test
    @DisplayName("거절 후 1분 경과 전에는 retryAvailableAt이 설정된다")
    void getCooldown_rejectedRecently_returnsRetryAvailableAt() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        rejectRequest(appointment, other, approvalId).andExpect(status().isOk());

        perform(get(cooldownPath(appointment, ArrivalApprovalType.ARRIVAL)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastRejectedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.retryAvailableAt").isNotEmpty())
                .andExpect(jsonPath("$.data.serverNow").isNotEmpty());
    }

    @Test
    @DisplayName("거절 후 1분이 지나면 retryAvailableAt이 null이다 (쿨타임 만료)")
    void getCooldown_rejectedLongAgo_retryAvailableAtIsNull() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        rejectRequest(appointment, other, approvalId).andExpect(status().isOk());

        // rejectedAt을 2분 전으로 직접 조작 (1분 쿨타임이 이미 지난 상태 시뮬레이션)
        jdbcTemplate.update(
                "UPDATE arrival_approval_request SET rejected_at = ? WHERE id = ?",
                LocalDateTime.now(SEOUL).minusMinutes(2),
                approvalId
        );

        perform(get(cooldownPath(appointment, ArrivalApprovalType.ARRIVAL)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastRejectedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.retryAvailableAt").doesNotExist())
                .andExpect(jsonPath("$.data.serverNow").isNotEmpty());
    }

    @Test
    @DisplayName("ARRIVAL과 CORRECTION의 쿨타임은 별도로 관리된다")
    void getCooldown_typeSpecific_separateCooldowns() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointment = confirmedTodayAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        // ARRIVAL 거절
        Long arrivalApprovalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        rejectRequest(appointment, other, arrivalApprovalId).andExpect(status().isOk());

        // ARRIVAL 쿨타임 중 — retryAvailableAt 존재
        perform(get(cooldownPath(appointment, ArrivalApprovalType.ARRIVAL)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.retryAvailableAt").isNotEmpty());

        // CORRECTION 쿨타임 없음 (거절된 적 없음) — host가 도착 후 보정 조회
        arrive(appointment, host);
        perform(get(cooldownPath(appointment, ArrivalApprovalType.CORRECTION)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.retryAvailableAt").doesNotExist());
    }

    @Test
    @DisplayName("비참여자가 cooldown을 조회하면 403을 반환한다")
    void getCooldown_nonParticipant_returns403() throws Exception {
        Member host = createMember("도착자");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(get(cooldownPath(appointment, ArrivalApprovalType.ARRIVAL)), outsider)
                .andExpect(status().isForbidden());
    }

    // ── GET /{approvalId} ─────────────────────────────────────────────────────

    @Test
    @DisplayName("PENDING 요청을 조회하면 요청자·타입·상태가 반환된다")
    void getDetail_pending_returnsCorrectFields() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        perform(get(approvalPath(appointment, approvalId)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(approvalId))
                .andExpect(jsonPath("$.data.appointmentId").value(appointment.id()))
                .andExpect(jsonPath("$.data.type").value("ARRIVAL"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.requestedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.approvedAt").doesNotExist())
                .andExpect(jsonPath("$.data.rejectedAt").doesNotExist())
                .andExpect(jsonPath("$.data.cancelledAt").doesNotExist())
                .andExpect(jsonPath("$.data.requester.memberId").value(host.getId()))
                .andExpect(jsonPath("$.data.requester.nickname").value("도착자"))
                .andExpect(jsonPath("$.data.targetMember").doesNotExist())
                .andExpect(jsonPath("$.data.approver").doesNotExist());
    }

    @Test
    @DisplayName("승인 완료된 요청을 조회하면 approvedAt과 승인자 정보가 반환된다")
    void getDetail_approved_returnsApproverAndApprovedAt() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime arrivedAt = LocalDateTime.now(SEOUL).minusMinutes(2);
        approveRequest(appointment, other, approvalId, arrivedAt).andExpect(status().isOk());

        perform(get(approvalPath(appointment, approvalId)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.approvedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.rejectedAt").doesNotExist())
                .andExpect(jsonPath("$.data.approver.memberId").value(other.getId()))
                .andExpect(jsonPath("$.data.approver.nickname").value("승인자"));
    }

    @Test
    @DisplayName("거절된 요청을 조회하면 rejectedAt과 거절자 정보가 반환된다")
    void getDetail_rejected_returnsRejectedAtAndRejecter() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("거절자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        rejectRequest(appointment, other, approvalId).andExpect(status().isOk());

        perform(get(approvalPath(appointment, approvalId)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.approvedAt").doesNotExist())
                .andExpect(jsonPath("$.data.approver.memberId").value(other.getId()))
                .andExpect(jsonPath("$.data.approver.nickname").value("거절자"));
    }

    @Test
    @DisplayName("취소된 요청을 조회하면 cancelledAt이 반환된다")
    void getDetail_cancelled_returnsCancelledAt() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        cancelRequest(appointment, host, approvalId).andExpect(status().isOk());

        perform(get(approvalPath(appointment, approvalId)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.cancelledAt").isNotEmpty())
                .andExpect(jsonPath("$.data.approvedAt").doesNotExist())
                .andExpect(jsonPath("$.data.rejectedAt").doesNotExist())
                .andExpect(jsonPath("$.data.approver").doesNotExist());
    }

    @Test
    @DisplayName("다른 약속의 approvalId로 조회하면 404를 반환한다")
    void getDetail_wrongAppointment_returns404() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointmentA = confirmedAppointment(host);
        CreatedAppointment appointmentB = confirmedAppointment(host);
        accept(appointmentA, other);
        accept(appointmentB, other);
        depart(appointmentA, host);

        Long approvalIdA = createApprovalAndGetId(appointmentA, host, ArrivalApprovalType.ARRIVAL);

        // appointmentB로 appointmentA의 approvalId 조회 → 404
        perform(get(appointmentPath(appointmentB) + BASE_PATH_SUFFIX + "/" + approvalIdA), host)
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("비참여자가 요청을 조회하면 403을 반환한다")
    void getDetail_nonParticipant_returns403() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        perform(get(approvalPath(appointment, approvalId)), outsider)
                .andExpect(status().isForbidden());
    }

    // ── GET /my-latest ────────────────────────────────────────────────────────

    @Test
    @DisplayName("요청이 없으면 my-latest는 data가 null이다")
    void getMyLatest_noRequest_returnsNullData() throws Exception {
        Member host = createMember("도착자");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(get(myLatestPath(appointment)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @DisplayName("가장 최근 PENDING 요청이 반환된다 (앱 재실행 복원 시나리오)")
    void getMyLatest_pendingRequest_returnsLatestApproval() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        perform(get(myLatestPath(appointment)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approvalId").value(approvalId))
                .andExpect(jsonPath("$.data.type").value("ARRIVAL"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.requestedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.lastRejectedAt").doesNotExist())
                .andExpect(jsonPath("$.data.retryAvailableAt").doesNotExist())
                .andExpect(jsonPath("$.data.serverNow").isNotEmpty());
    }

    @Test
    @DisplayName("거절된 최근 요청이 있으면 쿨타임 정보도 함께 반환된다")
    void getMyLatest_rejectedRequest_returnsCooldownInfo() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("거절자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        rejectRequest(appointment, other, approvalId).andExpect(status().isOk());

        perform(get(myLatestPath(appointment)), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approvalId").value(approvalId))
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.lastRejectedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.retryAvailableAt").isNotEmpty())
                .andExpect(jsonPath("$.data.serverNow").isNotEmpty());
    }

    @Test
    @DisplayName("비참여자가 my-latest를 조회하면 403을 반환한다")
    void getMyLatest_nonParticipant_returns403() throws Exception {
        Member host = createMember("도착자");
        Member outsider = createMember("외부인");
        CreatedAppointment appointment = confirmedAppointment(host);

        perform(get(myLatestPath(appointment)), outsider)
                .andExpect(status().isForbidden());
    }

    // ── 기존 PENDING 목록 API 회귀 검증 ───────────────────────────────────────

    @Test
    @DisplayName("기존 PENDING 목록 조회 API는 새 조회 API 추가 후에도 정상 동작한다")
    void getPendingList_regression_worksAfterNewQueryApis() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        perform(get(appointmentPath(appointment) + BASE_PATH_SUFFIX), other)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(approvalId))
                .andExpect(jsonPath("$.data[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data[0].type").value("ARRIVAL"));
    }
}
