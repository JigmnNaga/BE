package com.jigmnnaga.domain.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;

@Getter
@Entity
@Table(name = "appointment")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Appointment extends BaseEntity {

    /** 약속 시각으로부터 이 시간이 지나면 약속이 끝난 것으로 보고 위치 공유를 마감한다. */
    public static final Duration LOCATION_SHARING_END_AFTER = Duration.ofHours(1);

    /** 약속 시각으로부터 이 시간이 지나면 도착하지 않은 참석자가 있어도 약속을 끝난 것(자동 완료)으로 본다. */
    public static final Duration COMPLETION_DELAY = Duration.ofHours(24);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 30)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DateSelectionType dateSelectionType;

    @Column(nullable = false)
    private LocalDateTime responseDeadline;

    @Column(nullable = false, unique = true)
    private String inviteCode;

    private LocalDate confirmedDate;

    private LocalTime confirmedTime;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "confirmed_location_id")
    private AppointmentCandidateLocation confirmedLocation;

    private String detailPlaceName;

    private String detailPlaceAddress;

    private Double detailPlaceLatitude;

    private Double detailPlaceLongitude;

    @ColumnDefault("false")
    @Column(nullable = false)
    private boolean canceled = false;

    private LocalDateTime deadlineReminderSentAt;

    private LocalDateTime deadlineClosedNotifiedAt;

    private LocalDateTime preAppointmentNotifiedAt;

    private LocalDateTime completedAt;

    // 방장이 최종 확정한 시각. 날짜·장소·세부 장소가 모두 저장돼 있어도 이 값이 없으면 확정 전이다.
    private LocalDateTime confirmedAt;

    // 약속 종료·취소로 위치 공유를 마감 처리한 시각. 스케줄러 중복 처리 방지용.
    private LocalDateTime locationSharingEndedAt;

    @OneToMany(mappedBy = "appointment", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<AppointmentCandidateDate> candidateDates = new ArrayList<>();

    @OneToMany(mappedBy = "appointment", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<AppointmentCandidateLocation> candidateLocations = new ArrayList<>();

    @OneToMany(mappedBy = "appointment", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<AppointmentParticipant> participants = new ArrayList<>();

    @Builder
    private Appointment(String title, DateSelectionType dateSelectionType,
                        LocalDateTime responseDeadline, String inviteCode) {
        this.title = title;
        this.dateSelectionType = dateSelectionType;
        this.responseDeadline = responseDeadline;
        this.inviteCode = inviteCode;
    }

    public void confirmDateTime(LocalDate confirmedDate, LocalTime confirmedTime) {
        boolean isChanged = !confirmedDate.equals(this.confirmedDate) || !confirmedTime.equals(this.confirmedTime);
        if (isChanged) {
            participants.forEach(AppointmentParticipant::resetAttendance);
            participants.forEach(AppointmentParticipant::resetDepartureUpcomingNotifHistory);
            participants.forEach(AppointmentParticipant::resetDepartureTimeNotifHistory);
            participants.forEach(AppointmentParticipant::resetLateNotifHistory);
            this.preAppointmentNotifiedAt = null;
            this.locationSharingEndedAt = null;
        }
        this.confirmedDate = confirmedDate;
        this.confirmedTime = confirmedTime;
    }

    public void confirmLocation(AppointmentCandidateLocation confirmedLocation, String detailPlaceName,
                                String detailPlaceAddress, Double detailPlaceLatitude, Double detailPlaceLongitude) {
        boolean isChanged = this.confirmedLocation != null
                && (!this.confirmedLocation.equals(confirmedLocation) || !Objects.equals(this.detailPlaceName, detailPlaceName));
        if (isChanged) {
            participants.forEach(AppointmentParticipant::resetAttendance);
        }
        this.confirmedLocation = confirmedLocation;
        this.detailPlaceName = detailPlaceName;
        this.detailPlaceAddress = detailPlaceAddress;
        this.detailPlaceLatitude = detailPlaceLatitude;
        this.detailPlaceLongitude = detailPlaceLongitude;
    }

    public void updateTitle(String title) {
        this.title = title;
    }

    public void updateCandidateDates(DateSelectionType dateSelectionType, List<LocalDate> newCandidateDates) {
        this.dateSelectionType = dateSelectionType;
        candidateDates.clear();
        newCandidateDates.forEach(date -> addCandidateDate(AppointmentCandidateDate.builder()
                .candidateDate(date)
                .build()));

        Set<LocalDate> dateSet = Set.copyOf(newCandidateDates);
        participants.forEach(participant -> participant.removeAvailabilitiesNotIn(dateSet));
        if (confirmedDate != null && !dateSet.contains(confirmedDate)) {
            this.confirmedDate = null;
            this.confirmedTime = null;
            participants.forEach(AppointmentParticipant::resetAttendance);
        }
    }

    public void updateCandidateLocations(Set<Long> keepLocationIds,
                                         List<AppointmentCandidateLocation> newLocations) {
        List<AppointmentCandidateLocation> removedLocations = candidateLocations.stream()
                .filter(location -> !keepLocationIds.contains(location.getId()))
                .toList();

        participants.forEach(participant -> participant.clearPreferredLocationIfIn(removedLocations));
        if (removedLocations.contains(confirmedLocation)) {
            clearConfirmedLocation();
        }
        candidateLocations.removeAll(removedLocations);
        newLocations.forEach(this::addCandidateLocation);
    }

    public void updateResponseDeadline(LocalDateTime responseDeadline) {
        if (!responseDeadline.equals(this.responseDeadline)) {
            this.deadlineReminderSentAt = null;
            this.deadlineClosedNotifiedAt = null;
        }
        this.responseDeadline = responseDeadline;
    }

    public void markDeadlineReminderSent(LocalDateTime sentAt) {
        this.deadlineReminderSentAt = sentAt;
    }

    public void markDeadlineClosedNotified(LocalDateTime notifiedAt) {
        this.deadlineClosedNotifiedAt = notifiedAt;
    }

    public void markPreAppointmentNotified(LocalDateTime notifiedAt) {
        this.preAppointmentNotifiedAt = notifiedAt;
    }

    public boolean hasAllConfirmationItems() {
        return confirmedDate != null && confirmedTime != null && confirmedLocation != null && detailPlaceName != null;
    }

    public void finalizeConfirmation(LocalDateTime confirmedAt) {
        this.confirmedAt = confirmedAt;
    }

    /**
     * 약속을 완료 처리하고, 끝내 도착하지 않은 참석자를 노쇼로 기록한다.
     *
     * @return 노쇼로 기록된 참여자 수
     */
    public int markCompleted(LocalDateTime completedAt) {
        this.completedAt = completedAt;
        return (int) participants.stream()
                .filter(AppointmentParticipant::markNoShowIfNotArrived)
                .count();
    }

    public Optional<Long> getHostMemberId() {
        return participants.stream()
                .filter(AppointmentParticipant::isHost)
                .map(participant -> participant.getMember().getId())
                .findFirst();
    }

    public List<Long> getAcceptedMemberIdsExcept(Long excludedMemberId) {
        return participants.stream()
                .filter(participant -> participant.getStatus() == ParticipationStatus.ACCEPTED)
                .map(participant -> participant.getMember().getId())
                .filter(memberId -> !memberId.equals(excludedMemberId))
                .toList();
    }

    public List<Long> getAcceptedAttendingMemberIdsExcept(Long excludedMemberId) {
        return participants.stream()
                .filter(p -> p.getStatus() == ParticipationStatus.ACCEPTED)
                .filter(p -> p.getAttendanceStatus() == AttendanceStatus.ATTENDING)
                .map(p -> p.getMember().getId())
                .filter(id -> !id.equals(excludedMemberId))
                .toList();
    }

    public Optional<AppointmentParticipant> findAcceptedParticipant(Long memberId) {
        return participants.stream()
                .filter(participant -> participant.getStatus() == ParticipationStatus.ACCEPTED)
                .filter(participant -> participant.getMember().getId().equals(memberId))
                .findFirst();
    }

    public Optional<AppointmentParticipant> findEarliestAcceptedParticipantExcept(AppointmentParticipant excluded) {
        return participants.stream()
                .filter(participant -> participant.getStatus() == ParticipationStatus.ACCEPTED)
                .filter(participant -> !participant.equals(excluded))
                .min(Comparator.comparing(AppointmentParticipant::getId));
    }

    public void delegateHost(AppointmentParticipant currentHost, AppointmentParticipant newHost) {
        currentHost.demoteToMember();
        newHost.promoteToHost();
    }

    public void removeParticipant(AppointmentParticipant participant) {
        participants.remove(participant);
    }

    public Optional<String> getHostNickname() {
        return participants.stream()
                .filter(AppointmentParticipant::isHost)
                .map(participant -> participant.getMember().getNickname())
                .findFirst();
    }

    public void cancel() {
        this.canceled = true;
    }

    /** 약속 시각 + 1시간. 확정 전이면 null. */
    public LocalDateTime getLocationSharingEndsAt() {
        return isConfirmed() ? getConfirmedDateTime().plus(LOCATION_SHARING_END_AFTER) : null;
    }

    public boolean isLocationSharingEnded(LocalDateTime now) {
        if (canceled || locationSharingEndedAt != null) {
            return true;
        }
        LocalDateTime endsAt = getLocationSharingEndsAt();
        return endsAt != null && !now.isBefore(endsAt);
    }

    /**
     * 위치 공유를 마감하고, 아직 도착하지 못한 채 위치를 공유하던 참여자의 공유를 끈다.
     *
     * @return 이번에 공유가 꺼진 참여자 (종료 이벤트 발송 대상)
     */
    public List<AppointmentParticipant> endLocationSharing(LocalDateTime endedAt) {
        this.locationSharingEndedAt = endedAt;
        List<AppointmentParticipant> stopped = participants.stream()
                .filter(participant -> participant.getStatus() == ParticipationStatus.ACCEPTED)
                .filter(participant -> participant.getDepartureStatus() == DepartureStatus.DEPARTED)
                .filter(AppointmentParticipant::isLocationSharingEnabled)
                .toList();
        stopped.forEach(AppointmentParticipant::stopLocationSharing);
        return stopped;
    }

    public void clearReferencesForDelete() {
        clearConfirmedLocation();
        participants.forEach(participant -> participant.clearPreferredLocationIfIn(candidateLocations));
    }

    public double getDestinationLatitude() {
        return detailPlaceLatitude != null ? detailPlaceLatitude : confirmedLocation.getLatitude();
    }

    public double getDestinationLongitude() {
        return detailPlaceLongitude != null ? detailPlaceLongitude : confirmedLocation.getLongitude();
    }

    public String getDestinationName() {
        return detailPlaceName != null ? detailPlaceName : confirmedLocation.getPlaceName();
    }

    public boolean isConfirmed() {
        return confirmedAt != null && hasAllConfirmationItems();
    }

    /**
     * 다가오는 약속인지 여부. 약속 시각 전이거나, 약속 시각이 지났어도 아직 진행 중이면 다가오는 약속이다.
     */
    public boolean isUpcoming(LocalDateTime now) {
        if (confirmedDate != null) {
            return !now.isAfter(getConfirmedDateTime()) || isInProgress(now);
        }
        return !getLastCandidateDate().isBefore(now.toLocalDate());
    }

    /**
     * 약속 시각이 지났지만 참석자(ATTENDING) 중 아직 도착하지 않은 사람이 있는 상태.
     * 최종 확정된 약속만 해당하며, 약속 시각 + 24시간(자동 완료 시점)이 지나면 도착하지 않은 사람이 있어도 끝난 것으로 본다.
     */
    public boolean isInProgress(LocalDateTime now) {
        if (!isConfirmed() || canceled || completedAt != null) {
            return false;
        }
        LocalDateTime appointmentTime = getConfirmedDateTime();
        return now.isAfter(appointmentTime)
                && now.isBefore(appointmentTime.plus(COMPLETION_DELAY))
                && hasAttendeeNotArrived();
    }

    private boolean hasAttendeeNotArrived() {
        // 출발하면 참석(ATTENDING)으로 바뀌므로, 참석 응답 없이 나온 사람도 여기에 포함된다.
        return participants.stream()
                .filter(participant -> participant.getStatus() == ParticipationStatus.ACCEPTED)
                .filter(participant -> participant.getAttendanceStatus() == AttendanceStatus.ATTENDING)
                .anyMatch(participant -> participant.getDepartureStatus() != DepartureStatus.ARRIVED);
    }

    public LocalDateTime getConfirmedDateTime() {
        return confirmedDate == null ? null : confirmedDate.atTime(confirmedTime);
    }

    public LocalDateTime getScheduledDateTime() {
        return confirmedDate == null ? getFirstCandidateDate().atStartOfDay() : getConfirmedDateTime();
    }

    public LocalDate getFirstCandidateDate() {
        return candidateDates.stream()
                .map(AppointmentCandidateDate::getCandidateDate)
                .min(LocalDate::compareTo)
                .orElseThrow();
    }

    public LocalDate getLastCandidateDate() {
        return candidateDates.stream()
                .map(AppointmentCandidateDate::getCandidateDate)
                .max(LocalDate::compareTo)
                .orElseThrow();
    }

    public int getAcceptedMemberCount() {
        return (int) participants.stream()
                .filter(participant -> participant.getStatus() == ParticipationStatus.ACCEPTED)
                .count();
    }

    public boolean isAppointmentTimePassed(LocalDateTime now) {
        return isConfirmed() && !now.isBefore(getConfirmedDateTime());
    }

    public boolean isInviteExpired(LocalDateTime now) {
        return !now.isBefore(responseDeadline);
    }

    private void clearConfirmedLocation() {
        confirmLocation(null, null, null, null, null);
    }

    public void addCandidateDate(AppointmentCandidateDate candidateDate) {
        candidateDates.add(candidateDate);
        candidateDate.assignAppointment(this);
    }

    public void addCandidateLocation(AppointmentCandidateLocation candidateLocation) {
        candidateLocations.add(candidateLocation);
        candidateLocation.assignAppointment(this);
    }

    public void addParticipant(AppointmentParticipant participant) {
        participants.add(participant);
        participant.assignAppointment(this);
    }
}
