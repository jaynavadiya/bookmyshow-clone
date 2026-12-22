package com.joyn.bms.payment.common;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Mock-gateway knobs under {@code bms.payment.*}. failure-rate is a probability in [0, 1]. */
@ConfigurationProperties("bms.payment")
public record PaymentProperties(
        @DefaultValue("50ms") Duration latencyMin,
        @DefaultValue("150ms") Duration latencyMax,
        @DefaultValue("0.1") double failureRate) {}
