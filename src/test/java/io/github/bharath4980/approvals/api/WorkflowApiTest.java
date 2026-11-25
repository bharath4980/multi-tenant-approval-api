package io.github.bharath4980.approvals.api;

import io.github.bharath4980.approvals.support.ApiClient.Response;
import io.github.bharath4980.approvals.support.ApiClient.TenantFixture;
import io.github.bharath4980.approvals.support.ApiClient.UserFixture;
import io.github.bharath4980.approvals.support.IntegrationTest;
import io.github.bharath4980.approvals.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;

import static io.github.bharath4980.approvals.support.ApiClient.step;
import static org.assertj.core.api.Assertions.assertThat;

class WorkflowApiTest extends IntegrationTest {

    private TenantFixture tenant;

    @BeforeEach
    void setUp() {
        tenant = api.newTenant();
    }

    @Test
    void adminCreatesWorkflowWithNumberedSteps() {
        Response response = api.createWorkflow(tenant.admin().token(), "Discount approval", "discount", List.of(
                step("Sales manager", Role.MANAGER, "0"),
                step("Finance", Role.FINANCE, "5000.50")));

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.body().get("requestType").asText()).isEqualTo("DISCOUNT");
        assertThat(response.body().get("active").asBoolean()).isTrue();
        assertThat(response.body().get("steps")).hasSize(2);
        assertThat(response.body().get("steps").get(0).get("stepOrder").asInt()).isEqualTo(1);
        assertThat(response.body().get("steps").get(1).get("stepOrder").asInt()).isEqualTo(2);
        assertThat(response.body().get("steps").get(1).get("minAmount").decimalValue()).isEqualByComparingTo("5000.50");
    }

    @Test
    void missingMinAmountDefaultsToZero() {
        Map<String, Object> noThreshold = new java.util.HashMap<>(step("Manager", Role.MANAGER, null));
        noThreshold.remove("minAmount");

        Response response = api.createWorkflow(tenant.admin().token(), "No threshold", "EXPENSE", List.of(noThreshold));

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.body().get("steps").get(0).get("minAmount").decimalValue()).isEqualByComparingTo("0");
    }

    @Test
    void nonAdminCannotCreateWorkflow() {
        UserFixture manager = api.newUser(tenant, Role.MANAGER);

        Response response = api.createWorkflow(manager.token(), "Mine", "EXPENSE", List.of(step("M", Role.MANAGER, "0")));

        assertThat(response.status()).isEqualTo(403);
    }

    @Test
    void workflowNeedsAtLeastOneStep() {
        Response response = api.createWorkflow(tenant.admin().token(), "Empty", "EXPENSE", List.of());

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body().get("errors").has("steps")).isTrue();
    }

    @Test
    void workflowCannotHaveMoreThanTenSteps() {
        List<Map<String, Object>> steps = new ArrayList<>();
        IntStream.rangeClosed(1, 11).forEach(i -> steps.add(step("Step " + i, Role.MANAGER, "0")));

        Response response = api.createWorkflow(tenant.admin().token(), "Too long", "EXPENSE", steps);

        assertThat(response.status()).isEqualTo(400);
    }

    @Test
    void thresholdsMustNotDecrease() {
        Response response = api.createWorkflow(tenant.admin().token(), "Backwards", "EXPENSE", List.of(
                step("Finance", Role.FINANCE, "1000"),
                step("Manager", Role.MANAGER, "0")));

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.code()).isEqualTo("INVALID_STEPS");
    }

    @Test
    void negativeThresholdIsRejected() {
        Response response = api.createWorkflow(tenant.admin().token(), "Negative", "EXPENSE",
                List.of(step("Manager", Role.MANAGER, "-1")));

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body().get("errors").has("steps[0].minAmount")).isTrue();
    }

    @Test
    void invalidRequestTypeIsRejected() {
        Response response = api.createWorkflow(tenant.admin().token(), "Bad type", "expense-2026",
                List.of(step("Manager", Role.MANAGER, "0")));

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body().get("errors").has("requestType")).isTrue();
    }

    @Test
    void duplicateNameInSameTenantIsRejected() {
        api.createWorkflow(tenant.admin().token(), "Expenses", "EXPENSE", List.of(step("M", Role.MANAGER, "0")));

        Response duplicate = api.createWorkflow(tenant.admin().token(), "Expenses", "EXPENSE",
                List.of(step("M", Role.MANAGER, "0")));

        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.code()).isEqualTo("WORKFLOW_NAME_TAKEN");
    }

    @Test
    void sameNameIsAllowedInDifferentTenants() {
        TenantFixture other = api.newTenant();
        api.createWorkflow(tenant.admin().token(), "Expenses", "EXPENSE", List.of(step("M", Role.MANAGER, "0")));

        Response response = api.createWorkflow(other.admin().token(), "Expenses", "EXPENSE",
                List.of(step("M", Role.MANAGER, "0")));

        assertThat(response.status()).isEqualTo(201);
    }

    @Test
    void anyTenantUserCanListAndReadWorkflows() {
        UUID workflowId = api.expenseWorkflow(tenant.admin().token());
        UserFixture employee = api.newUser(tenant, Role.EMPLOYEE);

        Response list = api.get("/api/workflows", employee.token());
        Response one = api.get("/api/workflows/" + workflowId, employee.token());

        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body()).hasSize(1);
        assertThat(one.status()).isEqualTo(200);
        assertThat(one.body().get("steps")).hasSize(3);
    }

    @Test
    void listOnlyShowsOwnTenantsWorkflows() {
        TenantFixture other = api.newTenant();
        api.expenseWorkflow(tenant.admin().token());
        api.expenseWorkflow(other.admin().token());
        api.expenseWorkflow(other.admin().token());

        Response list = api.get("/api/workflows", tenant.admin().token());

        assertThat(StreamSupport.stream(list.body().spliterator(), false)).hasSize(1);
    }

    @Test
    void anotherTenantsWorkflowIsNotFound() {
        TenantFixture other = api.newTenant();
        UUID theirs = api.expenseWorkflow(other.admin().token());

        Response response = api.get("/api/workflows/" + theirs, tenant.admin().token());

        assertThat(response.status()).isEqualTo(404);
    }

    @Test
    void deactivatedWorkflowRejectsNewRequests() {
        UUID workflowId = api.expenseWorkflow(tenant.admin().token());
        UserFixture employee = api.newUser(tenant, Role.EMPLOYEE);

        Response deactivated = api.post("/api/workflows/" + workflowId + "/deactivate", tenant.admin().token(), null);
        Response submit = api.submit(employee.token(), workflowId, "50");

        assertThat(deactivated.status()).isEqualTo(200);
        assertThat(deactivated.body().get("active").asBoolean()).isFalse();
        assertThat(submit.status()).isEqualTo(422);
        assertThat(submit.code()).isEqualTo("WORKFLOW_INACTIVE");
    }

    @Test
    void nonAdminCannotDeactivate() {
        UUID workflowId = api.expenseWorkflow(tenant.admin().token());
        UserFixture manager = api.newUser(tenant, Role.MANAGER);

        Response response = api.post("/api/workflows/" + workflowId + "/deactivate", manager.token(), null);

        assertThat(response.status()).isEqualTo(403);
    }
}
