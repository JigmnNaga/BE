package com.jigmnnaga.application.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    KAKAO_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "유효하지 않은 카카오 액세스 토큰입니다."),
    PLACE_SEARCH_FAILED(HttpStatus.BAD_GATEWAY, "장소 검색에 실패했습니다. 잠시 후 다시 시도해주세요."),
    PLACE_SEARCH_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "장소 검색 기능이 설정되지 않았습니다."),
    TRANSIT_ROUTE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "대중교통 경로 조회 기능이 설정되지 않았습니다."),
    TRANSIT_ROUTE_FAILED(HttpStatus.BAD_GATEWAY, "대중교통 경로 조회에 실패했습니다. 잠시 후 다시 시도해주세요."),
    TRANSIT_ROUTE_QUOTA_EXCEEDED(HttpStatus.SERVICE_UNAVAILABLE, "대중교통 경로 조회 요청 한도를 초과했습니다. 잠시 후 다시 시도해주세요."),
    KAKAO_UNLINK_FAILED(HttpStatus.BAD_GATEWAY, "카카오 계정 연결 해제에 실패했습니다. 잠시 후 다시 시도해주세요."),
    GOOGLE_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "유효하지 않은 구글 ID 토큰입니다."),
    GOOGLE_LOGIN_FAILED(HttpStatus.BAD_GATEWAY, "구글 로그인 확인에 실패했습니다. 잠시 후 다시 시도해주세요."),
    GOOGLE_LOGIN_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "구글 로그인 기능이 설정되지 않았습니다."),
    KAKAO_ACCOUNT_INFO_MISSING(HttpStatus.BAD_REQUEST, "카카오 동의 항목(닉네임)이 누락되어 로그인할 수 없습니다."),
    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 회원입니다."),
    INVALID_PROFILE_IMAGE_TYPE(HttpStatus.BAD_REQUEST, "프로필 이미지는 JPG, PNG, WEBP 형식만 업로드할 수 있습니다."),
    INVALID_PROFILE_IMAGE_KEY(HttpStatus.BAD_REQUEST, "발급받은 프로필 이미지 키만 사용할 수 있습니다."),
    PROFILE_IMAGE_NOT_UPLOADED(HttpStatus.BAD_REQUEST, "프로필 이미지 업로드가 완료되지 않았습니다."),
    MEMBER_LOCATION_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 기본 위치입니다."),
    MEMBER_LOCATION_LIMIT_EXCEEDED(HttpStatus.BAD_REQUEST, "기본 위치는 최대 10개까지 저장할 수 있습니다."),
    INVALID_LOCATION_SHARING_START_MINUTES(HttpStatus.BAD_REQUEST, "위치 공유 시작 시간은 10분, 30분, 60분 전 중에서만 선택할 수 있습니다."),
    EMPTY_PROFILE_UPDATE(HttpStatus.BAD_REQUEST, "수정할 닉네임 또는 프로필 이미지를 입력해주세요."),
    FILE_STORAGE_FAILED(HttpStatus.BAD_GATEWAY, "파일 저장소 요청에 실패했습니다. 잠시 후 다시 시도해주세요."),
    WITHDRAWN_MEMBER(HttpStatus.UNAUTHORIZED, "탈퇴한 회원입니다."),

    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다."),
    INVALID_ACCESS_TOKEN(HttpStatus.UNAUTHORIZED, "유효하지 않은 액세스 토큰입니다."),
    EXPIRED_ACCESS_TOKEN(HttpStatus.UNAUTHORIZED, "만료된 액세스 토큰입니다."),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "유효하지 않은 리프레시 토큰입니다. 다시 로그인해주세요."),
    EXPIRED_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "만료된 리프레시 토큰입니다. 다시 로그인해주세요."),

    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내부 오류가 발생했습니다. 잠시 후 다시 시도해주세요."),

    INVALID_INPUT_VALUE(HttpStatus.BAD_REQUEST, "잘못된 입력값입니다."),
    REQUEST_NOT_SUPPORTED(HttpStatus.BAD_REQUEST, "요청을 처리할 수 없습니다."),
    DUPLICATE_CANDIDATE_DATE(HttpStatus.BAD_REQUEST, "후보 날짜가 중복되었습니다."),
    PAST_CANDIDATE_DATE(HttpStatus.BAD_REQUEST, "지난 날짜는 후보 날짜로 선택할 수 없습니다."),
    INVALID_CANDIDATE_DATES(HttpStatus.BAD_REQUEST, "날짜 선택 방식에 맞지 않는 후보 날짜입니다."),
    CANDIDATE_DATE_BEFORE_RESPONSE_DEADLINE(HttpStatus.BAD_REQUEST, "후보 날짜는 응답 기한 당일 또는 이후여야 합니다. 응답 기한을 먼저 변경해주세요."),
    INVALID_CANDIDATE_LOCATION_COUNT(HttpStatus.BAD_REQUEST, "후보 장소는 1개 이상 5개 이하여야 합니다."),
    INVALID_CANDIDATE_LOCATION(HttpStatus.BAD_REQUEST, "약속의 후보 장소가 아닙니다."),
    INVALID_RESPONSE_DEADLINE(HttpStatus.BAD_REQUEST, "응답 기한은 현재 이후이면서 첫 후보 날짜 당일까지여야 합니다."),
    INVITE_CODE_GENERATION_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "초대 코드 생성에 실패했습니다."),

    INVITE_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 초대 링크입니다."),
    INVITE_EXPIRED(HttpStatus.BAD_REQUEST, "응답 기한이 지나 만료된 초대 링크입니다."),
    HOST_CANNOT_RESPOND(HttpStatus.BAD_REQUEST, "방장은 초대에 응답할 수 없습니다."),
    ALREADY_RESPONDED(HttpStatus.CONFLICT, "이미 초대에 응답했습니다."),
    KICKED_MEMBER_CANNOT_REJOIN(HttpStatus.FORBIDDEN, "내보내진 약속방에는 다시 참여할 수 없습니다."),

    NOT_APPOINTMENT_PARTICIPANT(HttpStatus.FORBIDDEN, "약속에 참여한 멤버만 이용할 수 있습니다."),
    APPOINTMENT_CANCELED(HttpStatus.BAD_REQUEST, "취소된 약속입니다."),
    NOT_APPOINTMENT_HOST(HttpStatus.FORBIDDEN, "방장만 이용할 수 있습니다."),
    NEW_HOST_REQUIRED(HttpStatus.BAD_REQUEST, "방장은 나가기 전에 새 방장을 지정해야 합니다."),
    LAST_MEMBER_CANNOT_LEAVE(HttpStatus.BAD_REQUEST, "혼자 남은 약속방은 나갈 수 없습니다. 약속방을 삭제해주세요."),
    INVALID_PREVIOUS_MEMBER(HttpStatus.BAD_REQUEST, "이전 약속에 함께한 다른 멤버만 초대할 수 있습니다."),
    DEVICE_TOKEN_NOT_FOUND(HttpStatus.NOT_FOUND, "등록되지 않은 기기 토큰입니다."),
    NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 알림입니다."),
    TRAVEL_DESTINATION_NOT_CONFIRMED(HttpStatus.BAD_REQUEST, "약속 일정과 세부 장소가 확정된 후에 이동수단을 선택할 수 있습니다."),
    TRAVEL_MODE_TIME_PASSED(HttpStatus.BAD_REQUEST, "약속 시간이 지나 이동수단을 변경할 수 없습니다."),
    DEPARTURE_LOCATION_NOT_REGISTERED(HttpStatus.BAD_REQUEST, "출발 위치를 먼저 등록해야 합니다."),
    INVALID_TARGET_MEMBER(HttpStatus.BAD_REQUEST, "약속에 참여 중인 다른 멤버만 선택할 수 있습니다."),
    INVALID_CONFIRMED_DATE(HttpStatus.BAD_REQUEST, "후보 날짜에 포함되지 않은 날짜는 확정할 수 없습니다."),
    CONFIRMATION_INCOMPLETE(HttpStatus.BAD_REQUEST, "날짜·시간, 장소, 세부 장소를 모두 정한 뒤 약속을 확정할 수 있습니다."),
    ALREADY_CONFIRMED(HttpStatus.CONFLICT, "이미 확정된 약속입니다."),
    CONFIRMED_TIME_PASSED(HttpStatus.BAD_REQUEST, "이미 지난 시각으로는 약속을 확정할 수 없습니다."),
    APPOINTMENT_NOT_CONFIRMED(HttpStatus.BAD_REQUEST, "약속 일정과 세부 장소가 확정된 후에 참석 응답할 수 있습니다."),
    APPOINTMENT_TIME_PASSED(HttpStatus.BAD_REQUEST, "약속 시간이 지나 참석 응답을 변경할 수 없습니다."),
    INVALID_ATTENDANCE_STATUS(HttpStatus.BAD_REQUEST, "참석, 불참 또는 일정 조율 요청으로만 응답할 수 있습니다."),
    INVALID_CONFIRMED_LOCATION(HttpStatus.BAD_REQUEST, "약속의 후보 장소가 아닌 장소는 확정할 수 없습니다."),
    INVALID_AVAILABLE_DATE(HttpStatus.BAD_REQUEST, "후보 날짜에 포함되지 않은 날짜입니다."),
    DUPLICATE_AVAILABLE_DATE(HttpStatus.BAD_REQUEST, "같은 날짜를 중복해서 선택할 수 없습니다."),
    EMPTY_SCHEDULE_UPDATE(HttpStatus.BAD_REQUEST, "저장할 가능 시간 또는 희망 장소를 입력해주세요."),
    INVALID_AVAILABLE_TIME(HttpStatus.BAD_REQUEST, "시작 시간은 종료 시간보다 빨라야 합니다."),
    SCHEDULE_RESPONSE_DEADLINE_PASSED(HttpStatus.BAD_REQUEST, "응답 기한이 지나 가능 시간을 제출하거나 수정할 수 없습니다."),
    INVALID_SLOT_MINUTES(HttpStatus.BAD_REQUEST, "시간표 슬롯 단위는 30분 또는 60분만 가능합니다."),
    INVALID_SUBSCRIPTION_DESTINATION(HttpStatus.BAD_REQUEST, "구독할 수 없는 채널입니다."),
    INVALID_CHAT_MESSAGE(HttpStatus.BAD_REQUEST, "메시지는 1자 이상 1000자 이하로 입력해주세요."),
    INVALID_PREFERRED_LOCATION(HttpStatus.BAD_REQUEST, "약속의 후보 장소가 아닙니다."),
    ALREADY_DEPARTED(HttpStatus.CONFLICT, "이미 출발한 상태입니다."),
    ALREADY_ARRIVED(HttpStatus.CONFLICT, "이미 도착한 상태입니다."),
    NOT_YET_DEPARTED(HttpStatus.BAD_REQUEST, "아직 출발하지 않았습니다."),
    DEPARTURE_LOCATION_LOCKED(HttpStatus.CONFLICT, "출발 이후에는 출발 위치를 변경할 수 없습니다."),
    NOT_DEPARTED(HttpStatus.FORBIDDEN, "출발 후에만 위치를 공유할 수 있습니다."),
    LOCATION_SHARING_STOPPED(HttpStatus.FORBIDDEN, "위치 공유를 종료한 상태입니다. 다시 켠 후 공유할 수 있습니다."),
    LOCATION_UPDATE_TOO_FREQUENT(HttpStatus.TOO_MANY_REQUESTS, "위치를 너무 자주 업데이트할 수 없습니다."),
    LOCATION_SHARING_DISABLED_BY_SETTING(HttpStatus.FORBIDDEN, "마이페이지에서 위치 공유를 꺼 두어 위치를 공유할 수 없습니다."),
    LOCATION_SHARING_ENDED(HttpStatus.FORBIDDEN, "약속이 종료되어 위치 공유가 끝났습니다.");

    private final HttpStatus httpStatus;
    private final String message;
}
