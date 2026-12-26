package com.meme.vwallet.controller;

import com.meme.vwallet.dto.request.DevSimulateIpnRequest;
import com.meme.vwallet.dto.response.TransactionResponse;
import com.meme.vwallet.dto.response.VnpayIpnResponse;
import com.meme.vwallet.entity.enums.TransactionStatus;
import com.meme.vwallet.entity.enums.TransactionType;
import com.meme.vwallet.exception.GlobalExceptionHandler;
import com.meme.vwallet.security.CurrentUserArgumentResolver;
import com.meme.vwallet.service.payment.PaymentService;
import com.meme.vwallet.service.payment.VnpayService;
import com.meme.vwallet.support.SecurityTestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class DevPaymentControllerTest {

    private MockMvc mockMvc;

    @Mock
    private PaymentService paymentService;

    private VnpayService vnpayService;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        vnpayService = new VnpayService();
        DevPaymentController controller = new DevPaymentController(paymentService, vnpayService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new CurrentUserArgumentResolver())
                .build();

        SecurityTestUtils.setAuthenticatedUser(2L, "0901234567", "Nguyen Van A");
    }

    @AfterEach
    void tearDown() {
        SecurityTestUtils.clearSecurityContext();
    }

    @Test
    @DisplayName("DevPaymentController must be excluded under prod profile via @Profile(\"!prod\")")
    void shouldBeAnnotatedWithNotProdProfile() {
        Profile profile = DevPaymentController.class.getAnnotation(Profile.class);
        assertThat(profile).isNotNull();
        assertThat(profile.value()).containsExactly("!prod");
    }

    @Test
    @DisplayName("POST /api/v1/payments/dev/simulate-ipn signs VNPay callback and delegates to PaymentService.processWebhook")
    void shouldSimulateIpnThroughProcessWebhook() throws Exception {
        TransactionResponse tx = TransactionResponse.builder()
                .id(2005L)
                .transactionId(2005L)
                .senderWalletId(1L)
                .receiverWalletId(2L)
                .amount(250_000L)
                .type(TransactionType.TOPUP)
                .status(TransactionStatus.PENDING)
                .createdAt(Instant.now())
                .build();

        when(paymentService.getTransactionStatus(2L, 2005L)).thenReturn(tx);
        when(paymentService.processWebhook(any())).thenReturn(VnpayIpnResponse.success());

        DevSimulateIpnRequest request = DevSimulateIpnRequest.builder()
                .transactionId(2005L)
                .success(true)
                .build();

        mockMvc.perform(post("/api/v1/payments/dev/simulate-ipn")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode", is("00")))
                .andExpect(jsonPath("$.Message", is("Confirm Success")));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> paramsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(paymentService).processWebhook(paramsCaptor.capture());

        Map<String, String> signedParams = paramsCaptor.getValue();
        assertThat(signedParams.get("vnp_TxnRef")).isEqualTo("2005");
        assertThat(signedParams.get("vnp_Amount")).isEqualTo("25000000");
        assertThat(signedParams.get("vnp_ResponseCode")).isEqualTo("00");
        assertThat(vnpayService.verifySignature(signedParams)).isTrue();
    }

    @Test
    @DisplayName("POST /api/v1/payments/dev/simulate-ipn rejects non-TOPUP transactions with 400")
    void shouldRejectNonTopupTransaction() throws Exception {
        TransactionResponse tx = TransactionResponse.builder()
                .id(3001L)
                .transactionId(3001L)
                .amount(100_000L)
                .type(TransactionType.P2P_TRANSFER)
                .status(TransactionStatus.COMPLETED)
                .build();

        when(paymentService.getTransactionStatus(2L, 3001L)).thenReturn(tx);

        DevSimulateIpnRequest request = DevSimulateIpnRequest.builder()
                .transactionId(3001L)
                .build();

        mockMvc.perform(post("/api/v1/payments/dev/simulate-ipn")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("BAD_REQUEST")));

        verify(paymentService).getTransactionStatus(2L, 3001L);
        verifyNoMoreInteractions(paymentService);
    }
}
