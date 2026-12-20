package com.jigmnnaga.presentation;

import com.jigmnnaga.application.dto.request.ApproveArrivalApprovalRequest;
import com.jigmnnaga.application.dto.request.CreateArrivalApprovalRequest;
import com.jigmnnaga.application.dto.response.ArrivalApprovalCreateResponse;
import com.jigmnnaga.application.dto.response.ArrivalApprovalDetailResponse;
import com.jigmnnaga.application.dto.response.ArrivalApprovalResponse;
import com.jigmnnaga.application.dto.response.MyLatestArrivalApprovalResponse;
import com.jigmnnaga.application.dto.response.RejectionCooldownResponse;
import com.jigmnnaga.application.usecase.ApproveArrivalApprovalUseCase;
import com.jigmnnaga.application.usecase.CancelArrivalApprovalUseCase;
import com.jigmnnaga.application.usecase.CreateArrivalApprovalUseCase;
import com.jigmnnaga.application.usecase.GetArrivalApprovalUseCase;
import com.jigmnnaga.application.usecase.RejectArrivalApprovalUseCase;
import com.jigmnnaga.domain.entity.ArrivalApprovalType;
import com.jigmnnaga.global.auth.LoginMember;
import com.jigmnnaga.global.response.CommonResponse;
import com.jigmnnaga.global.response.ResponseMessage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "ArrivalApproval", description = "수동 도착 확인 요청·승인·거절·취소 API")
@RestController
@RequestMapping("/api/v1/appointments/{appointmentId}/arrival-approvals")
@RequiredArgsConstructor
public class ArrivalApprovalController {

    private final CreateArrivalApprovalUseCase createArrivalApprovalUseCase;
    private final ApproveArrivalApprovalUseCase approveArrivalApprovalUseCase;
    private final RejectArrivalApprovalUseCase rejectArrivalApprovalUseCase;
    private final CancelArrivalApprovalUseCase cancelArrivalApprovalUseCase;
    private final GetArrivalApprovalUseCase getArrivalApprovalUseCase;

    @Operation(summary = "도착 확인 요청 생성",
            description = "ARRIVAL: 출발(DEPARTED) 상태에서 최초 도착 확인 요청. CORRECTION: 도착(ARRIVED) 상태에서 도착 시각 보정 요청.")
    @PostMapping
    public CommonResponse<ArrivalApprovalCreateResponse> create(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @RequestBody @Valid CreateArrivalApprovalRequest request
    ) {
        Long approvalId = createArrivalApprovalUseCase.create(memberId, appointmentId, request);
        return CommonResponse.success(ResponseMessage.ARRIVAL_APPROVAL_CREATE_SUCCESS,
                new ArrivalApprovalCreateResponse(approvalId));
    }

    @Operation(summary = "도착 확인 요청 승인",
            description = "다른 참여자의 도착 확인 요청을 승인하고 도착 시각을 선택합니다. 도착 시각은 요청 시각 10분 전부터 현재까지 선택 가능합니다.")
    @PostMapping("/{approvalId}/approve")
    public CommonResponse<Void> approve(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @PathVariable Long approvalId,
            @RequestBody @Valid ApproveArrivalApprovalRequest request
    ) {
        approveArrivalApprovalUseCase.approve(memberId, appointmentId, approvalId, request);
        return CommonResponse.success(ResponseMessage.ARRIVAL_APPROVAL_APPROVE_SUCCESS);
    }

    @Operation(summary = "도착 확인 요청 거절",
            description = "다른 참여자의 도착 확인 요청을 거절합니다. 거절 후 1분 쿨타임 이후 요청자가 재요청할 수 있습니다.")
    @PostMapping("/{approvalId}/reject")
    public CommonResponse<Void> reject(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @PathVariable Long approvalId
    ) {
        rejectArrivalApprovalUseCase.reject(memberId, appointmentId, approvalId);
        return CommonResponse.success(ResponseMessage.ARRIVAL_APPROVAL_REJECT_SUCCESS);
    }

    @Operation(summary = "도착 확인 요청 취소",
            description = "본인이 보낸 도착 확인 요청을 취소합니다. PENDING 상태인 요청만 취소할 수 있습니다.")
    @DeleteMapping("/{approvalId}")
    public CommonResponse<Void> cancel(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @PathVariable Long approvalId
    ) {
        cancelArrivalApprovalUseCase.cancel(memberId, appointmentId, approvalId);
        return CommonResponse.success(ResponseMessage.ARRIVAL_APPROVAL_CANCEL_SUCCESS);
    }

    @Operation(summary = "PENDING 도착 확인 요청 목록 조회",
            description = "약속의 현재 PENDING 상태인 도착 확인 요청 목록을 조회합니다. 약속 참여자라면 누구나 조회할 수 있습니다.")
    @GetMapping
    public CommonResponse<List<ArrivalApprovalResponse>> getPendingApprovals(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId
    ) {
        List<ArrivalApprovalResponse> response = getArrivalApprovalUseCase.getPendingApprovals(memberId, appointmentId);
        return CommonResponse.success(ResponseMessage.ARRIVAL_APPROVALS_GET_SUCCESS, response);
    }

    @Operation(summary = "개별 도착 확인 요청 상태 조회",
            description = "approvalId로 도착 확인 요청을 조회합니다. PENDING·APPROVED·REJECTED·CANCELLED 모든 상태 조회 가능. "
                    + "앱 재실행 후 상태 복원에 사용합니다. 약속 참여자이면 조회할 수 있습니다.")
    @GetMapping("/{approvalId}")
    public CommonResponse<ArrivalApprovalDetailResponse> getDetail(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @PathVariable Long approvalId
    ) {
        ArrivalApprovalDetailResponse response = getArrivalApprovalUseCase.getDetail(memberId, appointmentId, approvalId);
        return CommonResponse.success(ResponseMessage.ARRIVAL_APPROVAL_DETAIL_GET_SUCCESS, response);
    }

    @Operation(summary = "거절 후 재요청 가능 시각 조회",
            description = "앱 재실행 후 거절 쿨타임(1분) 여부를 확인합니다. "
                    + "retryAvailableAt이 null이면 즉시 재요청 가능. "
                    + "type 파라미터로 ARRIVAL·CORRECTION 각각 조회할 수 있습니다.")
    @GetMapping("/cooldown")
    public CommonResponse<RejectionCooldownResponse> getCooldown(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId,
            @RequestParam ArrivalApprovalType type
    ) {
        RejectionCooldownResponse response = getArrivalApprovalUseCase.getCooldown(memberId, appointmentId, type);
        return CommonResponse.success(ResponseMessage.ARRIVAL_APPROVAL_COOLDOWN_GET_SUCCESS, response);
    }

    @Operation(summary = "내 최근 도착 확인 요청 조회",
            description = "해당 약속에서 본인이 생성한 가장 최근 요청을 반환합니다. "
                    + "앱 재실행 후 로컬 approvalId 없이 현재 상태를 복원하는 데 사용합니다. "
                    + "요청이 없으면 data가 null로 반환됩니다.")
    @GetMapping("/my-latest")
    public CommonResponse<MyLatestArrivalApprovalResponse> getMyLatest(
            @Parameter(hidden = true) @LoginMember Long memberId,
            @PathVariable Long appointmentId
    ) {
        MyLatestArrivalApprovalResponse response = getArrivalApprovalUseCase.getMyLatest(memberId, appointmentId);
        return CommonResponse.success(ResponseMessage.MY_LATEST_ARRIVAL_APPROVAL_GET_SUCCESS, response);
    }
}
