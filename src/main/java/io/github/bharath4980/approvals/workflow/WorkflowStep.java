package io.github.bharath4980.approvals.workflow;

import io.github.bharath4980.approvals.user.Role;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One approval level. {@code minAmount} is the threshold: the step is only part of a
 * request's route when the request amount is at least this much.
 */
@Entity
@Table(name = "workflow_steps")
public class WorkflowStep {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID tenantId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workflow_id")
    private Workflow workflow;

    private int stepOrder;
    private String name;
    @Enumerated(EnumType.STRING)
    private Role approverRole;
    private BigDecimal minAmount;

    protected WorkflowStep() {
    }

    WorkflowStep(Workflow workflow, int stepOrder, String name, Role approverRole, BigDecimal minAmount) {
        this.workflow = workflow;
        this.tenantId = workflow.getTenantId();
        this.stepOrder = stepOrder;
        this.name = name;
        this.approverRole = approverRole;
        this.minAmount = minAmount;
    }

    public StepDefinition toDefinition() {
        return new StepDefinition(stepOrder, name, approverRole, minAmount);
    }

    public UUID getId() {
        return id;
    }

    public int getStepOrder() {
        return stepOrder;
    }

    public String getName() {
        return name;
    }

    public Role getApproverRole() {
        return approverRole;
    }

    public BigDecimal getMinAmount() {
        return minAmount;
    }
}
