package io.github.bharath4980.approvals.idempotency;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * SHA-256 of the meaningful fields of a create call. Lets the server tell a genuine
 * retry (same key, same body) from a client bug (same key reused for a different body).
 * Amounts are normalised so 100, 100.0 and 100.00 hash the same.
 */
public final class RequestFingerprint {

    private RequestFingerprint() {
    }

    public static String of(UUID workflowId, String title, String description, BigDecimal amount, String currency) {
        String canonical = String.join("\u001f",
                Objects.toString(workflowId),
                Objects.toString(title, "").trim(),
                Objects.toString(description, "").trim(),
                amount == null ? "" : amount.stripTrailingZeros().toPlainString(),
                Objects.toString(currency, "").trim().toUpperCase(Locale.ROOT));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
