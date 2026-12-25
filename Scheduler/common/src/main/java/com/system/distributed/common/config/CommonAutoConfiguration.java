package com.system.distributed.common.config;

import com.zaxxer.hikari.HikariConfig;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Shared database pool defaults and environment configuration applied uniformly
 * to the API, scheduler, and worker services. JSON mapping uses Spring Boot 4's
 * default Jackson 3 setup (ISO-8601 for java.time).
 */
@AutoConfiguration
@EnableConfigurationProperties(CommonProperties.class)
public class CommonAutoConfiguration {

    @Bean
    static BeanPostProcessor hikariPoolCustomizer(CommonProperties properties) {
        CommonProperties.Pool pool = properties.getPool();
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof HikariConfig config) {
                    config.setMaximumPoolSize(pool.getMaximumPoolSize());
                    config.setMinimumIdle(pool.getMinimumIdle());
                    config.setConnectionTimeout(pool.getConnectionTimeoutMs());
                    config.setIdleTimeout(pool.getIdleTimeoutMs());
                    config.setMaxLifetime(pool.getMaxLifetimeMs());
                    config.setLeakDetectionThreshold(pool.getLeakDetectionThresholdMs());
                }
                return bean;
            }
        };
    }
}
