package io.github.bharath4980.approvals.idempotency;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RequestFingerprintTest {

    private final UUID workflow = UUID.randomUUID();

    private String hash(String title, String description, String amount, String currency) {
        return RequestFingerprint.of(workflow, title, description, new BigDecimal(amount), currency);
    }

    @Test
    void sameInputGivesSameHash() {
        assertThat(hash("Laptop", "x", "100.00", "USD")).isEqualTo(hash("Laptop", "x", "100.00", "USD"));
    }

    @Test
    void hashIsHexSha256() {
        assertThat(hash("Laptop", "x", "1", "USD")).hasSize(64).matches("[0-9a-f]+");
    }

    @Test
    void equivalentAmountsHashTheSame() {
        assertThat(hash("Laptop", "x", "100", "USD"))
                .isEqualTo(hash("Laptop", "x", "100.0", "USD"))
                .isEqualTo(hash("Laptop", "x", "100.00", "USD"));
    }

    @Test
    void currencyCaseAndSurroundingWhitespaceAreIgnored() {
        assertThat(hash(" Laptop ", "x", "5", "usd")).isEqualTo(hash("Laptop", "x", "5", "USD"));
    }

    @Test
    void differentAmountGivesDifferentHash() {
        assertThat(hash("Laptop", "x", "100", "USD")).isNotEqualTo(hash("Laptop", "x", "100.01", "USD"));
    }

    @Test
    void differentWorkflowGivesDifferentHash() {
        String other = RequestFingerprint.of(UUID.randomUUID(), "Laptop", "x", new BigDecimal("1"), "USD");
        assertThat(hash("Laptop", "x", "1", "USD")).isNotEqualTo(other);
    }

    @Test
    void missingDescriptionEqualsEmptyDescription() {
        assertThat(RequestFingerprint.of(workflow, "Laptop", null, BigDecimal.ONE, "USD"))
                .isEqualTo(RequestFingerprint.of(workflow, "Laptop", "", BigDecimal.ONE, "USD"));
    }

    @Test
    void fieldBoundariesCannotBeShiftedToCollide() {
        // "ab" + "c" must not equal "a" + "bc"
        assertThat(hash("ab", "c", "1", "USD")).isNotEqualTo(hash("a", "bc", "1", "USD"));
    }
}
