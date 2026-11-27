package com.acme.payment;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Service
public class DailyLimitService {
    static final BigDecimal DAILY_LIMIT = new BigDecimal("50000");

    public void check(BigDecimal amount) {
        if (!isWithinLimit(amount)) {
            throw new DailyLimitExceededException("Amount exceeds the daily transaction limit");
        }
    }

    public boolean isWithinLimit(BigDecimal amount) {
        return amount.signum() >= 0 && amount.compareTo(DAILY_LIMIT) <= 0;
    }
}
