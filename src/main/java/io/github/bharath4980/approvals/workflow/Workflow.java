package io.github.bharath4980.approvals.workflow;

import io.github.bharath4980.approvals.user.Role;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** A tenant's approval policy for one kind of request, e.g. "Expense approval". */
@Entity
@Table(name = "workflows")
public class Workflow {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID tenantId;
    private String name;
    private String requestType;
    private boolean active;
    private Instant createdAt;

    @OneToMany(mappedBy = "workflow", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("stepOrder ASC")
    private List<WorkflowStep> steps = new ArrayList<>();

    protected Workflow() {
    }

    public Workflow(UUID tenantId, String name, String requestType, Instant createdAt) {
        this.tenantId = tenantId;
        this.name = name;
        this.requestType = requestType;
        this.active = true;
        this.createdAt = createdAt;
    }

    /** Steps are numbered in the order they are added: 1, 2, 3... */
    public WorkflowStep addStep(String stepName, Role approverRole, BigDecimal minAmount) {
        WorkflowStep step = new WorkflowStep(this, steps.size() + 1, stepName, approverRole, minAmount);
        steps.add(step);
        return step;
    }

    public void deactivate() {
        this.active = false;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getName() {
        return name;
    }

    public String getRequestType() {
        return requestType;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<WorkflowStep> getSteps() {
        return Collections.unmodifiableList(steps);
    }
}
