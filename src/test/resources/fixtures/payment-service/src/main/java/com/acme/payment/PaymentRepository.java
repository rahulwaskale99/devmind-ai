package com.acme.payment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    Optional<Payment> findByReference(String reference);

    @Modifying
    @Query(value = "INSERT INTO payments (id, reference, amount, created_at) VALUES (?, ?, ?, ?)",
            nativeQuery = true)
    void insertPayment(Payment payment);
}
