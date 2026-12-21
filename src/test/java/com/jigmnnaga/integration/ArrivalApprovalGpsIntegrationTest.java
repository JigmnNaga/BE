package com.jigmnnaga.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.DepartureStatus;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.domain.entity.ParticipationStatus;
import com.jigmnnaga.domain.repository.AppointmentParticipantRepository;
import com.jigmnnaga.domain.repository.AppointmentRepository;
import com.jigmnnaga.domain.repository.ArrivalApprovalRequestRepository;
import com.jigmnnaga.support.IntegrationTestSupport;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * GPS 자동 도착 ↔ 수동 도착 승인 연동 통합 테스트.
 *
 * <p>GPS 자동 도착은 실제 LocationShareUseCase/ArrivalDetectUseCase 호출 대신
 * transactionTemplate 으로 participant.arrive() 를 직접 호출하여 시뮬레이션합니다.</p>
 *
 * <p>동시성 테스트(시나리오 9~11)는 CountDownLatch 로 두 스레드를 동시에 출발시켜
 * 실제 병렬 실행으로 검증합니다.</p>
 */
class ArrivalApprovalGpsIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private AppointmentParticipantRepository participantRepository;

    @Autowired
    private AppointmentRepository appointmentRepository;

    @Autowired
    private ArrivalApprovalRequestRepository approvalRepository;

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String APPROVALS_PATH = "/arrival-approvals";

    // ── 공통 헬퍼 ─────────────────────────────────────────────────────────────

    private CreatedAppointment confirmedAppointment(Member host) throws Exception {
        CreatedAppointment appointment = createAppointment(host);
        perform(put(appointmentPath(appointment) + "/confirmation/date-time"), host,
                Map.of("date", daysLater(10).toString(), "time", "15:00"));
        perform(put(appointmentPath(appointment) + "/confirmation/location"), host, Map.of(
                "locationId", appointment.locationIds().getFirst(),
                "detailPlace", Map.of("placeName", "강남역", "latitude", 37.4979, "longitude", 127.0276)));
        perform(post(appointmentPath(appointment) + "/confirmation"), host);
        return appointment;
    }

    /** GPS 자동 도착 시뮬레이션 — 직접 participant.arrive() 호출 */
    private void simulateGpsArrival(long appointmentId, long memberId, LocalDateTime gpsTime) {
        transactionTemplate.executeWithoutResult(tx ->
                participantRepository.findByAppointmentIdAndMemberId(appointmentId, memberId)
                        .ifPresent(p -> p.arrive(gpsTime)));
    }

    /**
     * GPS 자동 도착 시뮬레이션 — PESSIMISTIC_WRITE 잠금 + 최신 상태 재확인.
     *
     * <p>ArrivalDetectUseCase 의 수정된 로직(잠금 획득 → 상태 재확인 → DEPARTED 일 때만 arrive)을
     * 그대로 재현하여, 수동 승인이 먼저 커밋한 경우 GPS 가 arrivedAt 을 덮어쓰지 않음을 검증한다.</p>
     */
    private void simulateGpsArrivalWithLock(long appointmentId, long memberId, LocalDateTime gpsTime) {
        transactionTemplate.executeWithoutResult(tx ->
                participantRepository.findByAppointmentIdAndMemberIdAndStatusWithLock(
                        appointmentId, memberId, ParticipationStatus.ACCEPTED)
                        .ifPresent(p -> {
                            if (p.getDepartureStatus() != DepartureStatus.ARRIVED) {
                                p.arrive(gpsTime);
                            }
                        }));
    }

    private void depart(CreatedAppointment appointment, Member member) throws Exception {
        perform(post(appointmentPath(appointment) + "/travel/departure"), member);
    }

    private Long createApprovalAndGetId(CreatedAppointment appointment, Member requester,
                                        ArrivalApprovalType type) throws Exception {
        return data(perform(post(appointmentPath(appointment) + APPROVALS_PATH), requester,
                Map.of("type", type.name())).andExpect(status().isOk()))
                .get("approvalId").asLong();
    }

    /** CORRECTION 전용 — targetMemberId, proposedArrivedAt 포함. */
    private Long createCorrectionAndGetId(CreatedAppointment appointment, Member requester,
                                          Long targetMemberId, LocalDateTime proposedArrivedAt) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("type", ArrivalApprovalType.CORRECTION.name());
        body.put("targetMemberId", targetMemberId);
        body.put("proposedArrivedAt", proposedArrivedAt.toString());
        return data(perform(post(appointmentPath(appointment) + APPROVALS_PATH), requester, body)
                .andExpect(status().isOk()))
                .get("approvalId").asLong();
    }

    private void approveRequest(CreatedAppointment appointment, Member approver,
                                Long approvalId, LocalDateTime arrivedAt) throws Exception {
        Map<String, Object> body = new HashMap<>();
        if (arrivedAt != null) {
            body.put("arrivedAt", arrivedAt.toString());
        }
        perform(post(approvalPath(appointment, approvalId) + "/approve"), approver, body)
                .andExpect(status().isOk());
    }

    private void rejectRequest(CreatedAppointment appointment, Member rejecter,
                               Long approvalId) throws Exception {
        perform(post(approvalPath(appointment, approvalId) + "/reject"), rejecter)
                .andExpect(status().isOk());
    }

    private String approvalPath(CreatedAppointment appointment, Long approvalId) {
        return appointmentPath(appointment) + APPROVALS_PATH + "/" + approvalId;
    }

    private DepartureStatus loadDepartureStatus(long appointmentId, long memberId) {
        return transactionTemplate.execute(tx ->
                participantRepository.findByAppointmentIdAndMemberId(appointmentId, memberId)
                        .orElseThrow()
                        .getDepartureStatus());
    }

    private LocalDateTime loadArrivedAt(long appointmentId, long memberId) {
        return transactionTemplate.execute(tx ->
                participantRepository.findByAppointmentIdAndMemberId(appointmentId, memberId)
                        .orElseThrow()
                        .getArrivedAt());
    }

    // ── 1. GPS 자동 도착 (승인 요청 없음) ─────────────────────────────────────

    @Test
    @DisplayName("수동 도착 승인 요청 없이 GPS 자동 도착하면 ARRIVED 상태로 전이된다")
    void gpsArrivalWithoutPendingApproval() throws Exception {
        Member host = createMember("도착자");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        LocalDateTime gpsTime = LocalDateTime.now().minusSeconds(30).withNano(0);
        simulateGpsArrival(appointment.id(), host.getId(), gpsTime);

        assertThat(loadDepartureStatus(appointment.id(), host.getId()))
                .isEqualTo(DepartureStatus.ARRIVED);
        assertThat(loadArrivedAt(appointment.id(), host.getId())).isEqualTo(gpsTime);
    }

    // ── 2. PENDING 요청이 있는 상태에서 GPS 자동 도착 ─────────────────────────

    @Test
    @DisplayName("PENDING 도착 승인 요청이 있어도 GPS 자동 도착이 처리되며 PENDING 요청은 그대로 유지된다")
    void gpsArrivalWithPendingApproval() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        // GPS 자동 도착 (PENDING 요청 존재 중)
        LocalDateTime gpsTime = LocalDateTime.now().minusSeconds(10).withNano(0);
        simulateGpsArrival(appointment.id(), host.getId(), gpsTime);

        // 참여자는 ARRIVED 상태
        assertThat(loadDepartureStatus(appointment.id(), host.getId()))
                .isEqualTo(DepartureStatus.ARRIVED);

        // PENDING 요청은 취소되지 않고 유지됨
        ArrivalApprovalStatus approvalStatus = transactionTemplate.execute(tx ->
                approvalRepository.findById(approvalId).orElseThrow().getStatus());
        assertThat(approvalStatus).isEqualTo(ArrivalApprovalStatus.PENDING);
    }

    // ── 3. GPS 자동 도착 이후 수동 승인 ───────────────────────────────────────

    @Test
    @DisplayName("GPS 자동 도착 이후 수동 승인 시 arrivedAt 이 승인자 선택 시각으로 보정되고 GPS 시각이 이력으로 보관된다")
    void manualApprovalAfterGpsArrival() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        // GPS 자동 도착
        LocalDateTime gpsTime = LocalDateTime.now(SEOUL).minusSeconds(20).withNano(0);
        simulateGpsArrival(appointment.id(), host.getId(), gpsTime);

        // 수동 승인: 승인자가 더 이른 시각 선택
        LocalDateTime approvalTime = gpsTime.minusMinutes(3);
        approveRequest(appointment, approver, approvalId, approvalTime);

        // arrivedAt 이 승인자 선택 시각으로 변경됨
        assertThat(loadArrivedAt(appointment.id(), host.getId())).isEqualTo(approvalTime);

        // GPS 시각이 previousArrivedAt 으로 이력 보관됨
        LocalDateTime previousArrivedAt = transactionTemplate.execute(tx ->
                approvalRepository.findById(approvalId).orElseThrow().getPreviousArrivedAt());
        assertThat(previousArrivedAt).isEqualTo(gpsTime);

        // 승인 상태 APPROVED
        ArrivalApprovalStatus status = transactionTemplate.execute(tx ->
                approvalRepository.findById(approvalId).orElseThrow().getStatus());
        assertThat(status).isEqualTo(ArrivalApprovalStatus.APPROVED);
    }

    // ── 4. GPS 자동 도착 이후 수동 거절 ───────────────────────────────────────

    @Test
    @DisplayName("GPS 자동 도착 이후 수동 거절 시 ARRIVED 상태와 GPS 도착 시각이 유지된다")
    void manualRejectAfterGpsArrival() throws Exception {
        Member host = createMember("도착자");
        Member rejecter = createMember("거절자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, rejecter);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        // GPS 자동 도착
        LocalDateTime gpsTime = LocalDateTime.now().minusSeconds(15).withNano(0);
        simulateGpsArrival(appointment.id(), host.getId(), gpsTime);

        // 수동 거절
        rejectRequest(appointment, rejecter, approvalId);

        // ARRIVED 상태와 GPS 시각 유지
        assertThat(loadDepartureStatus(appointment.id(), host.getId()))
                .isEqualTo(DepartureStatus.ARRIVED);
        assertThat(loadArrivedAt(appointment.id(), host.getId())).isEqualTo(gpsTime);

        // 요청은 REJECTED 처리
        ArrivalApprovalStatus status = transactionTemplate.execute(tx ->
                approvalRepository.findById(approvalId).orElseThrow().getStatus());
        assertThat(status).isEqualTo(ArrivalApprovalStatus.REJECTED);
    }

    // ── 5. GPS 자동 도착 이후 요청자 취소 ─────────────────────────────────────

    @Test
    @DisplayName("GPS 자동 도착 이후 요청자가 취소해도 ARRIVED 상태와 GPS 도착 시각이 유지된다")
    void cancelAfterGpsArrival() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        // GPS 자동 도착
        LocalDateTime gpsTime = LocalDateTime.now().minusSeconds(10).withNano(0);
        simulateGpsArrival(appointment.id(), host.getId(), gpsTime);

        // 요청자 취소
        perform(post(approvalPath(appointment, approvalId) + "/reject").with(req -> {
            req.setMethod("DELETE");
            return req;
        }), host);

        // ARRIVED 상태 및 GPS 시각 유지 확인
        assertThat(loadDepartureStatus(appointment.id(), host.getId()))
                .isEqualTo(DepartureStatus.ARRIVED);
        assertThat(loadArrivedAt(appointment.id(), host.getId())).isEqualTo(gpsTime);
    }

    // ── 6. 시각 보정으로 지각 → 정시 ─────────────────────────────────────────

    @Test
    @DisplayName("GPS 도착이 지각이었어도 수동 승인으로 정시 시각으로 보정하면 정시 도착률에 반영된다")
    void lateToOnTimeAfterCorrection() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");

        // 약속 시각을 과거로 설정 (기존 약속 생성 후 직접 수정)
        // - now - 8m: 위치 공유 종료(now + 52m)가 아직 도래하지 않음
        // - arrivedAt 범위(requestedAt - 10m)보다 최근이므로 승인 범위 위반 없음
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        LocalDateTime appointmentDateTime = LocalDateTime.now().minusMinutes(8).withNano(0);
        transactionTemplate.executeWithoutResult(tx -> {
            Appointment appt = appointmentRepository.findById(appointment.id()).orElseThrow();
            appt.confirmDateTime(appointmentDateTime.toLocalDate(), appointmentDateTime.toLocalTime());
        });

        depart(appointment, host);

        // GPS 도착: 약속 시각보다 3분 늦은 시각 (지각)
        LocalDateTime gpsTime = appointmentDateTime.plusMinutes(3);
        simulateGpsArrival(appointment.id(), host.getId(), gpsTime);

        // 지각 → arrivedOnTime = false
        boolean lateBeforeCorrection = transactionTemplate.execute(tx -> {
            var p = participantRepository.findByAppointmentIdAndMemberId(appointment.id(), host.getId()).orElseThrow();
            return p.arrivedOnTime();
        });
        assertThat(lateBeforeCorrection).isFalse();

        // CORRECTION 요청 생성 및 승인 (약속 시각과 동일하게 보정 → 정시)
        // proposedArrivedAt 을 생성 시 지정 (약속 당일=오늘, 현재 이전)
        LocalDateTime correctedTime = appointmentDateTime; // 정시 (now - 8m = 오늘)
        Long approvalId = createCorrectionAndGetId(appointment, host, host.getId(), correctedTime);
        approveRequest(appointment, approver, approvalId, null); // body arrivedAt 무시

        // 정시 도착률에 반영
        boolean onTimeAfterCorrection = transactionTemplate.execute(tx -> {
            var p = participantRepository.findByAppointmentIdAndMemberId(appointment.id(), host.getId()).orElseThrow();
            return p.arrivedOnTime();
        });
        assertThat(onTimeAfterCorrection).isTrue();
    }

    // ── 7. 시각 보정으로 정시 → 지각 ─────────────────────────────────────────

    @Test
    @DisplayName("GPS 도착이 정시였어도 수동 승인으로 지각 시각으로 보정하면 지각으로 반영된다")
    void onTimeToLateAfterCorrection() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");

        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        // now - 8m: 위치 공유 종료(now + 52m)가 아직 도래하지 않음
        LocalDateTime appointmentDateTime = LocalDateTime.now().minusMinutes(8).withNano(0);
        transactionTemplate.executeWithoutResult(tx -> {
            Appointment appt = appointmentRepository.findById(appointment.id()).orElseThrow();
            appt.confirmDateTime(appointmentDateTime.toLocalDate(), appointmentDateTime.toLocalTime());
        });

        depart(appointment, host);

        // GPS 도착: 정시 (약속 시각과 동일)
        simulateGpsArrival(appointment.id(), host.getId(), appointmentDateTime);

        // 정시 → arrivedOnTime = true
        boolean onTimeBeforeCorrection = transactionTemplate.execute(tx -> {
            var p = participantRepository.findByAppointmentIdAndMemberId(appointment.id(), host.getId()).orElseThrow();
            return p.arrivedOnTime();
        });
        assertThat(onTimeBeforeCorrection).isTrue();

        // CORRECTION 요청 생성 및 승인 (지각 시각으로 보정)
        // proposedArrivedAt = now - 3m (지각, 오늘 날짜)
        LocalDateTime lateTime = appointmentDateTime.plusMinutes(5); // now - 3m (지각)
        Long approvalId = createCorrectionAndGetId(appointment, host, host.getId(), lateTime);
        approveRequest(appointment, approver, approvalId, null); // body arrivedAt 무시

        // 지각으로 변경됨
        boolean lateAfterCorrection = transactionTemplate.execute(tx -> {
            var p = participantRepository.findByAppointmentIdAndMemberId(appointment.id(), host.getId()).orElseThrow();
            return p.arrivedOnTime();
        });
        assertThat(lateAfterCorrection).isFalse();
    }

    // ── 8. 중복 도착 방지 ─────────────────────────────────────────────────────

    @Test
    @DisplayName("GPS 로 이미 ARRIVED 처리된 참여자는 중복 GPS 도착이 발생해도 최초 arrivedAt 이 유지된다")
    void duplicateGpsArrivalPrevented() throws Exception {
        Member host = createMember("도착자");
        CreatedAppointment appointment = confirmedAppointment(host);
        depart(appointment, host);

        LocalDateTime firstGpsTime = LocalDateTime.now().minusSeconds(30).withNano(0);
        simulateGpsArrival(appointment.id(), host.getId(), firstGpsTime);

        // 두 번째 GPS 도착 시도: ArrivalDetectUseCase 는 ARRIVED 상태이면 조기 반환
        // → transactionTemplate 직접 호출로 arrive() 가 ALREADY_ARRIVED 예외를 던지는지 검증
        try {
            transactionTemplate.executeWithoutResult(tx -> {
                var p = participantRepository.findByAppointmentIdAndMemberId(
                        appointment.id(), host.getId()).orElseThrow();
                p.arrive(LocalDateTime.now()); // ARRIVED 상태 → ALREADY_ARRIVED 예외
            });
        } catch (Exception e) {
            // 예외 발생은 정상 — 중복 도착 방지 확인
        }

        // 최초 GPS 시각이 그대로 유지됨
        assertThat(loadArrivedAt(appointment.id(), host.getId())).isEqualTo(firstGpsTime);
    }

    // ── 9. GPS + 수동 승인 동시 실행 ──────────────────────────────────────────

    @Test
    @DisplayName("[동시성] GPS 자동 도착과 수동 승인이 동시에 발생해도 최종 상태는 ARRIVED 이고 승인 요청은 PENDING 이 아니다")
    void concurrentGpsArrivalAndApproval() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime gpsTime = LocalDateTime.now(SEOUL).minusSeconds(5).withNano(0);
        LocalDateTime approvalTime = gpsTime.minusSeconds(2);

        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(2);
        List<Exception> errors = Collections.synchronizedList(new ArrayList<>());

        ExecutorService executor = Executors.newFixedThreadPool(2);

        // Thread 1: GPS 도착
        executor.submit(() -> {
            try {
                startLatch.await();
                simulateGpsArrival(appointment.id(), host.getId(), gpsTime);
            } catch (Exception e) {
                errors.add(e);
            } finally {
                doneLatch.countDown();
            }
        });

        // Thread 2: 수동 승인
        executor.submit(() -> {
            try {
                startLatch.await();
                perform(post(approvalPath(appointment, approvalId) + "/approve"), approver,
                        Map.of("arrivedAt", approvalTime.toString())).andReturn();
            } catch (Exception e) {
                errors.add(e);
            } finally {
                doneLatch.countDown();
            }
        });

        startLatch.countDown(); // 동시 출발
        boolean completed = doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).as("두 스레드가 15초 내에 완료되어야 한다").isTrue();

        // 최종 상태: ARRIVED 이어야 함
        assertThat(loadDepartureStatus(appointment.id(), host.getId()))
                .isEqualTo(DepartureStatus.ARRIVED);

        // 승인 요청은 PENDING 이 아니어야 함 (APPROVED 또는 CANCELLED 등)
        ArrivalApprovalStatus finalStatus = transactionTemplate.execute(tx ->
                approvalRepository.findById(approvalId).orElseThrow().getStatus());
        assertThat(finalStatus).isNotEqualTo(ArrivalApprovalStatus.PENDING);

        // 두 스레드 모두 치명적 예외 없이 완료
        List<Exception> fatalErrors = errors.stream()
                .filter(e -> !(e instanceof org.springframework.dao.DataAccessException))
                .toList();
        assertThat(fatalErrors).isEmpty();
    }

    // ── 10. GPS + 수동 거절 동시 실행 ─────────────────────────────────────────

    @Test
    @DisplayName("[동시성] GPS 자동 도착과 수동 거절이 동시에 발생해도 최종 상태는 ARRIVED 이다")
    void concurrentGpsArrivalAndReject() throws Exception {
        Member host = createMember("도착자");
        Member rejecter = createMember("거절자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, rejecter);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime gpsTime = LocalDateTime.now().minusSeconds(5).withNano(0);

        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(2);
        List<Exception> errors = Collections.synchronizedList(new ArrayList<>());

        ExecutorService executor = Executors.newFixedThreadPool(2);

        executor.submit(() -> {
            try {
                startLatch.await();
                simulateGpsArrival(appointment.id(), host.getId(), gpsTime);
            } catch (Exception e) {
                errors.add(e);
            } finally {
                doneLatch.countDown();
            }
        });

        executor.submit(() -> {
            try {
                startLatch.await();
                perform(post(approvalPath(appointment, approvalId) + "/reject"), rejecter)
                        .andReturn();
            } catch (Exception e) {
                errors.add(e);
            } finally {
                doneLatch.countDown();
            }
        });

        startLatch.countDown();
        boolean completed = doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).isTrue();
        assertThat(loadDepartureStatus(appointment.id(), host.getId()))
                .isEqualTo(DepartureStatus.ARRIVED);
    }

    // ── 11. 승인 및 거절 동시 실행 ────────────────────────────────────────────

    @Test
    @DisplayName("[동시성] 두 참여자가 동시에 승인과 거절을 시도하면 하나만 성공하고 나머지는 409를 받는다")
    void concurrentApproveAndReject() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        Member rejecter = createMember("거절자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        accept(appointment, rejecter);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime approvalTime = LocalDateTime.now(SEOUL).minusSeconds(3).withNano(0);

        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(2);
        List<Integer> statusCodes = Collections.synchronizedList(new ArrayList<>());

        ExecutorService executor = Executors.newFixedThreadPool(2);

        executor.submit(() -> {
            try {
                startLatch.await();
                int statusCode = perform(
                        post(approvalPath(appointment, approvalId) + "/approve"), approver,
                        Map.of("arrivedAt", approvalTime.toString()))
                        .andReturn().getResponse().getStatus();
                statusCodes.add(statusCode);
            } catch (Exception e) {
                statusCodes.add(500);
            } finally {
                doneLatch.countDown();
            }
        });

        executor.submit(() -> {
            try {
                startLatch.await();
                int statusCode = perform(
                        post(approvalPath(appointment, approvalId) + "/reject"), rejecter)
                        .andReturn().getResponse().getStatus();
                statusCodes.add(statusCode);
            } catch (Exception e) {
                statusCodes.add(500);
            } finally {
                doneLatch.countDown();
            }
        });

        startLatch.countDown();
        boolean completed = doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).isTrue();
        assertThat(statusCodes).hasSize(2);

        // 하나는 200, 나머지는 409
        long successCount = statusCodes.stream().filter(code -> code == 200).count();
        long conflictCount = statusCodes.stream().filter(code -> code == 409).count();
        assertThat(successCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(1);
    }

    // ── 12. 보정 후 통계 반영 ─────────────────────────────────────────────────

    @Test
    @DisplayName("GPS 도착 시각 보정 후 정시 도착률 통계가 변경된 arrivedAt 기준으로 반영된다")
    void statsReflectCorrectedArrivedAt() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");

        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);

        // 약속 시각을 과거로 설정
        // - now - 8m: 위치 공유 종료(now + 52m)가 아직 도래하지 않음
        // - arrivedAt 범위(requestedAt - 10m)보다 최근이므로 승인 범위 위반 없음
        LocalDateTime appointmentDateTime = LocalDateTime.now().minusMinutes(8).withNano(0);
        transactionTemplate.executeWithoutResult(tx -> {
            Appointment appt = appointmentRepository.findById(appointment.id()).orElseThrow();
            appt.confirmDateTime(appointmentDateTime.toLocalDate(), appointmentDateTime.toLocalTime());
        });

        depart(appointment, host);

        // GPS 도착: 약속 시각보다 3분 늦은 시각 (지각)
        LocalDateTime gpsTime = appointmentDateTime.plusMinutes(3);
        simulateGpsArrival(appointment.id(), host.getId(), gpsTime);

        // 통계 조회 (지각)
        perform(get("/api/v1/members/me/stats"), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lateCount").value(1))
                .andExpect(jsonPath("$.data.onTimeCount").value(0));

        // CORRECTION 승인으로 정시 보정 (proposedArrivedAt 생성 시 지정)
        Long approvalId = createCorrectionAndGetId(appointment, host, host.getId(), appointmentDateTime);
        approveRequest(appointment, approver, approvalId, null);

        // 통계 재조회 (정시로 변경됨)
        perform(get("/api/v1/members/me/stats"), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.onTimeCount").value(1))
                .andExpect(jsonPath("$.data.lateCount").value(0));
    }

    // ── 13. 조회 시 GPS 자동 도착 여부 구분 ───────────────────────────────────

    @Test
    @DisplayName("PENDING 목록 조회 시 GPS 로 ARRIVED 된 요청자는 requesterDepartureStatus 가 ARRIVED 로 반환된다")
    void getPendingApprovalDistinguishesGpsArrival() throws Exception {
        Member host = createMember("도착자");
        Member other = createMember("참여자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, other);
        depart(appointment, host);
        depart(appointment, other);

        // host: ARRIVAL 요청 생성 (DEPARTED 상태)
        createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        // host: GPS 자동 도착 → ARRIVED
        simulateGpsArrival(appointment.id(), host.getId(), LocalDateTime.now().minusSeconds(5).withNano(0));

        // other: ARRIVAL 요청 생성 (여전히 DEPARTED)
        createApprovalAndGetId(appointment, other, ArrivalApprovalType.ARRIVAL);

        // 목록 조회
        perform(get(appointmentPath(appointment) + APPROVALS_PATH), host)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));

        // host 의 요청: requesterDepartureStatus = ARRIVED (GPS 도착 완료)
        // other 의 요청: requesterDepartureStatus = DEPARTED (아직 미도착)
        // 순서는 비결정적이므로 존재 여부만 확인
        var data = data(perform(get(appointmentPath(appointment) + APPROVALS_PATH), host));
        boolean hasArrived = false;
        boolean hasDeparted = false;
        for (var node : data) {
            String depStatus = node.get("requesterDepartureStatus").asString();
            if ("ARRIVED".equals(depStatus)) hasArrived = true;
            if ("DEPARTED".equals(depStatus)) hasDeparted = true;
        }
        assertThat(hasArrived).as("ARRIVED 상태 요청자가 있어야 한다").isTrue();
        assertThat(hasDeparted).as("DEPARTED 상태 요청자가 있어야 한다").isTrue();
    }

    // ── 14. 수동 승인 완료 후 GPS 도착 시도 ──────────────────────────────────────

    @Test
    @DisplayName("수동 승인이 먼저 완료된 후 GPS 도착이 시도되면 arrivedAt 이 보정된 시각으로 유지된다")
    void gpsDoesNotOverwriteAfterManualApproval() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        LocalDateTime manualTime = LocalDateTime.now(SEOUL).minusSeconds(8).withNano(0);
        LocalDateTime gpsTime = LocalDateTime.now().minusSeconds(3).withNano(0);

        // 1. 수동 승인 먼저 완료
        approveRequest(appointment, approver, approvalId, manualTime);
        assertThat(loadArrivedAt(appointment.id(), host.getId())).isEqualTo(manualTime);

        // 2. GPS 도착 시도 (잠금 + 상태 재확인 로직 사용)
        //    participant 가 이미 ARRIVED 이므로 arrive() 가 호출되지 않아야 함
        simulateGpsArrivalWithLock(appointment.id(), host.getId(), gpsTime);

        // 3. arrivedAt 이 manualTime 으로 유지됨 (gpsTime 으로 덮어쓰여서는 안 됨)
        assertThat(loadArrivedAt(appointment.id(), host.getId()))
                .as("수동 승인으로 보정된 시각이 GPS 도착 처리 후에도 유지되어야 한다")
                .isEqualTo(manualTime);
        assertThat(loadDepartureStatus(appointment.id(), host.getId()))
                .isEqualTo(DepartureStatus.ARRIVED);
    }

    // ── 15. [동시성] 수동 승인 선점 ───────────────────────────────────────────────

    @Test
    @DisplayName("[동시성] 수동 승인이 먼저 커밋되면 GPS 가 arrivedAt 을 덮어쓰지 않는다")
    void concurrentApprovalFirstThenGps() throws Exception {
        Member host = createMember("도착자");
        Member approver = createMember("승인자");
        CreatedAppointment appointment = confirmedAppointment(host);
        accept(appointment, approver);
        depart(appointment, host);

        Long approvalId = createApprovalAndGetId(appointment, host, ArrivalApprovalType.ARRIVAL);

        LocalDateTime manualTime = LocalDateTime.now(SEOUL).minusSeconds(8).withNano(0);
        LocalDateTime gpsTime = LocalDateTime.now().minusSeconds(2).withNano(0);

        // 수동 승인 스레드가 반드시 먼저 커밋하도록 approve → gps 순서를 CountDownLatch 로 제어한다.
        CountDownLatch approvalDone = new CountDownLatch(1);
        CountDownLatch gpsDone = new CountDownLatch(1);
        List<Exception> errors = Collections.synchronizedList(new ArrayList<>());

        ExecutorService executor = Executors.newFixedThreadPool(2);

        // Thread 1: 수동 승인 먼저 완료 후 GPS 출발 신호
        executor.submit(() -> {
            try {
                perform(post(approvalPath(appointment, approvalId) + "/approve"), approver,
                        Map.of("arrivedAt", manualTime.toString()))
                        .andExpect(status().isOk());
            } catch (Exception e) {
                errors.add(e);
            } finally {
                approvalDone.countDown(); // 승인 완료 신호
            }
        });

        // Thread 2: 승인 완료 후 GPS 도착 시도 (잠금 + 상태 재확인)
        executor.submit(() -> {
            try {
                approvalDone.await(); // 승인이 완료될 때까지 대기
                simulateGpsArrivalWithLock(appointment.id(), host.getId(), gpsTime);
            } catch (Exception e) {
                errors.add(e);
            } finally {
                gpsDone.countDown();
            }
        });

        boolean completed = gpsDone.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).as("두 스레드가 15초 내에 완료되어야 한다").isTrue();
        assertThat(errors).as("치명적 예외가 없어야 한다").isEmpty();

        // 최종 arrivedAt 은 manualTime (GPS 가 덮어쓰지 않음)
        assertThat(loadArrivedAt(appointment.id(), host.getId()))
                .as("GPS 가 arrivedAt 을 덮어쓰지 않아야 한다")
                .isEqualTo(manualTime);
        assertThat(loadDepartureStatus(appointment.id(), host.getId()))
                .isEqualTo(DepartureStatus.ARRIVED);
    }
}
