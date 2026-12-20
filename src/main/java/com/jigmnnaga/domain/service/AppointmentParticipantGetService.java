package com.jigmnnaga.domain.service;

import com.jigmnnaga.domain.entity.Appointment;
import com.jigmnnaga.domain.entity.AppointmentParticipant;
import com.jigmnnaga.domain.entity.Member;
import com.jigmnnaga.domain.entity.ParticipationStatus;
import com.jigmnnaga.domain.repository.AppointmentParticipantRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AppointmentParticipantGetService {

    private final AppointmentParticipantRepository appointmentParticipantRepository;

    public Optional<AppointmentParticipant> findByAppointmentAndMember(Appointment appointment, Member member) {
        return appointmentParticipantRepository.findByAppointmentAndMember(appointment, member);
    }

    public Optional<AppointmentParticipant> findAcceptedByAppointmentIdAndMemberId(Long appointmentId, Long memberId) {
        return appointmentParticipantRepository.findByAppointmentIdAndMemberId(appointmentId, memberId)
                .filter(participant -> participant.getStatus() == ParticipationStatus.ACCEPTED);
    }

    /**
     * 비관적 쓰기 잠금을 걸고 조회합니다.
     * 도착 확인 승인 처리 시 GPS 자동 도착과의 동시 수정을 직렬화합니다.
     */
    public Optional<AppointmentParticipant> findAcceptedByAppointmentIdAndMemberIdWithLock(
            Long appointmentId, Long memberId) {
        return appointmentParticipantRepository.findByAppointmentIdAndMemberIdAndStatusWithLock(
                appointmentId, memberId, ParticipationStatus.ACCEPTED);
    }

    public List<Long> findAllMutedMemberIdsByAppointmentId(Long appointmentId) {
        return appointmentParticipantRepository.findAllMutedMemberIdsByAppointmentId(appointmentId);
    }

    public List<AppointmentParticipant> findAllAcceptedWithMemberByAppointmentId(Long appointmentId) {
        return appointmentParticipantRepository.findAllWithMemberByAppointmentIdAndStatus(
                appointmentId, ParticipationStatus.ACCEPTED);
    }

    public List<AppointmentParticipant> findAllWithMemberByAppointment(Appointment appointment) {
        return appointmentParticipantRepository.findAllWithMemberByAppointment(appointment);
    }

    public List<AppointmentParticipant> findAllWithAppointmentByMemberId(Long memberId) {
        return appointmentParticipantRepository.findAllWithAppointmentByMemberId(memberId);
    }

    public List<AppointmentParticipant> findAllPendingWithAppointmentByMemberId(Long memberId) {
        return appointmentParticipantRepository.findAllWithAppointmentByMemberIdAndStatus(
                memberId, ParticipationStatus.PENDING);
    }

    public List<AppointmentParticipant> findAllAcceptedWithAppointmentByMemberId(Long memberId) {
        return appointmentParticipantRepository.findAllWithAppointmentByMemberIdAndStatus(
                memberId, ParticipationStatus.ACCEPTED);
    }

    public List<AppointmentParticipant> findAllAcceptedWithAppointmentByMemberIdAndConfirmedDateBetween(
            Long memberId, LocalDate startDate, LocalDate endDate) {
        return appointmentParticipantRepository.findAllWithAppointmentByMemberIdAndStatusAndConfirmedDateBetween(
                memberId, ParticipationStatus.ACCEPTED, startDate, endDate);
    }
}
