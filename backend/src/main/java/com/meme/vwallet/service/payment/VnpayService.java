package com.meme.vwallet.service.payment;

import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@Getter
@Setter
public class VnpayService {

    private static final String HMAC_SHA512 = "HmacSHA512";
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    @Value("${vnpay.tmn-code:VWALLET1}")
    private String tmnCode;

    @Value("${vnpay.hash-secret:SECRETKEY1234567890123456789012}")
    private String hashSecret;

    @Value("${vnpay.pay-url:https://sandbox.vnpayment.vn/paymentv2/vpcpay.html}")
    private String payUrl;

    @Value("${vnpay.return-url:http://localhost:8080/api/v1/payments/vnpay-return}")
    private String returnUrl;

    @Value("${vnpay.web-return-url:http://localhost:5173/topup/result}")
    private String webReturnUrl;

    public VnpayService() {
        this.tmnCode = "VWALLET1";
        this.hashSecret = "SECRETKEY1234567890123456789012";
        this.payUrl = "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html";
        this.returnUrl = "http://localhost:8080/api/v1/payments/vnpay-return";
        this.webReturnUrl = "http://localhost:5173/topup/result";
    }

    public VnpayService(String tmnCode, String hashSecret, String payUrl, String returnUrl) {
        this.tmnCode = tmnCode;
        this.hashSecret = hashSecret;
        this.payUrl = payUrl;
        this.returnUrl = returnUrl;
        this.webReturnUrl = "http://localhost:5173/topup/result";
    }

    /**
     * Tạo URL thanh toán VNPay sử dụng returnUrl mặc định (Mobile).
     */
    public String createPaymentUrl(Long transactionId, Long amountVnd, String orderInfo, String ipAddress) {
        return createPaymentUrl(transactionId, amountVnd, orderInfo, ipAddress, this.returnUrl);
    }

    /**
     * Tạo URL thanh toán VNPay với returnUrl được chỉ định từ whitelist cấu hình sẵn trên server.
     */
    public String createPaymentUrl(
            Long transactionId,
            Long amountVnd,
            String orderInfo,
            String ipAddress,
            String overrideReturnUrl
    ) {
        if (amountVnd == null || amountVnd <= 0) {
            throw new IllegalArgumentException("Số tiền nạp phải lớn hơn 0");
        }
        long vnpAmount;
        try {
            vnpAmount = Math.multiplyExact(amountVnd, 100L);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("Số tiền giao dịch vượt quá giới hạn cho phép");
        }
        String effectiveReturnUrl = (overrideReturnUrl != null && !overrideReturnUrl.isBlank())
                ? overrideReturnUrl.trim()
                : this.returnUrl;
        String clientIp = (ipAddress != null && !ipAddress.isBlank()) ? ipAddress.split(",")[0].trim() : "127.0.0.1";
        String info = (orderInfo != null && !orderInfo.isBlank()) ? orderInfo : "Topup transaction " + transactionId;
        String createDate = DATE_FORMATTER.format(Instant.now());

        Map<String, String> vnpParams = new HashMap<>();
        vnpParams.put("vnp_Version", "2.1.0");
        vnpParams.put("vnp_Command", "pay");
        vnpParams.put("vnp_TmnCode", tmnCode);
        vnpParams.put("vnp_Amount", String.valueOf(vnpAmount));
        vnpParams.put("vnp_CurrCode", "VND");
        vnpParams.put("vnp_TxnRef", String.valueOf(transactionId));
        vnpParams.put("vnp_OrderInfo", info);
        vnpParams.put("vnp_OrderType", "other");
        vnpParams.put("vnp_Locale", "vn");
        vnpParams.put("vnp_ReturnUrl", effectiveReturnUrl);
        vnpParams.put("vnp_IpAddr", clientIp);
        vnpParams.put("vnp_CreateDate", createDate);

        String query = buildSignedQuery(vnpParams, true);
        String hashData = buildSignedQuery(vnpParams, false);
        String secureHash = hmacSHA512(hashSecret, hashData);
        return payUrl + "?" + query + "&vnp_SecureHash=" + secureHash;
    }

    /**
     * Ký tham số callback VNPay bằng HMAC-SHA512 (dùng cho công cụ giả lập IPN ở môi trường dev).
     */
    public Map<String, String> signCallbackParams(Map<String, String> rawParams) {
        Map<String, String> signed = new HashMap<>(rawParams);
        signed.remove("vnp_SecureHash");
        signed.remove("vnp_SecureHashType");
        String hashData = buildSignedQuery(signed, false);
        signed.put("vnp_SecureHash", hmacSHA512(hashSecret, hashData));
        return signed;
    }

    private String buildSignedQuery(Map<String, String> params, boolean encodeKeys) {
        List<String> fieldNames = new ArrayList<>(params.keySet());
        Collections.sort(fieldNames);

        StringBuilder builder = new StringBuilder();
        for (String fieldName : fieldNames) {
            if ("vnp_SecureHash".equalsIgnoreCase(fieldName) || "vnp_SecureHashType".equalsIgnoreCase(fieldName)) {
                continue;
            }
            String fieldValue = params.get(fieldName);
            if (fieldValue != null && !fieldValue.isEmpty()) {
                String keyPart = encodeKeys ? URLEncoder.encode(fieldName, StandardCharsets.UTF_8) : fieldName;
                String valuePart = URLEncoder.encode(fieldValue, StandardCharsets.UTF_8);
                if (builder.length() > 0) {
                    builder.append('&');
                }
                builder.append(keyPart).append('=').append(valuePart);
            }
        }
        return builder.toString();
    }

    /**
     * Verifies the HMAC-SHA512 signature in incoming webhook / return callback using configured hash secret.
     */
    public boolean verifySignature(Map<String, String> params) {
        return verifySignature(params, this.hashSecret);
    }

    /**
     * Kiểm tra chữ ký HMAC-SHA512 từ callback của VNPay bằng MessageDigest.isEqual (chống Timing Attack).
     */
    public boolean verifySignature(Map<String, String> params, String secretKey) {
        if (params == null || secretKey == null || secretKey.isBlank()) {
            return false;
        }

        String vnpSecureHash = params.get("vnp_SecureHash");
        if (vnpSecureHash == null || vnpSecureHash.isBlank()) {
            vnpSecureHash = params.get("vnp_securehash");
        }
        if (vnpSecureHash == null || vnpSecureHash.isBlank()) {
            return false;
        }

        String hashData = buildSignedQuery(params, false);
        String calculatedHash = hmacSHA512(secretKey, hashData);
        byte[] calculated = calculatedHash.toLowerCase().getBytes(StandardCharsets.UTF_8);
        byte[] received = vnpSecureHash.toLowerCase().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(calculated, received);
    }

    /**
     * Computes HMAC-SHA512 hash and formats as hex string.
     */
    public String hmacSHA512(String key, String data) {
        if (key == null || data == null) {
            throw new IllegalArgumentException("Khóa và dữ liệu ký HMAC-SHA512 không được để trống");
        }
        try {
            Mac hmac512 = Mac.getInstance(HMAC_SHA512);
            SecretKeySpec secretKeySpec = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), HMAC_SHA512);
            hmac512.init(secretKeySpec);
            byte[] result = hmac512.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(result);
        } catch (Exception ex) {
            throw new RuntimeException("Lỗi khi tính chữ ký HMAC-SHA512", ex);
        }
    }
}
