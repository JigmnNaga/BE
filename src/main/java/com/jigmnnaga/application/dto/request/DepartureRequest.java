package com.jigmnnaga.application.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public record DepartureRequest(
        @Schema(description = "실제 출발 시 현재 위치 위도", example = "37.4979")
        @NotNull @DecimalMin("-90.0") @DecimalMax("90.0")
        BigDecimal latitude,

        @Schema(description = "실제 출발 시 현재 위치 경도", example = "127.0276")
        @NotNull @DecimalMin("-180.0") @DecimalMax("180.0")
        BigDecimal longitude
) {
}
