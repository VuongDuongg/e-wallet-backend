package com.meme.vwallet.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO yêu cầu giả lập callback IPN VNPay ở môi trường không phải production.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DevSimulateIpnRequest {

    @NotNull(message = "transactionId không được để trống")
    private Long transactionId;

    @Builder.Default
    private Boolean success = Boolean.TRUE;
}
