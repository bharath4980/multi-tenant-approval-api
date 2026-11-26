package io.github.bharath4980.approvals.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lets the app be configured with one hosted-Postgres connection string, the format Neon,
 * Render and Heroku hand out:
 * {@code postgresql://owner:password@host/db?sslmode=require}.
 *
 * <p>If {@code DATABASE_URL} is set, it is split into the JDBC URL plus the owner credentials
 * that Flyway uses. The application itself still connects as the separate, limited
 * {@code DB_APP_USER} role, so row-level security keeps applying.
 */
public class DatabaseUrlEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String DATABASE_URL = "DATABASE_URL";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String databaseUrl = environment.getProperty(DATABASE_URL);
        if (databaseUrl == null || databaseUrl.isBlank()) {
            return;
        }
        environment.getPropertySources().addFirst(new MapPropertySource("databaseUrl", toProperties(databaseUrl)));
    }

    static Map<String, Object> toProperties(String databaseUrl) {
        URI uri = URI.create(databaseUrl.trim());
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("postgres") && !scheme.equals("postgresql")) {
            throw new IllegalArgumentException("DATABASE_URL must start with postgresql://");
        }
        String host = uri.getHost();
        if (host == null || uri.getRawUserInfo() == null || uri.getPath() == null || uri.getPath().length() < 2) {
            throw new IllegalArgumentException("DATABASE_URL must look like postgresql://user:password@host/database");
        }
        if (host.contains("-pooler")) {
            // The app keeps the tenant id in a session setting. A transaction-mode pooler (PgBouncer)
            // can hand the next transaction a different server session, so that setting could be lost
            // or belong to someone else. Refuse rather than risk mixing tenants.
            throw new IllegalArgumentException(
                    "DATABASE_URL points at a connection pooler (-pooler host). Use the direct connection string.");
        }
        String[] userInfo = uri.getRawUserInfo().split(":", 2);
        if (userInfo.length != 2) {
            throw new IllegalArgumentException("DATABASE_URL must include a user and a password");
        }

        List<String> params = new ArrayList<>();
        boolean hasSslMode = false;
        if (uri.getRawQuery() != null) {
            for (String param : uri.getRawQuery().split("&")) {
                String name = param.split("=", 2)[0];
                if (name.equals("channel_binding")) {
                    continue; // libpq-only parameter; the JDBC driver negotiates this itself
                }
                hasSslMode |= name.equals("sslmode");
                params.add(param);
            }
        }
        if (!hasSslMode) {
            params.add("sslmode=require");
        }
        String jdbcUrl = "jdbc:postgresql://" + host + (uri.getPort() > 0 ? ":" + uri.getPort() : "")
                + uri.getRawPath() + "?" + String.join("&", params);

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("DB_URL", jdbcUrl);
        properties.put("DB_OWNER_USER", decode(userInfo[0]));
        properties.put("DB_OWNER_PASSWORD", decode(userInfo[1]));
        return properties;
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
