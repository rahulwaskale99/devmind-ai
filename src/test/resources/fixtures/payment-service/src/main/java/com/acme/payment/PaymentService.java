package com.acme.payment;

import org.springframework.stereotype.Service;

@Service
public class PaymentService {
    private final DailyLimitService dailyLimitService;
    private final PaymentRepository paymentRepository;

    public PaymentService(DailyLimitService dailyLimitService, PaymentRepository paymentRepository) {
        this.dailyLimitService = dailyLimitService;
        this.paymentRepository = paymentRepository;
    }

    public PaymentResult process(PaymentRequest request) {
        dailyLimitService.check(request.amount());
        Payment payment = Payment.create(request.reference(), request.amount());
        paymentRepository.insertPayment(payment);
        return new PaymentResult(payment.getReference(), payment.getAmount());
    }
}
