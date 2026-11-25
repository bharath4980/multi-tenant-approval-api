package io.github.bharath4980.approvals.workflow;

import io.github.bharath4980.approvals.user.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/workflows")
public class WorkflowController {

    private final WorkflowService workflowService;

    public WorkflowController(WorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public WorkflowResponse create(@Valid @RequestBody CreateWorkflowRequest body) {
        List<WorkflowService.NewStep> steps = body.steps().stream()
                .map(s -> new WorkflowService.NewStep(s.name(), s.approverRole(),
                        s.minAmount() == null ? BigDecimal.ZERO : s.minAmount()))
                .toList();
        return WorkflowResponse.from(workflowService.create(body.name(), body.requestType(), steps));
    }

    /** Any user of the tenant may read workflows (they need them to submit requests). */
    @GetMapping
    public List<WorkflowResponse> list() {
        return workflowService.list().stream().map(WorkflowResponse::from).toList();
    }

    @GetMapping("/{id}")
    public WorkflowResponse get(@PathVariable UUID id) {
        return WorkflowResponse.from(workflowService.get(id));
    }

    @PostMapping("/{id}/deactivate")
    @PreAuthorize("hasRole('ADMIN')")
    public WorkflowResponse deactivate(@PathVariable UUID id) {
        return WorkflowResponse.from(workflowService.deactivate(id));
    }

    public record CreateWorkflowRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Pattern(regexp = "^[A-Za-z_]{2,40}$", message = "must be 2-40 letters or underscores") String requestType,
            @NotEmpty @Size(max = WorkflowService.MAX_STEPS) List<@Valid StepRequest> steps) {
    }

    public record StepRequest(
            @NotBlank @Size(max = 120) String name,
            @NotNull Role approverRole,
            @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal minAmount) {
    }

    public record WorkflowResponse(UUID id, String name, String requestType, boolean active, List<StepResponse> steps) {
        static WorkflowResponse from(Workflow workflow) {
            return new WorkflowResponse(workflow.getId(), workflow.getName(), workflow.getRequestType(),
                    workflow.isActive(), workflow.getSteps().stream().map(StepResponse::from).toList());
        }
    }

    public record StepResponse(int stepOrder, String name, Role approverRole, BigDecimal minAmount) {
        static StepResponse from(WorkflowStep step) {
            return new StepResponse(step.getStepOrder(), step.getName(), step.getApproverRole(), step.getMinAmount());
        }
    }
}
