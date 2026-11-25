package io.github.bharath4980.approvals.request;

public enum StepStatus {
    PENDING,
    APPROVED,
    REJECTED,
    /** Never decided because the request was rejected or cancelled first. */
    SKIPPED
}
