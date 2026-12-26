package com.meme.vwallet.controller;

import com.meme.vwallet.dto.request.DevSimulateIpnRequest;
import com.meme.vwallet.dto.response.TransactionResponse;
import com.meme.vwallet.dto.response.VnpayIpnResponse;
import com.meme.vwallet.entity.enums.TransactionType;
import com.meme.vwallet.security.CurrentUser;
import com.meme.vwallet.service.payment.PaymentService;
import com.meme.vwallet.service.payment.VnpayService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Controller hỗ trợ giả lập callback VNPay IPN ở môi trường dev/local (bị loại bỏ hoàn toàn khi chạy profile prod).
 * Ký tham số bằng HMAC-SHA512 của server và đi qua đúng luồng {@link PaymentService#processWebhook(Map)}
 * để kích hoạt trọn vẹn hạch toán sổ cái kép và phát sự kiện Kafka/SSE.
 */
@Slf4j
@Profile("!prod")
@RestController
@RequestMapping("/api/v1/payments/dev")
@RequiredArgsConstructor
public class DevPaymentController {

    private static final DateTimeFormatter PAY_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final PaymentService paymentService;
    private final VnpayService vnpayService;

    @PostMapping("/simulate-ipn")
    public ResponseEntity<VnpayIpnResponse> simulateIpn(
            @CurrentUser Long userId,
            @Valid @RequestBody DevSimulateIpnRequest request
    ) {
        TransactionResponse tx = paymentService.getTransactionStatus(userId, request.getTransactionId());
        if (tx.getType() != TransactionType.TOPUP) {
            throw new IllegalArgumentException("Chỉ hỗ trợ giả lập IPN cho giao dịch nạp tiền TOPUP");
        }
        if (tx.getAmount() == null || tx.getAmount() <= 0) {
            throw new IllegalArgumentException("Số tiền giao dịch không hợp lệ");
        }

        long vnpAmount = Math.multiplyExact(tx.getAmount(), 100L);
        boolean isSuccess = request.getSuccess() == null || Boolean.TRUE.equals(request.getSuccess());
        String responseCode = isSuccess ? "00" : "24";
        String transactionNo = "DEV_IPN_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        Map<String, String> rawParams = new HashMap<>();
        rawParams.put("vnp_TmnCode", vnpayService.getTmnCode());
        rawParams.put("vnp_TxnRef", String.valueOf(tx.getTransactionId()));
        rawParams.put("vnp_Amount", String.valueOf(vnpAmount));
        rawParams.put("vnp_ResponseCode", responseCode);
        rawParams.put("vnp_TransactionStatus", responseCode);
        rawParams.put("vnp_TransactionNo", transactionNo);
        rawParams.put("vnp_OrderInfo", "Dev simulate IPN for tx " + tx.getTransactionId());
        rawParams.put("vnp_PayDate", PAY_DATE_FORMATTER.format(Instant.now()));

        Map<String, String> signedParams = vnpayService.signCallbackParams(rawParams);
        log.info("Simulating VNPay IPN in non-prod mode for txId={}, userId={}, responseCode={}",
                tx.getTransactionId(), userId, responseCode);
        return ResponseEntity.ok(paymentService.processWebhook(signedParams));
    }
}
