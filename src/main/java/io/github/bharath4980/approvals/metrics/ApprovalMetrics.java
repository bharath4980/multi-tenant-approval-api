package io.github.bharath4980.approvals.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Business metrics, exported at /actuator/prometheus next to Spring Boot's built-in
 * {@code http_server_requests_seconds} latency histogram.
 */
@Component
public class ApprovalMetrics {

    private final MeterRegistry registry;
    private final Counter idempotentReplays;

    public ApprovalMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.idempotentReplays = Counter.builder("approvals.idempotency.replays")
                .description("Create calls answered from an existing Idempotency-Key instead of creating a duplicate")
                .register(registry);
    }

    public void requestCreated(String requestType, boolean autoApproved) {
        Counter.builder("approvals.requests.submitted")
                .description("Approval requests submitted (including auto-approved ones)")
                .tag("type", requestType)
                .tag("auto_approved", Boolean.toString(autoApproved))
                .register(registry)
                .increment();
    }

    public void decision(String decision) {
        Counter.builder("approvals.decisions")
                .description("Approve / reject / cancel actions applied to requests")
                .tag("decision", decision)
                .register(registry)
                .increment();
    }

    public void idempotentReplay() {
        idempotentReplays.increment();
    }

    public void apiError(int status, String code) {
        Counter.builder("approvals.api.errors")
                .description("Error responses by HTTP status and error code")
                .tag("status", Integer.toString(status))
                .tag("code", code)
                .register(registry)
                .increment();
    }
}
