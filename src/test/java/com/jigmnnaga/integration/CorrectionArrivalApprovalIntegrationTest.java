package com.jigmnnaga.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.domain.repository.AppointmentParticipantRepository;
import com.jigmnnaga.domain.repository.AppointmentRepository;
import com.jigmnnaga.domain.repository.ArrivalApprovalRequestRepository;
import com.jigmnnaga.support.IntegrationTestSupport;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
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
 * CORRECTION 타입 도착 확인 요청 통합 테스트.
 *
 * <p>CORRECTION: ARRIVED 상태인 targetMember 의 도착 시각을 requester 가 수정 요청하는 기능.
 * requester 와 targetMember 는 동일하거나 다를 수 있다.</p>
 *
 * <p>proposedArrivedAt 검증: 약속 당일(confirmedDate), 현재 이전, departedAt 이후.</p>
 * <p>pending_key: '{appointmentId}:{requesterId}' — 타입 무관 1개만 PENDING 허용.</p>
 */
class CorrectionArrivalApprovalIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private AppointmentRepository appointmentRepository;

    @Autowired
    private AppointmentParticipantRepository participantRepository;

    @Autowired
    private ArrivalApprovalRequestRepository approvalRepository;

    private static final String BASE_PATH_SUFFIX = "/arrival-approvals";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    // ── 공통 헬퍼 ─────────────────────────────────────────────────────────────

    /** 약속 확정일을 오늘(Seoul 기준)로 설정한 약속 생성·확정 헬퍼. */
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

    /** 직접 DB 조작으로 participant를 ARRIVED 상태로 전환 (travel/arrival API 비활성화 대응) */
    private void arrive(CreatedAppointment appointment, Member member) {
        transactionTemplate.executeWithoutResult(tx -> {
            var participant = participantRepository
                    .findByAppointmentIdAndMemberId(appointment.id(), member.getId())
                    .orElseThrow();
            participant.arrive(LocalDateTime.now(SEOUL));
        });
    }

    private ResultActions createCorrection(CreatedAppointment appointment, Member requester,
                                           Long targetMemberId, LocalDateTime proposedArrivedAt) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("type", ArrivalApprovalType.CORRECTION.name());
        if (targetMemberId != null) {
            body.put("targetMemberId", targetMemberId);
        }
        if (proposedArrivedAt != null) {
            body.put("proposedArrivedAt", proposedArrivedAt.toString());
        }
        return perform(post(appointmentPath(appointment) + BASE_PATH_SUFFIX), requester, body);
    }

    private Long createCorrectionAndGetId(CreatedAppointment appointment, Member requester,
                                          Long targetMemberId, LocalDateTime proposedArrivedAt) throws Exception {
        return data(createCorrection(appointment, requester, targetMemberId, proposedArrivedAt)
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

    /** 현재 시각(Seoul 기준, 초 단위 절삭) */
    private LocalDateTime seoulNow() {
        return LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.SECONDS);
    }

    // ── 생성 성공 ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("[생성] 다른 참여자가 도착한 사람의 도착 시각 수정 요청 성공")
    void createCorrection_otherParticipantAsRequester_success() throws Exception {
        Member host = createMember("호스트");
        Member target = createMember("도착자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, target);
        depart(apt, target);
        arrive(apt, target);
        LocalDateTime proposed = seoulNow();

        createCorrection(apt, host, target.getId(), proposed)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approvalId").isNumber())
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    @DisplayName("[생성] 자기 자신의 도착 시각 수정 요청 성공 (self-correction)")
    void createCorrection_selfCorrection_success() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("승인자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);
        LocalDateTime proposed = seoulNow();

        createCorrection(apt, host, host.getId(), proposed)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approvalId").isNumber());
    }

    @Test
    @DisplayName("[생성] 위치 공유가 종료된 약속에서도 CORRECTION 생성 가능")
    void createCorrection_afterLocationSharingEnded_success() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("승인자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);

        // 위치 공유 종료 시뮬레이션
        long aptId = apt.id();
        transactionTemplate.executeWithoutResult(tx -> {
            Appointment appointment = appointmentRepository.findById(aptId).orElseThrow();
            appointment.endLocationSharing(LocalDateTime.now(SEOUL).minusHours(1));
        });

        LocalDateTime proposed = seoulNow();
        createCorrection(apt, host, host.getId(), proposed)
                .andExpect(status().isOk());
    }

    // ── 생성 실패 ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("[생성 실패] targetMemberId 없이 CORRECTION 요청 → 400")
    void createCorrection_missingTargetMemberId_returns400() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("승인자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);

        createCorrection(apt, host, null, seoulNow())
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[생성 실패] proposedArrivedAt 없이 CORRECTION 요청 → 400")
    void createCorrection_missingProposedArrivedAt_returns400() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("승인자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);

        createCorrection(apt, host, host.getId(), null)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[생성 실패] targetMember가 약속 참여자가 아닌 경우 → 403")
    void createCorrection_targetNotParticipant_returns403() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("승인자");
        Member outsider = createMember("외부인");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);

        createCorrection(apt, host, outsider.getId(), seoulNow())
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("[생성 실패] targetMember가 아직 도착하지 않은 경우 → 400")
    void createCorrection_targetNotArrived_returns400() throws Exception {
        Member host = createMember("호스트");
        Member target = createMember("도착자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, target);
        depart(apt, target);  // DEPARTED 상태, ARRIVED 아님

        createCorrection(apt, host, target.getId(), seoulNow())
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[생성 실패] proposedArrivedAt이 약속 당일이 아닌 경우 (어제) → 400")
    void createCorrection_proposedArrivedAtNotToday_returns400() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("승인자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);

        // 어제 날짜 → 약속 당일(오늘)이 아님
        LocalDateTime yesterday = LocalDateTime.of(LocalDate.now(SEOUL).minusDays(1), LocalTime.NOON);
        createCorrection(apt, host, host.getId(), yesterday)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[생성 실패] proposedArrivedAt이 미래인 경우 → 400")
    void createCorrection_proposedArrivedAtFuture_returns400() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("승인자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);

        LocalDateTime futureTime = seoulNow().plusHours(1);
        createCorrection(apt, host, host.getId(), futureTime)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[생성 실패] 이미 PENDING인 CORRECTION 요청이 있는 경우 → 409")
    void createCorrection_alreadyPending_returns409() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("승인자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);
        LocalDateTime proposed = seoulNow();

        // 첫 번째 요청 성공
        createCorrection(apt, host, host.getId(), proposed)
                .andExpect(status().isOk());

        // 두 번째 요청 → 중복
        createCorrection(apt, host, host.getId(), proposed)
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("[생성 실패] 취소된 약속에서 CORRECTION 요청 → 400")
    void createCorrection_canceledAppointment_returns400() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("승인자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);

        // 약속 취소
        perform(post(appointmentPath(apt) + "/cancel"), host);

        createCorrection(apt, host, host.getId(), seoulNow())
                .andExpect(status().isBadRequest());
    }

    // ── 승인 ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("[승인] CORRECTION 승인 시 targetMember.arrivedAt이 proposedArrivedAt으로 변경됨")
    void approveCorrection_updatesTargetArrivedAt() throws Exception {
        Member host = createMember("호스트");
        Member target = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, target);
        accept(apt, approver);
        depart(apt, target);
        arrive(apt, target);

        LocalDateTime proposed = seoulNow();
        Long approvalId = createCorrectionAndGetId(apt, host, target.getId(), proposed);

        approveRequest(apt, approver, approvalId, null)
                .andExpect(status().isOk());

        // DB에서 target.arrivedAt 확인
        var participant = participantRepository
                .findByAppointmentIdAndMemberId(apt.id(), target.getId())
                .orElseThrow();
        assertThat(participant.getArrivedAt().truncatedTo(ChronoUnit.SECONDS))
                .isEqualTo(proposed);
    }

    @Test
    @DisplayName("[승인] CORRECTION 승인 시 previousArrivedAt에 이전 arrivedAt이 보존됨")
    void approveCorrection_preservesPreviousArrivedAt() throws Exception {
        Member host = createMember("호스트");
        Member target = createMember("도착자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, target);
        depart(apt, target);
        arrive(apt, target);  // target.arrivedAt = now

        // target의 현재 arrivedAt 조회 (이것이 previousArrivedAt으로 보존될 값)
        var participantBefore = participantRepository
                .findByAppointmentIdAndMemberId(apt.id(), target.getId())
                .orElseThrow();
        LocalDateTime originalArrivedAt = participantBefore.getArrivedAt();
        assertThat(originalArrivedAt).isNotNull();

        LocalDateTime proposed = seoulNow();
        Long approvalId = createCorrectionAndGetId(apt, host, target.getId(), proposed);
        approveRequest(apt, target, approvalId, null)
                .andExpect(status().isOk());

        // ArrivalApprovalRequest.previousArrivedAt = 보정 전 arrivedAt
        ArrivalApprovalRequest req = approvalRepository.findById(approvalId).orElseThrow();
        assertThat(req.getPreviousArrivedAt().truncatedTo(ChronoUnit.SECONDS))
                .isEqualTo(originalArrivedAt.truncatedTo(ChronoUnit.SECONDS));
        assertThat(req.getStatus()).isEqualTo(ArrivalApprovalStatus.APPROVED);
    }

    @Test
    @DisplayName("[승인] CORRECTION 승인 시 request body의 arrivedAt은 무시되고 proposedArrivedAt이 사용됨")
    void approveCorrection_ignoresRequestBodyArrivedAt() throws Exception {
        Member host = createMember("호스트");
        Member target = createMember("도착자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, target);
        depart(apt, target);
        arrive(apt, target);

        LocalDateTime proposed = seoulNow();
        Long approvalId = createCorrectionAndGetId(apt, host, target.getId(), proposed);

        // body에 다른 arrivedAt 전달 (무시되어야 함)
        LocalDateTime differentArrivedAt = proposed.minusMinutes(30);
        approveRequest(apt, target, approvalId, differentArrivedAt)
                .andExpect(status().isOk());

        // DB에서 target.arrivedAt = proposed (body의 differentArrivedAt 아님)
        var participant = participantRepository
                .findByAppointmentIdAndMemberId(apt.id(), target.getId())
                .orElseThrow();
        assertThat(participant.getArrivedAt().truncatedTo(ChronoUnit.SECONDS))
                .isEqualTo(proposed)
                .isNotEqualTo(differentArrivedAt.truncatedTo(ChronoUnit.SECONDS));
    }

    @Test
    @DisplayName("[승인 실패] 요청자가 자신의 CORRECTION 요청을 승인하려 하면 403")
    void approveCorrection_requesterCannotApproveOwnRequest_returns403() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("참여자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);

        Long approvalId = createCorrectionAndGetId(apt, host, host.getId(), seoulNow());

        // 요청자(host)가 직접 승인 시도 → 403
        approveRequest(apt, host, approvalId, null)
                .andExpect(status().isForbidden());
    }

    // ── 거절 / 취소 ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("[거절] CORRECTION 요청 거절 성공")
    void rejectCorrection_success() throws Exception {
        Member host = createMember("호스트");
        Member target = createMember("도착자");
        Member rejecter = createMember("거절자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, target);
        accept(apt, rejecter);
        depart(apt, target);
        arrive(apt, target);

        Long approvalId = createCorrectionAndGetId(apt, host, target.getId(), seoulNow());

        rejectRequest(apt, rejecter, approvalId)
                .andExpect(status().isOk());

        ArrivalApprovalRequest req = approvalRepository.findById(approvalId).orElseThrow();
        assertThat(req.getStatus()).isEqualTo(ArrivalApprovalStatus.REJECTED);
    }

    @Test
    @DisplayName("[취소] CORRECTION 요청 취소 성공 — pending_key가 null로 초기화됨")
    void cancelCorrection_success() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("참여자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);

        Long approvalId = createCorrectionAndGetId(apt, host, host.getId(), seoulNow());

        cancelRequest(apt, host, approvalId)
                .andExpect(status().isOk());

        ArrivalApprovalRequest req = approvalRepository.findById(approvalId).orElseThrow();
        assertThat(req.getStatus()).isEqualTo(ArrivalApprovalStatus.CANCELLED);
        assertThat(req.getPendingKey()).isNull();
    }

    // ── 조회 ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("[조회] PENDING CORRECTION 목록에 targetMember 정보가 포함됨")
    void getPendingCorrections_includesTargetMemberInfo() throws Exception {
        Member host = createMember("호스트");
        Member target = createMember("도착자닉네임");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, target);
        depart(apt, target);
        arrive(apt, target);

        // host가 target의 도착 시각 수정 요청
        createCorrectionAndGetId(apt, host, target.getId(), seoulNow());

        perform(get(appointmentPath(apt) + BASE_PATH_SUFFIX), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].type").value("CORRECTION"))
                .andExpect(jsonPath("$.data[0].targetMemberId").value(target.getId()))
                .andExpect(jsonPath("$.data[0].targetMemberNickname").value("도착자닉네임"));
    }

    @Test
    @DisplayName("[조회] PENDING CORRECTION 목록에 proposedArrivedAt이 포함됨")
    void getPendingCorrections_includesProposedArrivedAt() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("승인자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);
        LocalDateTime proposed = seoulNow();

        createCorrectionAndGetId(apt, host, host.getId(), proposed);

        perform(get(appointmentPath(apt) + BASE_PATH_SUFFIX), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].type").value("CORRECTION"))
                .andExpect(jsonPath("$.data[0].proposedArrivedAt").isString());
    }

    // ── 쿨타임 ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("[쿨타임] CORRECTION 거절 후 1분 내 재요청 → 429")
    void createCorrection_cooldownAfterRejection_returns429() throws Exception {
        Member host = createMember("호스트");
        Member other = createMember("거절자");
        CreatedAppointment apt = confirmedTodayAppointment(host);
        accept(apt, other);
        depart(apt, host);
        arrive(apt, host);
        LocalDateTime proposed = seoulNow();

        // 첫 번째 요청 → 거절
        Long approvalId = createCorrectionAndGetId(apt, host, host.getId(), proposed);
        rejectRequest(apt, other, approvalId).andExpect(status().isOk());

        // 즉시 재요청 (1분 미경과) → 429
        createCorrection(apt, host, host.getId(), proposed)
                .andExpect(status().isTooManyRequests());
    }
}
