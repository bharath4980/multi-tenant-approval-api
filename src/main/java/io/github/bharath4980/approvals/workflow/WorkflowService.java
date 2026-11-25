package io.github.bharath4980.approvals.workflow;

import io.github.bharath4980.approvals.common.ApiException;
import io.github.bharath4980.approvals.tenant.TenantContext;
import io.github.bharath4980.approvals.user.Role;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class WorkflowService {

    static final int MAX_STEPS = 10;

    private final WorkflowRepository workflows;
    private final Clock clock;

    public WorkflowService(WorkflowRepository workflows, Clock clock) {
        this.workflows = workflows;
        this.clock = clock;
    }

    @Transactional
    public Workflow create(String name, String requestType, List<NewStep> steps) {
        if (steps == null || steps.isEmpty() || steps.size() > MAX_STEPS) {
            throw ApiException.badRequest("INVALID_STEPS", "A workflow needs between 1 and " + MAX_STEPS + " steps");
        }
        BigDecimal previous = BigDecimal.ZERO;
        for (NewStep step : steps) {
            if (step.minAmount().compareTo(previous) < 0) {
                // Thresholds must not decrease, otherwise a later, higher approval level would
                // apply to amounts that skipped an earlier, lower level.
                throw ApiException.badRequest("INVALID_STEPS", "Step thresholds (minAmount) must not decrease");
            }
            previous = step.minAmount();
        }
        String trimmedName = name.trim();
        if (workflows.existsByName(trimmedName)) {
            throw ApiException.conflict("WORKFLOW_NAME_TAKEN", "A workflow with this name already exists");
        }
        Workflow workflow = new Workflow(TenantContext.require(), trimmedName,
                requestType.toUpperCase(Locale.ROOT), clock.instant());
        steps.forEach(s -> workflow.addStep(s.name().trim(), s.approverRole(), s.minAmount()));
        return workflows.save(workflow);
    }

    @Transactional(readOnly = true)
    public List<Workflow> list() {
        return workflows.findAllByOrderByCreatedAtAsc();
    }

    @Transactional(readOnly = true)
    public Workflow get(UUID id) {
        return workflows.findWithStepsById(id).orElseThrow(() -> ApiException.notFound("Workflow"));
    }

    @Transactional
    public Workflow deactivate(UUID id) {
        Workflow workflow = get(id);
        workflow.deactivate();
        return workflow;
    }

    public record NewStep(String name, Role approverRole, BigDecimal minAmount) {
    }
}
