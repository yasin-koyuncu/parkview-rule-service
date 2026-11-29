package com.parkview.ruleengine.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Drives the Kafka listeners of the service without a broker: an event is turned into the record the broker would deliver (topic, the {@code event-type} and
 * {@code message-id} headers, the JSON body) and handed to the listener of the topic, in the calling thread. What happens after that (dispatch, validation, the
 * handlers, the database, the outbox) is the real thing; what the broker adds (retry with back-off, dead letters) is the platform's and is not simulated: a failing
 * handler or an invalid payload throws here.
 */
public class KafkaFeed {

    private final RuleKafkaListeners listeners;
    private final ObjectMapper mapper;

    public KafkaFeed(RuleKafkaListeners listeners, ObjectMapper mapper) {
        this.listeners = listeners;
        this.mapper = mapper;
    }

    /** Delivers {@code payload} as JSON on {@code topic} with the given event type, to the listener that reads that topic. */
    public void send(String topic, String eventType, Object payload) {
        String json;
        try {
            json = mapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
        sendRaw(topic, eventType, json);
    }

    public void sendRaw(String topic, String eventType, String json) {
        ConsumerRecord<String, String> record = new ConsumerRecord<>(topic, 0, 0L, "key", json);
        record.headers().add("event-type", eventType.getBytes(StandardCharsets.UTF_8));
        record.headers().add("message-id", UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        if (RuleEvents.MAPPING_TOPIC.equals(topic)) {
            listeners.onMapEvent(record);
        } else {
            listeners.onEvent(record);
        }
    }
}
