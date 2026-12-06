package com.parkview.ruleengine.service.retention;

import com.parkview.platform.retention.RetentionLock;
import com.parkview.platform.retention.RetentionRunner;
import com.parkview.ruleengine.config.RetentionProperties;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

/**
 * Data retention of fines and violations (see {@link RuleRetention} for what is anonymised or deleted). The schedule is
 * {@code parkview.retention.cron}; {@link #run()} checks {@code parkview.retention.enabled}, so nothing runs while it is off (default).
 *
 * <p>One run at a time across all instances (a Postgres advisory lock, see {@link RetentionLock}): an instance that does not get the lock
 * skips the run. {@code dry-run} (the default) only counts. The log carries counts and table names, never a plate, an id or any text of a
 * row, and each run leaves an audit line at the start and at the end. The skeleton of the run (switch, lock, audit lines, metrics) is
 * {@link RetentionRunner}; this class is the part that is the rule service's own.
 */
@Component
public class RetentionJob {

    static final String SERVICE = "rule-service";

    /** @param counts rows handled per step, or in a dry run the rows that would be; null unless {@code COMPLETED} */
    public record Result(RetentionRunner.Status status, boolean dryRun, RuleRetention.Counts counts) {
    }

    private final RetentionProperties properties;
    private final RuleRetention retention;
    private final RetentionRunner runner;

    public RetentionJob(RetentionProperties properties, RetentionLock lock, RuleRetention retention, Clock clock, MeterRegistry meters) {
        this.properties = properties;
        this.retention = retention;
        this.runner = new RetentionRunner(SERVICE, lock, clock, meters);
    }

    @Scheduled(cron = "${parkview.retention.cron}")
    void scheduledRun() {
        run();
    }

    public Result run() {
        boolean dryRun = properties.dryRun();
        RetentionRunner.Outcome<RuleRetention.Counts> outcome = runner.run(properties.enabled(), dryRun, properties.batchSize(),
                properties.maxBatches(), "anonymised", "would_anonymise", start -> {
                    Instant evidenceCutoff = start.atZone(ZoneOffset.UTC).minus(properties.evidence()).toInstant();
                    Instant recordsCutoff = start.atZone(ZoneOffset.UTC).minus(properties.closedRecords()).toInstant();
                    Instant violationsCutoff = start.atZone(ZoneOffset.UTC).minus(properties.violations()).toInstant();
                    return dryRun
                            ? retention.count(evidenceCutoff, recordsCutoff, violationsCutoff)
                            : retention.run(evidenceCutoff, recordsCutoff, violationsCutoff);
                });
        return new Result(outcome.status(), outcome.dryRun(), outcome.counts());
    }
}
