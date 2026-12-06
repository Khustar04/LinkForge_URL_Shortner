package com.linkforge.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
class DatabaseConfiguration {

    @Bean
    static BeanFactoryPostProcessor validateDatabaseCredentials(Environment environment) {
        return beanFactory -> {
            requireCredential(environment, "spring.datasource.username", "DB_USERNAME");
            requireCredential(environment, "spring.datasource.password", "DB_PASSWORD");
        };
    }

    private static void requireCredential(Environment environment, String property, String variable) {
        String value = null;
        try {
            value = environment.getProperty(property);
        } catch (IllegalArgumentException ignored) {
            // Report the variable name without including the unresolved configuration.
        }
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Set " + variable + " before starting LinkForge.");
        }
    }
}
