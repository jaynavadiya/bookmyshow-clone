package com.joyn.bms.contracts.payment;

import java.math.BigDecimal;
import java.util.UUID;

public record PaymentRefundedV1(UUID bookingId, UUID paymentId, BigDecimal amount) {}
