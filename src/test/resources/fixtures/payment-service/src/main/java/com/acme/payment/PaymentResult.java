package com.acme.payment;

import java.math.BigDecimal;

public record PaymentResult(String reference, BigDecimal amount) {
}
