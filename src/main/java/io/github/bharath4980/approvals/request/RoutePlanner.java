package io.github.bharath4980.approvals.request;

import io.github.bharath4980.approvals.workflow.StepDefinition;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Decides which workflow steps a request must pass, based on its amount.
 *
 * <p>Example: steps MANAGER (from 0), FINANCE (from 1,000), DIRECTOR (from 10,000).
 * A 500 request needs MANAGER only; 5,000 needs MANAGER then FINANCE; 25,000 needs all three.
 * If no step applies, the route is empty and the request is auto-approved.
 */
public final class RoutePlanner {

    private RoutePlanner() {
    }

    public static List<StepDefinition> plan(List<StepDefinition> steps, BigDecimal amount) {
        Objects.requireNonNull(amount, "amount");
        return steps.stream()
                .filter(step -> amount.compareTo(step.minAmount()) >= 0)
                .sorted(Comparator.comparingInt(StepDefinition::stepOrder))
                .toList();
    }
}
