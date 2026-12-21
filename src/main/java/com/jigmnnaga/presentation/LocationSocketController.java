package com.jigmnnaga.presentation;

import com.jigmnnaga.application.dto.request.LocationUpdateRequest;
import com.jigmnnaga.application.exception.BusinessException;
import com.jigmnnaga.application.exception.ErrorCode;
import com.jigmnnaga.application.usecase.LocationShareUseCase;
import com.jigmnnaga.global.response.CommonResponse;
import jakarta.validation.Valid;
import java.security.Principal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.stereotype.Controller;

@Slf4j
@Controller
@RequiredArgsConstructor
public class LocationSocketController {

    private final LocationShareUseCase locationShareUseCase;

    @MessageMapping("/appointments/{appointmentId}/location")
    public void updateLocation(
            @DestinationVariable Long appointmentId,
            @Payload @Valid LocationUpdateRequest request,
            Principal principal
    ) {
        locationShareUseCase.updateLocation(Long.valueOf(principal.getName()), appointmentId, request);
    }

    @MessageExceptionHandler(BusinessException.class)
    @SendToUser("/queue/errors")
    public CommonResponse<Void> handleBusinessException(
            BusinessException e,
            Principal principal,
            @Header(name = SimpMessageHeaderAccessor.DESTINATION_HEADER, required = false) String destination
    ) {
        // 앱으로만 가던 거부 사유를 서버에도 남겨, 마커가 안 뜰 때 "안 올라온 것"과 "서버가 거부한 것"을 구분한다.
        log.info("위치 업데이트 거부 code={} memberId={} destination={}",
                e.getErrorCode(), principal != null ? principal.getName() : null, destination);
        return CommonResponse.fail(e.getErrorCode());
    }

    @MessageExceptionHandler(MethodArgumentNotValidException.class)
    @SendToUser("/queue/errors")
    public CommonResponse<Void> handleInvalidMessage(
            MethodArgumentNotValidException e,
            Principal principal,
            @Header(name = SimpMessageHeaderAccessor.DESTINATION_HEADER, required = false) String destination
    ) {
        log.info("위치 업데이트 거부 code={} memberId={} destination={}",
                ErrorCode.INVALID_INPUT_VALUE, principal != null ? principal.getName() : null, destination);
        return CommonResponse.fail(ErrorCode.INVALID_INPUT_VALUE);
    }

    /**
     * BusinessException, MethodArgumentNotValidException 외의 예상치 못한 예외를 처리합니다.
     * STOMP ERROR 프레임 전송 및 세션 끊김을 방지하고 클라이언트에 에러 메시지를 전달합니다.
     */
    @MessageExceptionHandler(Exception.class)
    @SendToUser("/queue/errors")
    public CommonResponse<Void> handleUnexpectedException(Exception e) {
        log.warn("WebSocket 메시지 처리 중 예상치 못한 오류: {}", e.getMessage(), e);
        return CommonResponse.fail(ErrorCode.INTERNAL_SERVER_ERROR);
    }
}
