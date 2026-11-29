package com.parkview.ruleengine;

import com.parkview.platform.outbox.OutboxEvent;
import com.parkview.platform.outbox.OutboxResult;
import com.parkview.platform.outbox.OutboxSink;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * An {@link OutboxSink} that delivers every row to a list instead of Kafka: the relay, the claim and the marking of rows are the real thing, only the broker is
 * replaced. It replaces the Kafka sink of the platform (which backs off for an {@code OutboxSink} bean of the service), so no producer is created.
 */
public class RecordingOutboxSink implements OutboxSink {

    /** What the relay handed over for one row: the topic, the event type, the row id (the {@code message-id} header) and the JSON body. */
    public record Published(String topic, String eventType, UUID messageId, String aggregateId, String body) {
    }

    private final List<Published> published = new CopyOnWriteArrayList<>();

    @Override
    public List<OutboxResult> send(List<OutboxEvent> batch) {
        List<OutboxResult> results = new ArrayList<>();
        for (OutboxEvent event : batch) {
            published.add(new Published(event.getTopic(), event.getEventType(), event.getId(), event.getAggregateId(), event.getPayload()));
            results.add(OutboxResult.sent(event));
        }
        return results;
    }

    /** Everything delivered so far, oldest first. */
    public List<Published> published() {
        return published;
    }

    public void clear() {
        published.clear();
    }
}
