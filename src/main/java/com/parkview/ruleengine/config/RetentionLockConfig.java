package com.parkview.ruleengine.config;

import com.parkview.platform.retention.PostgresRetentionLock;
import com.parkview.platform.retention.RetentionLock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/** The lock that lets one instance at a time run the retention job (see {@link RetentionLock}). */
@Configuration(proxyBeanMethods = false)
public class RetentionLockConfig {

    /** Unique per service in the shared database: "PVRULE" in ASCII (the other services use their own, for example "PVSESS"). */
    public static final long LOCK_KEY = 0x505652554C45L;

    @Bean
    RetentionLock retentionLock(DataSource dataSource) {
        return PostgresRetentionLock.withKey(dataSource, LOCK_KEY);
    }
}
