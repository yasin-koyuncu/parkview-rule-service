package com.parkview.ruleengine.messaging;

/**
 * The events this service consumes and publishes (ADR 0021 of parkview-e2e): a topic and, per event, its type. The event type is the {@code event-type} header of the
 * Kafka record; for the events published through the outbox it is the {@code event_type} column of the row, the topic is the {@code topic} column.
 */
public final class RuleEvents {

    // consumed
    public static final String VEHICLE_TOPIC = "parkview.vehicle";
    public static final String SESSION_TOPIC = "parkview.session";
    public static final String PAYMENT_TOPIC = "parkview.payment";
    public static final String MAPPING_TOPIC = "parkview.mapping";

    public static final String VEHICLE_DETECTED = "vehicle.detected";
    public static final String SESSION_ENDED = "session.ended";
    public static final String PAYMENT_COMPLETED_FINE = "payment.completed.fine";
    public static final String MAP_UPDATED = "map.updated";

    // published (outbox)
    public static final String VIOLATION_TOPIC = "parkview.violation";

    public static final String VIOLATION_CREATED = "violation.created";
    public static final String VIOLATION_RESOLVED = "violation.resolved";
    public static final String VIOLATION_GRACE_ENDING = "violation.grace.ending";
    /** A permit is about to run out (ADR 0035): on the same topic, which carries the events of the rule service. */
    public static final String PERMIT_EXPIRING = "permit.expiring";
    /** A parking is about to reach its longest stay (ADR 0036): on the same topic. */
    public static final String SESSION_LIMIT_ENDING = "session.limit.ending";
    public static final String FINE_ISSUED = "fine.issued";
    public static final String FINE_PAID = "fine.paid";
    public static final String FINE_VOIDED = "fine.voided";
    public static final String FINE_DISPUTED = "fine.disputed";
    public static final String FINE_DISPUTE_DECIDED = "fine.dispute.decided";

    private RuleEvents() {
    }
}
