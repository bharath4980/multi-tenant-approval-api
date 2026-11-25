package io.github.bharath4980.approvals.workflow;

import io.github.bharath4980.approvals.user.Role;

import java.math.BigDecimal;

/** Plain value copy of a workflow step, used by {@code RoutePlanner} so routing has no JPA dependency. */
public record StepDefinition(int stepOrder, String name, Role approverRole, BigDecimal minAmount) {
}
