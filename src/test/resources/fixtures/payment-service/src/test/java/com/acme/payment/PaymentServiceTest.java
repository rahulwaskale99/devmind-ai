package com.acme.payment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {
    @Mock
    private PaymentRepository paymentRepository;

    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        paymentService = new PaymentService(new DailyLimitService(), paymentRepository);
    }

    @Test
    void rejectsAmountsAboveDailyLimit() {
        assertThatThrownBy(() -> paymentService.process(
                new PaymentRequest("ref-high", new BigDecimal("50001"))))
                .isInstanceOf(DailyLimitExceededException.class);
    }

    @Test
    void storesAmountWithinDailyLimit() {
        PaymentResult result = paymentService.process(
                new PaymentRequest("ref-ok", new BigDecimal("1000")));

        assertThat(result.reference()).isEqualTo("ref-ok");
        verify(paymentRepository).insertPayment(any(Payment.class));
    }
}
