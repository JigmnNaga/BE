package com.jigmnnaga.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.entity.ArrivalApprovalStatus;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.domain.repository.AppointmentRepository;
import com.jigmnnaga.domain.repository.ArrivalApprovalRequestRepository;
import com.jigmnnaga.support.IntegrationTestSupport;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * ArrivalApprovalRequest DB 제약 및 Repository 통합 테스트.
 *
 * <p>Entity 상태 전이는 {@link com.jigmnnaga.domain.entity.ArrivalApprovalRequestTest} 에서,
 * DB 레벨 제약(pending_key UNIQUE 등)은 이 클래스에서 검증한다.</p>
 */
class ArrivalApprovalRequestIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private ArrivalApprovalRequestRepository arrivalApprovalRequestRepository;

    @Autowired
    private AppointmentRepository appointmentRepository;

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

    private ArrivalApprovalRequest savePendingRequest(Appointment appointment, Member requester,
                                                       ArrivalApprovalType type) {
        return transactionTemplate.execute(tx -> {
            ArrivalApprovalRequest request = ArrivalApprovalRequest.builder()
                    .appointment(appointment)
                    .requester(requester)
                    .type(type)
                    .requestedAt(LocalDateTime.now())
                    .build();
            return arrivalApprovalRequestRepository.save(request);
        });
    }

    // ── PENDING 중복 제약 (pending_key UNIQUE) ────────────────────────────────

    @Test
    @DisplayName("동일 약속·요청자·타입의 PENDING 요청이 이미 존재할 때 두 번째 저장 시 DB 제약 위반이 발생한다")
    void duplicatePendingRequestViolatesUniqueConstraint() throws Exception {
        Member host = createMember("도착자");
        CreatedAppointment created = confirmedAppointment(host);
        Appointment appointment = transactionTemplate.execute(tx ->
                appointmentRepository.findById(created.id()).orElseThrow());

        // 첫 번째 PENDING 요청 저장 성공
        savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);

        // 두 번째 동일 PENDING 요청 → pending_key UNIQUE 위반
        assertThatThrownBy(() -> savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("동일 약속·요청자는 pending_key 가 같아 ARRIVAL과 CORRECTION 동시 PENDING 불가 — DB 제약 위반")
    void sameRequesterArrivalAndCorrectionCannotCoexistAsPending() throws Exception {
        Member host = createMember("도착자");
        CreatedAppointment created = confirmedAppointment(host);
        Appointment appointment = transactionTemplate.execute(tx ->
                appointmentRepository.findById(created.id()).orElseThrow());

        // 첫 번째 PENDING 요청 저장 성공
        ArrivalApprovalRequest arrivalRequest = savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);
        assertThat(arrivalRequest.getId()).isNotNull();
        // pending_key: '{appointmentId}:{requesterId}'
        assertThat(arrivalRequest.getPendingKey()).isEqualTo(created.id() + ":" + host.getId());

        // 두 번째 요청 (타입만 다른 CORRECTION) → 동일한 pending_key 충돌 → DB 제약 위반
        assertThatThrownBy(() -> savePendingRequest(appointment, host, ArrivalApprovalType.CORRECTION))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("PENDING 요청이 취소된 후에는 같은 타입으로 새로운 PENDING 요청을 생성할 수 있다")
    void newPendingRequestAllowedAfterCancellation() throws Exception {
        Member host = createMember("도착자");
        CreatedAppointment created = confirmedAppointment(host);
        Appointment appointment = transactionTemplate.execute(tx ->
                appointmentRepository.findById(created.id()).orElseThrow());

        // 첫 번째 요청 저장 후 취소
        ArrivalApprovalRequest first = savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);
        transactionTemplate.executeWithoutResult(tx -> {
            ArrivalApprovalRequest found = arrivalApprovalRequestRepository.findById(first.getId()).orElseThrow();
            found.cancel(LocalDateTime.now());
        });

        // 취소 후 pending_key 가 null 이 되어 새 요청 가능
        ArrivalApprovalRequest second = savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);
        assertThat(second.getId()).isNotNull();
        assertThat(second.getStatus()).isEqualTo(ArrivalApprovalStatus.PENDING);
    }

    @Test
    @DisplayName("PENDING 요청이 승인된 후에는 같은 타입으로 새로운 PENDING 요청을 생성할 수 있다")
    void newPendingRequestAllowedAfterApproval() throws Exception {
        Member host = createMember("도착자");
        Member approverMember = createMember("승인자");
        CreatedAppointment created = confirmedAppointment(host);
        Appointment appointment = transactionTemplate.execute(tx ->
                appointmentRepository.findById(created.id()).orElseThrow());

        ArrivalApprovalRequest first = savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);
        transactionTemplate.executeWithoutResult(tx -> {
            Appointment appt = appointmentRepository.findById(created.id()).orElseThrow();
            ArrivalApprovalRequest found = arrivalApprovalRequestRepository.findById(first.getId()).orElseThrow();
            found.approve(approverMember, LocalDateTime.now(), LocalDateTime.now().minusMinutes(5));
        });

        // 승인 후 pending_key 가 null 이 되어 새 요청 가능
        ArrivalApprovalRequest second = savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);
        assertThat(second.getId()).isNotNull();
    }

    // ── Repository 조회 메서드 ─────────────────────────────────────────────────

    @Test
    @DisplayName("약속·요청자·타입·상태로 PENDING 요청을 조회할 수 있다")
    void findPendingByAppointmentAndRequesterAndType() throws Exception {
        Member host = createMember("도착자");
        CreatedAppointment created = confirmedAppointment(host);
        Appointment appointment = transactionTemplate.execute(tx ->
                appointmentRepository.findById(created.id()).orElseThrow());

        savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);

        Optional<ArrivalApprovalRequest> found = transactionTemplate.execute(tx ->
                arrivalApprovalRequestRepository.findByAppointmentIdAndRequesterIdAndTypeAndStatus(
                        created.id(), host.getId(), ArrivalApprovalType.ARRIVAL, ArrivalApprovalStatus.PENDING));

        assertThat(found).isPresent();
        assertThat(found.get().getType()).isEqualTo(ArrivalApprovalType.ARRIVAL);
        assertThat(found.get().getStatus()).isEqualTo(ArrivalApprovalStatus.PENDING);
    }

    @Test
    @DisplayName("약속별 PENDING 요청 전체를 조회할 수 있다")
    void findAllPendingByAppointmentId() throws Exception {
        Member host = createMember("도착자1");
        Member other = createMember("도착자2");
        CreatedAppointment created = confirmedAppointment(host);
        Appointment appointment = transactionTemplate.execute(tx ->
                appointmentRepository.findById(created.id()).orElseThrow());

        savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);
        savePendingRequest(appointment, other, ArrivalApprovalType.ARRIVAL);

        List<ArrivalApprovalRequest> pending = transactionTemplate.execute(tx ->
                arrivalApprovalRequestRepository.findAllByAppointmentIdAndStatus(
                        created.id(), ArrivalApprovalStatus.PENDING));

        assertThat(pending).hasSize(2);
    }

    @Test
    @DisplayName("거절 이력 중 가장 최근 거절 시각을 가진 요청을 조회할 수 있다")
    void findLatestRejectedRequest() throws Exception {
        Member host = createMember("도착자");
        Member approverMember = createMember("거절자");
        CreatedAppointment created = confirmedAppointment(host);
        Appointment appointment = transactionTemplate.execute(tx ->
                appointmentRepository.findById(created.id()).orElseThrow());

        // 첫 번째 요청 → 거절
        ArrivalApprovalRequest first = savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime firstRejectedAt = LocalDateTime.of(2024, 6, 1, 14, 0);
        transactionTemplate.executeWithoutResult(tx -> {
            ArrivalApprovalRequest found = arrivalApprovalRequestRepository.findById(first.getId()).orElseThrow();
            found.reject(approverMember, firstRejectedAt);
        });

        // 두 번째 요청 → 거절 (더 최근)
        ArrivalApprovalRequest second = savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);
        LocalDateTime secondRejectedAt = LocalDateTime.of(2024, 6, 1, 14, 30);
        transactionTemplate.executeWithoutResult(tx -> {
            ArrivalApprovalRequest found = arrivalApprovalRequestRepository.findById(second.getId()).orElseThrow();
            found.reject(approverMember, secondRejectedAt);
        });

        Optional<ArrivalApprovalRequest> latest = transactionTemplate.execute(tx ->
                arrivalApprovalRequestRepository
                        .findFirstByAppointmentIdAndRequesterIdAndTypeAndStatusOrderByRejectedAtDesc(
                                created.id(), host.getId(), ArrivalApprovalType.ARRIVAL,
                                ArrivalApprovalStatus.REJECTED));

        assertThat(latest).isPresent();
        assertThat(latest.get().getRejectedAt()).isEqualTo(secondRejectedAt);
    }

    @Test
    @DisplayName("완료된 요청은 삭제되지 않고 이력으로 보관된다")
    void completedRequestsAreRetained() throws Exception {
        Member host = createMember("도착자");
        Member approverMember = createMember("승인자");
        CreatedAppointment created = confirmedAppointment(host);
        Appointment appointment = transactionTemplate.execute(tx ->
                appointmentRepository.findById(created.id()).orElseThrow());

        ArrivalApprovalRequest request = savePendingRequest(appointment, host, ArrivalApprovalType.ARRIVAL);
        transactionTemplate.executeWithoutResult(tx -> {
            ArrivalApprovalRequest found = arrivalApprovalRequestRepository.findById(request.getId()).orElseThrow();
            found.approve(approverMember, LocalDateTime.now(), LocalDateTime.now().minusMinutes(3));
        });

        // APPROVED 이후에도 조회 가능해야 한다
        Optional<ArrivalApprovalRequest> retained = transactionTemplate.execute(tx ->
                arrivalApprovalRequestRepository.findById(request.getId()));

        assertThat(retained).isPresent();
        assertThat(retained.get().getStatus()).isEqualTo(ArrivalApprovalStatus.APPROVED);
    }
}
