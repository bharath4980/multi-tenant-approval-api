package io.github.bharath4980.approvals.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.bharath4980.approvals.support.ApiClient.Response;
import io.github.bharath4980.approvals.support.ApiClient.Scenario;
import io.github.bharath4980.approvals.support.ApiClient.UserFixture;
import io.github.bharath4980.approvals.support.IntegrationTest;
import io.github.bharath4980.approvals.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class OptimisticLockingApiTest extends IntegrationTest {

    private Scenario s;

    @BeforeEach
    void setUp() {
        s = api.expenseScenario();
    }

    @Test
    void versionIncrementsOnEveryDecision() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "4200");
        JsonNode afterManager = api.approve(s.manager().token(), request).body();
        JsonNode afterFinance = api.approve(s.finance().token(), afterManager).body();

        assertThat(request.get("version").asLong()).isZero();
        assertThat(afterManager.get("version").asLong()).isEqualTo(1);
        assertThat(afterFinance.get("version").asLong()).isEqualTo(2);
    }

    @Test
    void decisionBasedOnStaleVersionIsRejected() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "4200");
        api.approve(s.manager().token(), request); // version is now 1

        Response stale = api.decide("approve", s.finance().token(), request.get("id").asText(), 0, "looked fine at v0");

        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo("STALE_VERSION");
        assertThat(stale.body().get("detail").asText()).contains("current version 1");
    }

    @Test
    void staleCancelIsRejectedToo() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "4200");
        api.approve(s.manager().token(), request);

        Response stale = api.decide("cancel", s.employee().token(), request.get("id").asText(), 0, null);

        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo("STALE_VERSION");
    }

    @Test
    void versionIsRequired() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "100");

        Response response = api.post("/api/requests/" + request.get("id").asText() + "/approve",
                s.manager().token(), Map.of("comment", "no version"));

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body().get("errors").has("version")).isTrue();
    }

    @Test
    void negativeVersionIsRejected() {
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "100");

        Response response = api.decide("approve", s.manager().token(), request.get("id").asText(), -1, null);

        assertThat(response.status()).isEqualTo(400);
    }

    /**
     * Several managers click "approve" on the same step at the same moment, all holding version 0.
     * Exactly one may win; the rest must get 409 and nothing may be applied twice.
     */
    @Test
    void concurrentApprovalsOfSameStepApplyExactlyOnce() throws Exception {
        List<UserFixture> managers = new ArrayList<>(List.of(s.manager()));
        for (int i = 0; i < 4; i++) {
            managers.add(api.newUser(s.tenant(), Role.MANAGER));
        }
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "4200");
        String id = request.get("id").asText();

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(managers.size());
        List<Response> responses = new ArrayList<>();
        try {
            List<Future<Response>> futures = new ArrayList<>();
            for (UserFixture manager : managers) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return api.decide("approve", manager.token(), id, 0, "approve");
                }));
            }
            start.countDown();
            for (Future<Response> f : futures) {
                responses.add(f.get());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(responses).filteredOn(r -> r.status() == 200).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() != 200)
                .allSatisfy(r -> {
                    assertThat(r.status()).isEqualTo(409);
                    assertThat(r.code()).isIn("STALE_VERSION", "CONCURRENT_UPDATE");
                });

        JsonNode now = api.get("/api/requests/" + id, s.employee().token()).body();
        assertThat(now.get("version").asLong()).isEqualTo(1);
        assertThat(now.get("currentStepOrder").asInt()).isEqualTo(2);
        JsonNode audit = api.get("/api/requests/" + id + "/audit", s.employee().token()).body();
        assertThat(audit.findValuesAsText("action")).containsExactly("SUBMITTED", "STEP_APPROVED");
    }
}
