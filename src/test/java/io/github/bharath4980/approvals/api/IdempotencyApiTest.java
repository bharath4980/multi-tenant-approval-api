package io.github.bharath4980.approvals.api;

import io.github.bharath4980.approvals.support.ApiClient;
import io.github.bharath4980.approvals.support.ApiClient.Response;
import io.github.bharath4980.approvals.support.ApiClient.Scenario;
import io.github.bharath4980.approvals.support.IntegrationTest;
import io.github.bharath4980.approvals.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static io.github.bharath4980.approvals.support.ApiClient.requestBody;
import static org.assertj.core.api.Assertions.assertThat;

class IdempotencyApiTest extends IntegrationTest {

    private Scenario s;

    @BeforeEach
    void setUp() {
        s = api.expenseScenario();
    }

    private long myRequestCount(String token) {
        return api.get("/api/requests?view=mine", token).body().get("totalElements").asLong();
    }

    @Test
    void missingIdempotencyKeyIsRejected() {
        Response response = api.submit(s.employee().token(), null, requestBody(s.workflowId(), "10"));

        assertThat(response.status()).isEqualTo(400);
        assertThat(myRequestCount(s.employee().token())).isZero();
    }

    @Test
    void malformedIdempotencyKeyIsRejected() {
        Response tooShort = api.submit(s.employee().token(), "abc", requestBody(s.workflowId(), "10"));
        Response badChars = api.submit(s.employee().token(), "has spaces in it", requestBody(s.workflowId(), "10"));

        assertThat(tooShort.code()).isEqualTo("INVALID_IDEMPOTENCY_KEY");
        assertThat(badChars.code()).isEqualTo("INVALID_IDEMPOTENCY_KEY");
    }

    @Test
    void firstCallIsNotMarkedAsReplay() {
        Response response = api.submit(s.employee().token(), ApiClient.newKey(), requestBody(s.workflowId(), "10"));

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.headers().getFirst("Idempotent-Replayed")).isEqualTo("false");
        assertThat(response.headers().getLocation()).hasToString("/api/requests/" + response.body().get("id").asText());
    }

    @Test
    void retryWithSameKeyAndBodyReturnsTheOriginalRequest() {
        String key = ApiClient.newKey();
        Response first = api.submit(s.employee().token(), key, requestBody(s.workflowId(), "75.50"));

        Response retry = api.submit(s.employee().token(), key, requestBody(s.workflowId(), "75.50"));

        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(retry.body().get("id").asText()).isEqualTo(first.body().get("id").asText());
        assertThat(myRequestCount(s.employee().token())).isEqualTo(1);
    }

    @Test
    void replayReturnsCurrentStateOfTheRequest() {
        String key = ApiClient.newKey();
        Response first = api.submit(s.employee().token(), key, requestBody(s.workflowId(), "10"));
        api.approve(s.manager().token(), first.body());

        Response retry = api.submit(s.employee().token(), key, requestBody(s.workflowId(), "10"));

        assertThat(retry.body().get("status").asText()).isEqualTo("APPROVED");
    }

    @Test
    void equivalentAmountFormatsCountAsTheSameBody() {
        String key = ApiClient.newKey();
        api.submit(s.employee().token(), key, requestBody(s.workflowId(), "100"));

        Response retry = api.submit(s.employee().token(), key, requestBody(s.workflowId(), "100.00"));

        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
    }

    @Test
    void reusingKeyWithDifferentBodyIsRejected() {
        String key = ApiClient.newKey();
        api.submit(s.employee().token(), key, requestBody(s.workflowId(), "100"));

        Response reused = api.submit(s.employee().token(), key, requestBody(s.workflowId(), "9999"));

        assertThat(reused.status()).isEqualTo(422);
        assertThat(reused.code()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(myRequestCount(s.employee().token())).isEqualTo(1);
    }

    @Test
    void keysAreScopedPerUser() {
        String key = ApiClient.newKey();
        var colleague = api.newUser(s.tenant(), Role.EMPLOYEE);

        Response mine = api.submit(s.employee().token(), key, requestBody(s.workflowId(), "10"));
        Response theirs = api.submit(colleague.token(), key, requestBody(s.workflowId(), "10"));

        assertThat(theirs.status()).isEqualTo(201);
        assertThat(theirs.headers().getFirst("Idempotent-Replayed")).isEqualTo("false");
        assertThat(theirs.body().get("id").asText()).isNotEqualTo(mine.body().get("id").asText());
    }

    @Test
    void keysAreScopedPerTenant() {
        String key = ApiClient.newKey();
        Scenario other = api.expenseScenario();

        Response a = api.submit(s.employee().token(), key, requestBody(s.workflowId(), "10"));
        Response b = api.submit(other.employee().token(), key, requestBody(other.workflowId(), "10"));

        assertThat(a.status()).isEqualTo(201);
        assertThat(b.status()).isEqualTo(201);
        assertThat(b.headers().getFirst("Idempotent-Replayed")).isEqualTo("false");
    }

    @Test
    void failedCreateDoesNotBurnTheKey() {
        String key = ApiClient.newKey();
        Response failed = api.submit(s.employee().token(), key, requestBody(UUID.randomUUID(), "10"));

        Response retry = api.submit(s.employee().token(), key, requestBody(s.workflowId(), "10"));

        assertThat(failed.status()).isEqualTo(404);
        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("false");
    }

    @Test
    void concurrentRetriesWithSameKeyCreateExactlyOneRequest() throws Exception {
        String key = ApiClient.newKey();
        Map<String, Object> body = requestBody(s.workflowId(), "640.00");
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Response>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<Response> call = () -> {
                    start.await();
                    return api.submit(s.employee().token(), key, body);
                };
                futures.add(pool.submit(call));
            }
            start.countDown();

            List<Response> responses = new ArrayList<>();
            for (Future<Response> f : futures) {
                responses.add(f.get());
            }

            assertThat(responses).extracting(Response::status).containsOnly(201);
            assertThat(responses).extracting(r -> r.body().get("id").asText()).containsOnly(responses.getFirst().body().get("id").asText());
            assertThat(responses).filteredOn(r -> "false".equals(r.headers().getFirst("Idempotent-Replayed"))).hasSize(1);
            assertThat(myRequestCount(s.employee().token())).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void replaysAreCountedInMetrics() {
        double before = replayCount();
        String key = ApiClient.newKey();
        api.submit(s.employee().token(), key, requestBody(s.workflowId(), "10"));
        api.submit(s.employee().token(), key, requestBody(s.workflowId(), "10"));
        api.submit(s.employee().token(), key, requestBody(s.workflowId(), "10"));

        assertThat(replayCount() - before).isEqualTo(2.0);
    }

    private double replayCount() {
        String metrics = api.get("/actuator/prometheus", null).raw();
        return metrics.lines()
                .filter(l -> l.startsWith("approvals_idempotency_replays_total"))
                .mapToDouble(l -> Double.parseDouble(l.substring(l.lastIndexOf(' ') + 1)))
                .sum();
    }
}
