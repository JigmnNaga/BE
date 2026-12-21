package com.jigmnnaga.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@Entity
@Table(name = "member", uniqueConstraints = @UniqueConstraint(
        name = "uk_member_provider", columnNames = {"provider", "provider_id"}))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Member extends BaseEntity {

    private static final String WITHDRAWN_NICKNAME = "탈퇴한 사용자";
    private static final String WITHDRAWN_PROVIDER_ID_PREFIX = "withdrawn:";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private AuthProvider provider;

    @Column(nullable = false)
    private String providerId;

    @Column(nullable = false)
    private String nickname;

    private String profileImageUrl;

    private String profileImageKey;

    private String email;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @ColumnDefault("'OLIVE'")
    @Column(nullable = false, length = 20)
    private ProfileColor profileColor = ProfileColor.OLIVE;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    private LocalDateTime withdrawnAt;

    @ColumnDefault("true")
    @Column(nullable = false)
    private boolean locationSharingEnabled = true;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @ColumnDefault("'PARTICIPANTS'")
    @Column(nullable = false, length = 20)
    private LocationSharingScope locationSharingScope = LocationSharingScope.PARTICIPANTS;

    @ColumnDefault("30")
    @Column(name = "location_sharing_start_minutes", nullable = false)
    private int locationSharingStartMinutes = 30;

    @ColumnDefault("true")
    @Column(nullable = false)
    private boolean allNotificationsEnabled = true;

    @ColumnDefault("true")
    @Column(nullable = false)
    private boolean appointmentReminderEnabled = true;

    @ColumnDefault("true")
    @Column(nullable = false)
    private boolean departureTimeEnabled = true;

    @ColumnDefault("true")
    @Column(nullable = false)
    private boolean friendArrivalEnabled = true;

    @ColumnDefault("false")
    @Column(nullable = false)
    private boolean marketingEnabled = false;

    @Builder
    private Member(AuthProvider provider, String providerId, String nickname, String profileImageUrl, String email,
                   Role role) {
        this.provider = provider;
        this.providerId = providerId;
        this.nickname = nickname;
        this.profileImageUrl = profileImageUrl;
        this.email = email;
        this.role = role;
    }

    public void withdraw(LocalDateTime withdrawnAt) {
        // 같은 소셜 계정으로 다시 가입할 수 있도록 제공자 회원 ID를 비운다.
        this.providerId = WITHDRAWN_PROVIDER_ID_PREFIX + id;
        this.nickname = WITHDRAWN_NICKNAME;
        removeProfileImage();
        this.email = null;
        this.withdrawnAt = withdrawnAt;
    }

    public void updateNickname(String nickname) {
        this.nickname = nickname;
    }

    // 가입 당시 이메일 동의를 받지 못한 회원은 이후 로그인에서 받은 이메일로 채운다.
    public void fillEmailIfAbsent(String email) {
        if (this.email == null && email != null && !email.isBlank()) {
            this.email = email;
        }
    }

    public void changeProfileColor(ProfileColor profileColor) {
        this.profileColor = profileColor;
    }

    public void changeProfileImage(String profileImageKey) {
        this.profileImageKey = profileImageKey;
        this.profileImageUrl = null;
    }

    /** 마이페이지 위치 공유 설정상 약속 참여자에게 위치를 공유할 수 있는지 */
    public boolean allowsLocationSharing() {
        return locationSharingEnabled && locationSharingScope != LocationSharingScope.NONE;
    }

    public void updateLocationSharingSetting(boolean enabled, LocationSharingScope scope, int startMinutes) {
        this.locationSharingEnabled = enabled;
        this.locationSharingScope = scope;
        this.locationSharingStartMinutes = startMinutes;
    }

    public void updateNotificationSettings(boolean allNotificationsEnabled, boolean appointmentReminderEnabled,
                                           boolean departureTimeEnabled, boolean friendArrivalEnabled,
                                           boolean marketingEnabled) {
        this.allNotificationsEnabled = allNotificationsEnabled;
        this.appointmentReminderEnabled = appointmentReminderEnabled;
        this.departureTimeEnabled = departureTimeEnabled;
        this.friendArrivalEnabled = friendArrivalEnabled;
        this.marketingEnabled = marketingEnabled;
    }

    public boolean isPushAllowedFor(NotificationType type) {
        if (!allNotificationsEnabled) {
            return false;
        }
        return switch (type) {
            case INVITED, SCHEDULE_INPUT_REQUESTED, APPOINTMENT_CONFIRMED, APPOINTMENT_CHANGED,
                 APPOINTMENT_CANCELED, ATTENDANCE_REQUESTED, HOST_DELEGATED, KICKED,
                 VOTE_DEADLINE_SOON, RESPONSE_DEADLINE_CLOSED, APPOINTMENT_SOON, RESCHEDULE_REQUESTED
                 -> appointmentReminderEnabled;
            case DEPARTURE_INPUT_REQUESTED, DEPARTURE_PREPARATION_REMINDER, DEPARTURE_START_TIME_REMINDER
                 -> departureTimeEnabled;
            case DEPARTED, LATE_EXPECTED, ARRIVED
                 -> friendArrivalEnabled;
            case ARRIVAL_APPROVAL_REQUESTED, ARRIVAL_APPROVED, ARRIVAL_REJECTED,
                 ARRIVAL_APPROVAL_CANCELLED, CORRECTION_REQUESTED, CORRECTION_APPROVED, CORRECTION_REJECTED
                 -> friendArrivalEnabled;
        };
    }

    public void removeProfileImage() {
        this.profileImageKey = null;
        this.profileImageUrl = null;
    }

    public boolean isKakaoMember() {
        return provider == AuthProvider.KAKAO;
    }

    public boolean isWithdrawn() {
        return withdrawnAt != null;
    }
}
