package com.joyn.bms.contracts.payment;

import java.util.UUID;

public record PaymentFailedV1(UUID bookingId, String reason) {}
