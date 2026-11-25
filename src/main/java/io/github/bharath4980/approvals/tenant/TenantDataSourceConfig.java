package io.github.bharath4980.approvals.tenant;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

@Configuration(proxyBeanMethods = false)
public class TenantDataSourceConfig {

    /**
     * Wraps Spring Boot's auto-configured Hikari pool in {@link TenantAwareDataSource}
     * so JPA, JdbcTemplate and the transaction manager all get tenant-scoped connections.
     * Flyway uses its own owner-account connection and is not wrapped.
     */
    @Bean
    static BeanPostProcessor tenantAwareDataSourcePostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if ("dataSource".equals(beanName) && bean instanceof DataSource dataSource
                        && !(bean instanceof TenantAwareDataSource)) {
                    return new TenantAwareDataSource(dataSource);
                }
                return bean;
            }
        };
    }
}
