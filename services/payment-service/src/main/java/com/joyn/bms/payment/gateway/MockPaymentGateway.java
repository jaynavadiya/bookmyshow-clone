package com.joyn.bms.payment.gateway;

import com.joyn.bms.payment.common.PaymentProperties;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/** Stands in for a real PSP (Stripe, Razorpay...): takes a little while, then approves or declines. */
@Component
public class MockPaymentGateway {

    public record Result(boolean approved, String declineReason) {}

    private final PaymentProperties props;

    MockPaymentGateway(PaymentProperties props) {
        this.props = props;
    }

    /** Blocks the calling thread for the simulated latency, so call it OUTSIDE any DB transaction. */
    public Result charge() {
        simulateLatency();
        boolean declined = ThreadLocalRandom.current().nextDouble() < props.failureRate();
        return declined ? new Result(false, "CARD_DECLINED") : new Result(true, null);
    }

    private void simulateLatency() {
        long min = props.latencyMin().toMillis();
        long max = props.latencyMax().toMillis();
        if (max <= 0) {
            return;
        }
        try {
            Thread.sleep(max > min ? ThreadLocalRandom.current().nextLong(min, max + 1) : min);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
