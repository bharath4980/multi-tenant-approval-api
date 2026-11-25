package io.github.bharath4980.approvals.request;

import io.github.bharath4980.approvals.user.Role;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RequestResponse(
        UUID id,
        UUID workflowId,
        String requestType,
        UUID requesterId,
        String title,
        String description,
        BigDecimal amount,
        String currency,
        RequestStatus status,
        Integer currentStepOrder,
        long version,
        Instant createdAt,
        Instant updatedAt,
        List<Step> steps) {

    public static RequestResponse from(ApprovalRequest r) {
        return new RequestResponse(r.getId(), r.getWorkflowId(), r.getRequestType(), r.getRequesterId(), r.getTitle(),
                r.getDescription(), r.getAmount(), r.getCurrency(), r.getStatus(), r.getCurrentStepOrder(),
                r.getVersion(), r.getCreatedAt(), r.getUpdatedAt(),
                r.getSteps().stream().map(Step::from).toList());
    }

    public record Step(int stepOrder, String name, Role approverRole, StepStatus status,
                       UUID decidedBy, Instant decidedAt, String comment) {
        static Step from(RequestStep s) {
            return new Step(s.getStepOrder(), s.getName(), s.getApproverRole(), s.getStatus(),
                    s.getDecidedBy(), s.getDecidedAt(), s.getComment());
        }
    }
}
