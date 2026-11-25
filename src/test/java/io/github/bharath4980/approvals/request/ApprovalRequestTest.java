package io.github.bharath4980.approvals.request;

import io.github.bharath4980.approvals.common.ApiException;
import io.github.bharath4980.approvals.user.Role;
import io.github.bharath4980.approvals.workflow.StepDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** State machine rules, tested without Spring or a database. */
class ApprovalRequestTest {

    private static final Instant T0 = Instant.parse("2026-01-10T09:00:00Z");
    private static final Instant T1 = T0.plusSeconds(60);
    private final UUID tenant = UUID.randomUUID();
    private final UUID requester = UUID.randomUUID();
    private final UUID manager = UUID.randomUUID();
    private final UUID finance = UUID.randomUUID();

    private static final StepDefinition MANAGER_STEP = new StepDefinition(1, "Manager", Role.MANAGER, BigDecimal.ZERO);
    private static final StepDefinition FINANCE_STEP = new StepDefinition(2, "Finance", Role.FINANCE, new BigDecimal("1000"));

    private ApprovalRequest request(List<StepDefinition> route) {
        return ApprovalRequest.submit(tenant, UUID.randomUUID(), "EXPENSE", requester, "Laptop", "for work",
                new BigDecimal("1500"), "USD", route, T0);
    }

    @Test
    void submitWithRouteStartsPendingAtFirstStep() {
        ApprovalRequest r = request(List.of(MANAGER_STEP, FINANCE_STEP));

        assertThat(r.getStatus()).isEqualTo(RequestStatus.PENDING);
        assertThat(r.getCurrentStepOrder()).isEqualTo(1);
        assertThat(r.getSteps()).extracting(RequestStep::getStatus).containsOnly(StepStatus.PENDING);
        assertThat(r.getCreatedAt()).isEqualTo(T0);
    }

    @Test
    void submitWithEmptyRouteIsAutoApproved() {
        ApprovalRequest r = request(List.of());

        assertThat(r.getStatus()).isEqualTo(RequestStatus.APPROVED);
        assertThat(r.getCurrentStepOrder()).isNull();
        assertThat(r.currentStep()).isEmpty();
    }

    @Test
    void stepsCopyTenantAndApproverRoleFromRoute() {
        ApprovalRequest r = request(List.of(MANAGER_STEP, FINANCE_STEP));

        assertThat(r.getSteps()).extracting(RequestStep::getApproverRole).containsExactly(Role.MANAGER, Role.FINANCE);
        assertThat(r.getSteps()).extracting(RequestStep::getName).containsExactly("Manager", "Finance");
    }

    @Test
    void approvingNonFinalStepMovesToNextStep() {
        ApprovalRequest r = request(List.of(MANAGER_STEP, FINANCE_STEP));

        ApprovalRequest.Transition t = r.approve(manager, Role.MANAGER, "fine", T1);

        assertThat(r.getStatus()).isEqualTo(RequestStatus.PENDING);
        assertThat(r.getCurrentStepOrder()).isEqualTo(2);
        assertThat(t).isEqualTo(new ApprovalRequest.Transition(RequestStatus.PENDING, RequestStatus.PENDING, 1));
    }

    @Test
    void approvingFinalStepApprovesRequest() {
        ApprovalRequest r = request(List.of(MANAGER_STEP, FINANCE_STEP));
        r.approve(manager, Role.MANAGER, null, T1);

        ApprovalRequest.Transition t = r.approve(finance, Role.FINANCE, null, T1);

        assertThat(r.getStatus()).isEqualTo(RequestStatus.APPROVED);
        assertThat(r.getCurrentStepOrder()).isNull();
        assertThat(t.to()).isEqualTo(RequestStatus.APPROVED);
        assertThat(r.getSteps()).extracting(RequestStep::getStatus).containsOnly(StepStatus.APPROVED);
    }

    @Test
    void approvalRecordsDeciderTimeAndComment() {
        ApprovalRequest r = request(List.of(MANAGER_STEP));

        r.approve(manager, Role.MANAGER, "within budget", T1);

        RequestStep step = r.getSteps().getFirst();
        assertThat(step.getDecidedBy()).isEqualTo(manager);
        assertThat(step.getDecidedAt()).isEqualTo(T1);
        assertThat(step.getComment()).isEqualTo("within budget");
        assertThat(r.getUpdatedAt()).isEqualTo(T1);
    }

    @Test
    void rejectEndsRequestAndSkipsRemainingSteps() {
        ApprovalRequest r = request(List.of(MANAGER_STEP, FINANCE_STEP));

        ApprovalRequest.Transition t = r.reject(manager, Role.MANAGER, "no budget", T1);

        assertThat(r.getStatus()).isEqualTo(RequestStatus.REJECTED);
        assertThat(r.getCurrentStepOrder()).isNull();
        assertThat(r.getSteps()).extracting(RequestStep::getStatus)
                .containsExactly(StepStatus.REJECTED, StepStatus.SKIPPED);
        assertThat(t).isEqualTo(new ApprovalRequest.Transition(RequestStatus.PENDING, RequestStatus.REJECTED, 1));
    }

    @Test
    void rejectAtSecondStepKeepsFirstApproval() {
        ApprovalRequest r = request(List.of(MANAGER_STEP, FINANCE_STEP));
        r.approve(manager, Role.MANAGER, null, T1);

        r.reject(finance, Role.FINANCE, "over policy", T1);

        assertThat(r.getSteps()).extracting(RequestStep::getStatus)
                .containsExactly(StepStatus.APPROVED, StepStatus.REJECTED);
    }

    @Test
    void requesterCanCancelPendingRequest() {
        ApprovalRequest r = request(List.of(MANAGER_STEP, FINANCE_STEP));

        ApprovalRequest.Transition t = r.cancel(requester, T1);

        assertThat(r.getStatus()).isEqualTo(RequestStatus.CANCELLED);
        assertThat(r.getSteps()).extracting(RequestStep::getStatus).containsOnly(StepStatus.SKIPPED);
        assertThat(t.stepOrder()).isEqualTo(1);
    }

    @Test
    void onlyRequesterCanCancel() {
        ApprovalRequest r = request(List.of(MANAGER_STEP));

        assertApiError(() -> r.cancel(manager, T1), HttpStatus.FORBIDDEN, "NOT_REQUESTER");
        assertThat(r.getStatus()).isEqualTo(RequestStatus.PENDING);
    }

    @Test
    void requesterCannotApproveOwnRequestEvenWithMatchingRole() {
        ApprovalRequest r = request(List.of(MANAGER_STEP));

        assertApiError(() -> r.approve(requester, Role.MANAGER, null, T1), HttpStatus.FORBIDDEN, "SELF_APPROVAL_NOT_ALLOWED");
    }

    @Test
    void requesterCannotRejectOwnRequest() {
        ApprovalRequest r = request(List.of(MANAGER_STEP));

        assertApiError(() -> r.reject(requester, Role.MANAGER, "x", T1), HttpStatus.FORBIDDEN, "SELF_APPROVAL_NOT_ALLOWED");
    }

    @Test
    void wrongRoleCannotApproveCurrentStep() {
        ApprovalRequest r = request(List.of(MANAGER_STEP, FINANCE_STEP));

        assertApiError(() -> r.approve(finance, Role.FINANCE, null, T1), HttpStatus.FORBIDDEN, "NOT_CURRENT_APPROVER");
        assertThat(r.getCurrentStepOrder()).isEqualTo(1);
    }

    @Test
    void adminRoleIsNotAWildcardApprover() {
        ApprovalRequest r = request(List.of(MANAGER_STEP));

        assertApiError(() -> r.approve(UUID.randomUUID(), Role.ADMIN, null, T1), HttpStatus.FORBIDDEN, "NOT_CURRENT_APPROVER");
    }

    @Test
    void cannotApproveFinishedRequest() {
        ApprovalRequest r = request(List.of(MANAGER_STEP));
        r.approve(manager, Role.MANAGER, null, T1);

        assertApiError(() -> r.approve(manager, Role.MANAGER, null, T1), HttpStatus.CONFLICT, "REQUEST_NOT_PENDING");
    }

    @Test
    void cannotRejectCancelledRequest() {
        ApprovalRequest r = request(List.of(MANAGER_STEP));
        r.cancel(requester, T1);

        assertApiError(() -> r.reject(manager, Role.MANAGER, "x", T1), HttpStatus.CONFLICT, "REQUEST_NOT_PENDING");
    }

    @Test
    void cannotCancelRejectedRequest() {
        ApprovalRequest r = request(List.of(MANAGER_STEP));
        r.reject(manager, Role.MANAGER, "no", T1);

        assertApiError(() -> r.cancel(requester, T1), HttpStatus.CONFLICT, "REQUEST_NOT_PENDING");
    }

    @Test
    void cannotCancelAutoApprovedRequest() {
        ApprovalRequest r = request(List.of());

        assertApiError(() -> r.cancel(requester, T1), HttpStatus.CONFLICT, "REQUEST_NOT_PENDING");
    }

    @Test
    void visibleToRequesterAdminAndRolesOnRoute() {
        ApprovalRequest r = request(List.of(MANAGER_STEP, FINANCE_STEP));

        assertThat(r.isVisibleTo(requester, Role.EMPLOYEE)).isTrue();
        assertThat(r.isVisibleTo(UUID.randomUUID(), Role.ADMIN)).isTrue();
        assertThat(r.isVisibleTo(UUID.randomUUID(), Role.MANAGER)).isTrue();
        assertThat(r.isVisibleTo(UUID.randomUUID(), Role.FINANCE)).isTrue();
    }

    @Test
    void notVisibleToRolesOffRoute() {
        ApprovalRequest r = request(List.of(MANAGER_STEP));

        assertThat(r.isVisibleTo(UUID.randomUUID(), Role.DIRECTOR)).isFalse();
        assertThat(r.isVisibleTo(UUID.randomUUID(), Role.EMPLOYEE)).isFalse();
    }

    private static void assertApiError(Runnable action, HttpStatus status, String code) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(status);
                    assertThat(e.getCode()).isEqualTo(code);
                });
    }
}
