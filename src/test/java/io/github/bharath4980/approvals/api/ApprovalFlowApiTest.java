package io.github.bharath4980.approvals.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.bharath4980.approvals.support.ApiClient.Response;
import io.github.bharath4980.approvals.support.ApiClient.Scenario;
import io.github.bharath4980.approvals.support.IntegrationTest;
import io.github.bharath4980.approvals.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static io.github.bharath4980.approvals.support.ApiClient.step;
import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end approval scenarios over HTTP against a real database. */
class ApprovalFlowApiTest extends IntegrationTest {

    private Scenario s;

    @BeforeEach
    void setUp() {
        s = api.expenseScenario();
    }

    private static List<String> roles(JsonNode request) {
        return StreamSupport.stream(request.get("steps").spliterator(), false)
                .map(step -> step.get("approverRole").asText()).toList();
    }

    private static List<String> ids(Response page) {
        return StreamSupport.stream(page.body().get("items").spliterator(), false)
                .map(item -> item.get("id").asText()).toList();
    }

    @Test
    void smallExpenseIsRoutedToManagerOnly() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "250.00");

        assertThat(request.get("status").asText()).isEqualTo("PENDING");
        assertThat(request.get("currentStepOrder").asInt()).isEqualTo(1);
        assertThat(roles(request)).containsExactly("MANAGER");
        assertThat(request.get("version").asLong()).isZero();
        assertThat(request.get("requesterId").asText()).isEqualTo(s.employee().id().toString());
    }

    @Test
    void mediumExpenseNeedsManagerThenFinance() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "4200");
        assertThat(roles(request)).containsExactly("MANAGER", "FINANCE");

        Response afterManager = api.approve(s.manager().token(), request);
        assertThat(afterManager.status()).isEqualTo(200);
        assertThat(afterManager.body().get("status").asText()).isEqualTo("PENDING");
        assertThat(afterManager.body().get("currentStepOrder").asInt()).isEqualTo(2);

        Response afterFinance = api.approve(s.finance().token(), afterManager.body());
        assertThat(afterFinance.status()).isEqualTo(200);
        assertThat(afterFinance.body().get("status").asText()).isEqualTo("APPROVED");
        assertThat(afterFinance.body().get("currentStepOrder").isNull()).isTrue();
    }

    @Test
    void largeExpenseNeedsAllThreeLevels() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "25000");
        assertThat(roles(request)).containsExactly("MANAGER", "FINANCE", "DIRECTOR");

        JsonNode current = request;
        for (var approver : s.approvers()) {
            Response response = api.approve(approver.token(), current);
            assertThat(response.status()).as(response.raw()).isEqualTo(200);
            current = response.body();
        }

        assertThat(current.get("status").asText()).isEqualTo("APPROVED");
        assertThat(current.get("steps").findValuesAsText("status")).containsOnly("APPROVED");
        assertThat(current.get("steps").get(2).get("decidedBy").asText()).isEqualTo(s.director().id().toString());
    }

    @Test
    void amountBelowEveryThresholdIsAutoApproved() {
        Response workflow = api.createWorkflow(s.tenant().admin().token(), "Big purchases", "PURCHASE",
                List.of(step("Finance", Role.FINANCE, "500")));
        UUID workflowId = UUID.fromString(workflow.body().get("id").asText());

        JsonNode request = api.submitOk(s.employee().token(), workflowId, "20");
        Response audit = api.get("/api/requests/" + request.get("id").asText() + "/audit", s.employee().token());

        assertThat(request.get("status").asText()).isEqualTo("APPROVED");
        assertThat(request.get("steps")).isEmpty();
        assertThat(audit.body().get(0).get("action").asText()).isEqualTo("AUTO_APPROVED");
    }

    @Test
    void approverInboxShowsOnlyRequestsWaitingOnTheirRole() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "4200");
        String id = request.get("id").asText();

        assertThat(ids(api.get("/api/requests?view=pending", s.manager().token()))).containsExactly(id);
        assertThat(ids(api.get("/api/requests?view=pending", s.finance().token()))).isEmpty();
        assertThat(ids(api.get("/api/requests?view=pending", s.employee().token()))).isEmpty();

        api.approve(s.manager().token(), request);

        assertThat(ids(api.get("/api/requests?view=pending", s.manager().token()))).isEmpty();
        assertThat(ids(api.get("/api/requests?view=pending", s.finance().token()))).containsExactly(id);
    }

    @Test
    void requestersOwnRequestNeverAppearsInTheirInbox() {
        api.submitOk(s.manager().token(), s.workflowId(), "100");

        assertThat(ids(api.get("/api/requests?view=pending", s.manager().token()))).isEmpty();
    }

    @Test
    void wrongRoleCannotApproveCurrentStep() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "4200");

        Response response = api.approve(s.finance().token(), request);

        assertThat(response.status()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("NOT_CURRENT_APPROVER");
    }

    @Test
    void managerCannotApproveOwnRequest() {
        JsonNode request = api.submitOk(s.manager().token(), s.workflowId(), "100");

        Response response = api.approve(s.manager().token(), request);

        assertThat(response.status()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SELF_APPROVAL_NOT_ALLOWED");
    }

    @Test
    void anotherManagerCanApproveAManagersRequest() {
        var secondManager = api.newUser(s.tenant(), Role.MANAGER);
        JsonNode request = api.submitOk(s.manager().token(), s.workflowId(), "100");

        Response response = api.approve(secondManager.token(), request);

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("status").asText()).isEqualTo("APPROVED");
    }

    @Test
    void rejectingNeedsAComment() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "100");

        Response response = api.decide("reject", s.manager().token(), request.get("id").asText(), 0, null);

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.code()).isEqualTo("COMMENT_REQUIRED");
    }

    @Test
    void rejectionEndsTheRequestAndSkipsLaterSteps() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "4200");

        Response response = api.decide("reject", s.manager().token(), request.get("id").asText(), 0, "Not in budget");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("status").asText()).isEqualTo("REJECTED");
        assertThat(response.body().get("steps").findValuesAsText("status")).containsExactly("REJECTED", "SKIPPED");
        assertThat(response.body().get("steps").get(0).get("comment").asText()).isEqualTo("Not in budget");
    }

    @Test
    void requesterCanCancelPendingRequest() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "100");

        Response response = api.decide("cancel", s.employee().token(), request.get("id").asText(), 0, "Bought it myself");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("status").asText()).isEqualTo("CANCELLED");
    }

    @Test
    void approverCannotCancelSomeoneElsesRequest() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "100");

        Response response = api.decide("cancel", s.manager().token(), request.get("id").asText(), 0, null);

        assertThat(response.status()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("NOT_REQUESTER");
    }

    @Test
    void finishedRequestCannotBeDecidedAgain() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "100");
        JsonNode approved = api.approve(s.manager().token(), request).body();

        Response again = api.approve(s.manager().token(), approved);

        assertThat(again.status()).isEqualTo(409);
        assertThat(again.code()).isEqualTo("REQUEST_NOT_PENDING");
    }

    @Test
    void usersOffTheRouteCannotSeeTheRequest() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "100"); // manager-only route
        var otherEmployee = api.newUser(s.tenant(), Role.EMPLOYEE);

        assertThat(api.get("/api/requests/" + request.get("id").asText(), s.director().token()).status()).isEqualTo(404);
        assertThat(api.get("/api/requests/" + request.get("id").asText(), otherEmployee.token()).status()).isEqualTo(404);
        assertThat(api.get("/api/requests/" + request.get("id").asText(), s.manager().token()).status()).isEqualTo(200);
        assertThat(api.get("/api/requests/" + request.get("id").asText(), s.tenant().admin().token()).status()).isEqualTo(200);
    }

    @Test
    void approverLaterOnRouteCanViewButNotActYet() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "4200");

        Response view = api.get("/api/requests/" + request.get("id").asText(), s.finance().token());
        Response act = api.approve(s.finance().token(), request);

        assertThat(view.status()).isEqualTo(200);
        assertThat(act.status()).isEqualTo(403);
    }

    @Test
    void mineListsOwnRequestsNewestFirst() {
        String first = api.submitOk(s.employee().token(), s.workflowId(), "10").get("id").asText();
        String second = api.submitOk(s.employee().token(), s.workflowId(), "20").get("id").asText();
        api.submitOk(s.manager().token(), s.workflowId(), "30");

        Response mine = api.get("/api/requests?view=mine", s.employee().token());

        assertThat(ids(mine)).containsExactly(second, first);
        assertThat(mine.body().get("totalElements").asLong()).isEqualTo(2);
    }

    @Test
    void listIsPaginated() {
        for (int i = 0; i < 3; i++) {
            api.submitOk(s.employee().token(), s.workflowId(), "1" + i);
        }

        Response page = api.get("/api/requests?view=mine&page=1&size=2", s.employee().token());

        assertThat(page.body().get("items")).hasSize(1);
        assertThat(page.body().get("page").asInt()).isEqualTo(1);
        assertThat(page.body().get("totalPages").asInt()).isEqualTo(2);
    }

    @Test
    void adminCanListAllRequestsButOthersCannot() {
        api.submitOk(s.employee().token(), s.workflowId(), "10");
        api.submitOk(s.manager().token(), s.workflowId(), "10");

        Response asAdmin = api.get("/api/requests?view=all", s.tenant().admin().token());
        Response asManager = api.get("/api/requests?view=all", s.manager().token());

        assertThat(asAdmin.body().get("totalElements").asLong()).isEqualTo(2);
        assertThat(asManager.status()).isEqualTo(403);
        assertThat(asManager.code()).isEqualTo("ADMIN_ONLY");
    }

    @Test
    void invalidListParametersAreRejected() {
        assertThat(api.get("/api/requests?view=everything", s.employee().token()).code()).isEqualTo("INVALID_VIEW");
        assertThat(api.get("/api/requests?size=500", s.employee().token()).code()).isEqualTo("INVALID_PAGE");
        assertThat(api.get("/api/requests?page=-1", s.employee().token()).code()).isEqualTo("INVALID_PAGE");
    }

    @Test
    void auditTrailRecordsEveryActionInOrder() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "4200");
        JsonNode afterManager = api.approve(s.manager().token(), request).body();
        api.decide("reject", s.finance().token(), request.get("id").asText(), afterManager.get("version").asLong(), "Over limit");

        Response audit = api.get("/api/requests/" + request.get("id").asText() + "/audit", s.employee().token());

        assertThat(audit.status()).isEqualTo(200);
        JsonNode events = audit.body();
        assertThat(events.findValuesAsText("action")).containsExactly("SUBMITTED", "STEP_APPROVED", "REJECTED");
        assertThat(events.findValuesAsText("actorId")).containsExactly(
                s.employee().id().toString(), s.manager().id().toString(), s.finance().id().toString());
        assertThat(events.get(0).get("fromStatus").isNull()).isTrue();
        assertThat(events.get(1).get("stepOrder").asInt()).isEqualTo(1);
        assertThat(events.get(2).get("toStatus").asText()).isEqualTo("REJECTED");
        assertThat(events.get(2).get("comment").asText()).isEqualTo("Over limit");
    }

    @Test
    void auditTrailIsHiddenFromUsersWhoCannotSeeTheRequest() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "100");

        Response audit = api.get("/api/requests/" + request.get("id").asText() + "/audit", s.director().token());

        assertThat(audit.status()).isEqualTo(404);
    }

    @Test
    void inFlightRequestKeepsItsRouteAfterWorkflowIsDeactivated() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "100");
        api.post("/api/workflows/" + s.workflowId() + "/deactivate", s.tenant().admin().token(), null);

        Response approved = api.approve(s.manager().token(), request);

        assertThat(approved.status()).isEqualTo(200);
        assertThat(approved.body().get("status").asText()).isEqualTo("APPROVED");
    }
}
