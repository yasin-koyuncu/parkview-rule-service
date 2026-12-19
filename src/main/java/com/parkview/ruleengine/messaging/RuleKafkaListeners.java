package com.parkview.ruleengine.messaging;

import tools.jackson.databind.ObjectMapper;
import com.parkview.platform.messaging.KafkaEventDispatcher;
import com.parkview.ruleengine.dto.event.MapUpdatedEvent;
import com.parkview.ruleengine.dto.event.PaymentCompletedEvent;
import com.parkview.ruleengine.dto.event.SessionEndedEvent;
import com.parkview.ruleengine.dto.event.VehicleDetectedEvent;
import jakarta.validation.Validator;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * The four events this service consumes, read from Kafka (ADR 0021 of parkview-e2e); the handlers hold the business logic.
 *
 * <p>The events have two kinds of reader:
 * <ul>
 *   <li>The work of the service: one consumer group (the application name), so each observation, session end and fine payment is handled by one
 *       instance. <b>One listener per topic</b> ({@link #onVehicleEvent}, {@link #onSessionEvent}, {@link #onPaymentEvent}), each with its own
 *       thread, because a record that fails is retried in place with back-off (about 140 s) and the thread is held meanwhile: with one thread
 *       over the three topics a stuck payment stalled every observation of the instance and the other way round (review F13). A topic must
 *       never have two listeners in the group: they would split its partitions between them. The handlers do not rely on one thread: several
 *       instances and the jobs already run next to each other, and the database holds the invariants (one open violation per plate, spot and
 *       type: {@code spot_violations_open_uq}; a fine is changed under a row lock).</li>
 *   <li>{@link #onMapEvent} is a cache eviction: it must happen in the memory of <b>every</b> instance, so each instance has a consumer group of its own
 *       ({@code parkviewInstanceGroupId}). It starts at the end of the topic ({@code auto.offset.reset=latest}): the cache of a
 *       new instance is empty, so the events from before it started do not matter, and a group that is new at every start would otherwise replay the whole retention.</li>
 * </ul>
 * An invalid payload is dead-lettered at once, a transient failure is retried in place with back-off and then dead-lettered (see {@code parkview-messaging}).
 */
@Component
public class RuleKafkaListeners {

    static final String INSTANCE_GROUP = "#{@parkviewInstanceGroupId}";
    static final String START_AT_THE_END = "auto.offset.reset=latest";

    private final KafkaEventDispatcher work;
    private final KafkaEventDispatcher caches;

    RuleKafkaListeners(VehicleEventHandler vehicles, PaymentEventHandler payments, SessionEventHandler sessions, MapEventHandler maps,
                       ObjectMapper objectMapper, Validator validator) {
        this.work = new KafkaEventDispatcher(objectMapper, validator)
                .on(RuleEvents.VEHICLE_DETECTED, VehicleDetectedEvent.class, (id, event) -> vehicles.onVehicleDetected(event))
                .on(RuleEvents.PAYMENT_COMPLETED_FINE, PaymentCompletedEvent.class, (id, event) -> payments.onPaymentCompleted(event))
                .on(RuleEvents.SESSION_ENDED, SessionEndedEvent.class, (id, event) -> sessions.onSessionEnded(event));
        this.caches = new KafkaEventDispatcher(objectMapper, validator)
                .on(RuleEvents.MAP_UPDATED, MapUpdatedEvent.class, (id, event) -> maps.onMapUpdated(event));
    }

    // idIsGroup = false: the id names the container (and its thread), the group stays the one of the application
    @KafkaListener(id = "rule-vehicle", idIsGroup = false, topics = RuleEvents.VEHICLE_TOPIC)
    void onVehicleEvent(ConsumerRecord<String, String> record) {
        onEvent(record);
    }

    @KafkaListener(id = "rule-session", idIsGroup = false, topics = RuleEvents.SESSION_TOPIC)
    void onSessionEvent(ConsumerRecord<String, String> record) {
        onEvent(record);
    }

    @KafkaListener(id = "rule-payment", idIsGroup = false, topics = RuleEvents.PAYMENT_TOPIC)
    void onPaymentEvent(ConsumerRecord<String, String> record) {
        onEvent(record);
    }

    /** The event type picks the handler, whichever topic the record came from. */
    void onEvent(ConsumerRecord<String, String> record) {
        work.dispatch(record);
    }

    @KafkaListener(topics = RuleEvents.MAPPING_TOPIC, groupId = INSTANCE_GROUP, properties = START_AT_THE_END)
    void onMapEvent(ConsumerRecord<String, String> record) {
        caches.dispatch(record);
    }
}
