package com.ecom.order_service.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigurationPropertiesValidationTests {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class);

    @Test
    void rejectsMissingDatasourcePassword() {
        contextRunner
                .withPropertyValues(
                        "spring.datasource.url=jdbc:postgresql://localhost:5432/orders_db",
                        "spring.datasource.username=postgres",
                        "spring.datasource.driver-class-name=org.postgresql.Driver",
                        "app.feign.inventory.connect-timeout=3s",
                        "app.feign.inventory.read-timeout=5s",
                        "app.feign.inventory.follow-redirects=true")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsUnresolvedDatasourcePlaceholder() {
        contextRunner
                .withPropertyValues(
                        "spring.datasource.url=jdbc:postgresql://localhost:5432/orders_db",
                        "spring.datasource.username=postgres",
                        "spring.datasource.password=${POSTGRES_PASSWORD}",
                        "spring.datasource.driver-class-name=org.postgresql.Driver",
                        "app.feign.inventory.connect-timeout=3s",
                        "app.feign.inventory.read-timeout=5s",
                        "app.feign.inventory.follow-redirects=true")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsInvalidFeignDuration() {
        contextRunner
                .withPropertyValues(
                        "app.feign.inventory.connect-timeout=-1s",
                        "app.feign.inventory.read-timeout=5s",
                        "app.feign.inventory.follow-redirects=true",
                        "spring.datasource.url=jdbc:postgresql://localhost:5432/orders_db",
                        "spring.datasource.username=postgres",
                        "spring.datasource.password=secret",
                        "spring.datasource.driver-class-name=org.postgresql.Driver")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({DatabaseProperties.class, InventoryFeignProperties.class})
    static class TestConfiguration {
    }
}
