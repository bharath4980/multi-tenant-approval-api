package io.github.bharath4980.approvals.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class DatabaseUrlEnvironmentPostProcessorTest {

    private final DatabaseUrlEnvironmentPostProcessor processor = new DatabaseUrlEnvironmentPostProcessor();

    @Test
    void splitsNeonStyleUrlIntoJdbcUrlAndOwnerCredentials() {
        Map<String, Object> props = DatabaseUrlEnvironmentPostProcessor.toProperties(
                "postgresql://neondb_owner:s3cr%40t@ep-cool-name-123.us-west-2.aws.neon.tech/approvals?sslmode=require&channel_binding=require");

        assertThat(props).containsEntry("DB_URL",
                        "jdbc:postgresql://ep-cool-name-123.us-west-2.aws.neon.tech/approvals?sslmode=require")
                .containsEntry("DB_OWNER_USER", "neondb_owner")
                .containsEntry("DB_OWNER_PASSWORD", "s3cr@t");
    }

    @Test
    void keepsPortAndAddsSslModeWhenMissing() {
        Map<String, Object> props = DatabaseUrlEnvironmentPostProcessor.toProperties("postgres://u:p@db.example.com:6543/app");

        assertThat(props.get("DB_URL")).isEqualTo("jdbc:postgresql://db.example.com:6543/app?sslmode=require");
    }

    @Test
    void keepsExplicitSslModeAndOtherParameters() {
        Map<String, Object> props = DatabaseUrlEnvironmentPostProcessor.toProperties(
                "postgresql://u:p@localhost:5432/app?sslmode=disable&connectTimeout=5");

        assertThat(props.get("DB_URL")).isEqualTo("jdbc:postgresql://localhost:5432/app?sslmode=disable&connectTimeout=5");
    }

    @Test
    void refusesTransactionPoolerHost() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> DatabaseUrlEnvironmentPostProcessor.toProperties(
                        "postgresql://u:p@ep-cool-name-123-pooler.us-west-2.aws.neon.tech/app"))
                .withMessageContaining("pooler");
    }

    @Test
    void refusesNonPostgresScheme() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> DatabaseUrlEnvironmentPostProcessor.toProperties("mysql://u:p@host/app"));
    }

    @Test
    void refusesUrlWithoutPasswordOrDatabase() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> DatabaseUrlEnvironmentPostProcessor.toProperties("postgresql://onlyuser@host/app"));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> DatabaseUrlEnvironmentPostProcessor.toProperties("postgresql://u:p@host"));
    }

    @Test
    void addsPropertiesWithHighestPriorityWhenDatabaseUrlIsSet() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("DATABASE_URL", "postgresql://owner:pw@db.example.com/app")
                .withProperty("DB_URL", "jdbc:postgresql://localhost/ignored");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("DB_URL")).isEqualTo("jdbc:postgresql://db.example.com/app?sslmode=require");
        assertThat(env.getProperty("DB_OWNER_USER")).isEqualTo("owner");
    }

    @Test
    void doesNothingWithoutDatabaseUrl() {
        MockEnvironment env = new MockEnvironment().withProperty("DB_URL", "jdbc:postgresql://localhost/app");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("DB_URL")).isEqualTo("jdbc:postgresql://localhost/app");
        assertThat(env.getPropertySources().contains("databaseUrl")).isFalse();
    }
}
