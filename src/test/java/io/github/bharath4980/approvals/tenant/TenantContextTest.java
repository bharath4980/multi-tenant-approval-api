package io.github.bharath4980.approvals.tenant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantContextTest {

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void emptyByDefault() {
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void requireFailsWhenNoTenantBound() {
        assertThatIllegalStateException().isThrownBy(TenantContext::require);
    }

    @Test
    void bindAndClear() {
        UUID tenant = UUID.randomUUID();
        TenantContext.bind(tenant);
        assertThat(TenantContext.require()).isEqualTo(tenant);

        TenantContext.clear();
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void callAsBindsOnlyForTheCall() {
        UUID tenant = UUID.randomUUID();

        UUID seen = TenantContext.callAs(tenant, TenantContext::require);

        assertThat(seen).isEqualTo(tenant);
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void callAsRestoresPreviousTenant() {
        UUID outer = UUID.randomUUID();
        TenantContext.bind(outer);

        TenantContext.callAs(UUID.randomUUID(), () -> "ignored");

        assertThat(TenantContext.require()).isEqualTo(outer);
    }

    @Test
    void callAsRestoresEvenWhenActionThrows() {
        assertThatThrownBy(() -> TenantContext.callAs(UUID.randomUUID(), () -> {
            throw new IllegalArgumentException("boom");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void valueIsPerThread() throws Exception {
        TenantContext.bind(UUID.randomUUID());
        Object[] seenOnOtherThread = new Object[1];

        Thread other = new Thread(() -> seenOnOtherThread[0] = TenantContext.current());
        other.start();
        other.join();

        assertThat(seenOnOtherThread[0]).isEqualTo(java.util.Optional.empty());
    }
}
