package io.github.bharath4980.approvals.request;

import io.github.bharath4980.approvals.user.Role;
import io.github.bharath4980.approvals.workflow.StepDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

class RoutePlannerTest {

    private static final List<StepDefinition> EXPENSE_STEPS = List.of(
            new StepDefinition(1, "Manager", Role.MANAGER, new BigDecimal("0")),
            new StepDefinition(2, "Finance", Role.FINANCE, new BigDecimal("1000")),
            new StepDefinition(3, "Director", Role.DIRECTOR, new BigDecimal("10000")));

    @ParameterizedTest(name = "amount {0} -> {1}")
    @CsvSource({
            "0.01,      MANAGER",
            "999.99,    MANAGER",
            "1000.00,   MANAGER FINANCE",
            "1000,      MANAGER FINANCE",
            "9999.99,   MANAGER FINANCE",
            "10000.00,  MANAGER FINANCE DIRECTOR",
            "250000,    MANAGER FINANCE DIRECTOR"
    })
    void routesByAmountThreshold(String amount, String expectedRoles) {
        List<StepDefinition> route = RoutePlanner.plan(EXPENSE_STEPS, new BigDecimal(amount));

        assertThat(route).extracting(s -> s.approverRole().name())
                .containsExactly(expectedRoles.split(" "));
    }

    @Test
    void emptyWorkflowGivesEmptyRoute() {
        assertThat(RoutePlanner.plan(List.of(), new BigDecimal("50"))).isEmpty();
    }

    @Test
    void amountBelowEveryThresholdGivesEmptyRouteSoRequestIsAutoApproved() {
        List<StepDefinition> steps = List.of(new StepDefinition(1, "Finance", Role.FINANCE, new BigDecimal("500")));

        assertThat(RoutePlanner.plan(steps, new BigDecimal("499.99"))).isEmpty();
    }

    @Test
    void routeIsReturnedInStepOrderEvenIfInputIsNot() {
        List<StepDefinition> shuffled = List.of(EXPENSE_STEPS.get(2), EXPENSE_STEPS.get(0), EXPENSE_STEPS.get(1));

        assertThat(RoutePlanner.plan(shuffled, new BigDecimal("20000")))
                .extracting(StepDefinition::stepOrder).containsExactly(1, 2, 3);
    }

    @Test
    void keepsStepNamesAndOrdersFromWorkflow() {
        List<StepDefinition> route = RoutePlanner.plan(EXPENSE_STEPS, new BigDecimal("1500"));

        assertThat(route).containsExactly(EXPENSE_STEPS.get(0), EXPENSE_STEPS.get(1));
    }

    @Test
    void rejectsNullAmount() {
        assertThatNullPointerException().isThrownBy(() -> RoutePlanner.plan(EXPENSE_STEPS, null));
    }
}
