---
description: Use when adding or changing a published or consumed event, an event type, a topic, a listener, or an event record in dto/event.
paths:
  - "src/main/java/com/parkview/ruleengine/messaging/**"
  - "src/main/java/com/parkview/ruleengine/dto/event/**"
  - "src/main/java/com/parkview/ruleengine/service/fine/FineEvents.java"
  - "src/main/java/com/parkview/ruleengine/service/violation/ViolationEvents.java"
  - "src/test/java/com/parkview/ruleengine/messaging/**"
  - "src/test/java/com/parkview/ruleengine/RuleServiceFlowTest.java"
  - "src/test/java/com/parkview/ruleengine/service/fine/FineEventPayloadTest.java"
last-verified: 2026-12-06
---

# Events and outbox

## Publishing

* The transport is not this service's business: the relay of `parkview-outbox` publishes every row to Kafka (ADR 0021; topic = the `topic` column, key = the aggregate id, headers `event-type` and `message-id`); there is no per-event Kafka code to write.
* `ViolationEvents` and `FineEvents` write each event to `outbox_events` with `OutboxService` (it refuses to run without a transaction). The relay, cleanup and `parkview.outbox.*` come from `parkview-outbox`.
* The published events and their topic are listed in CLAUDE.md §1. The message id is the outbox row id.
* Payloads are camelCase JSON with `occurredAt` (the time of the fact; `timestamp` in ms where the catalogue says so). Publishers only add fields; a breaking change needs a new event type. Events carry `siteId?` next to `zoneId?` (ADR 0009). `fine.disputed` and `fine.dispute.decided` never carry the message or the note.
* Every event with a `plate` carries `country` right after it (ISO 3166-1 alpha-2, upper case; ADR 0025 D9): the producer always sets it, a consumer treats an absent one as `SE` (`Plates.DEFAULT_COUNTRY`; `VehicleDetectedEvent.plateCountry()`, `SessionEndedEvent.plateCountry()`). The consumed records validate `@Pattern("^[A-Z]{2}$")`. `plate` stays the normalised text without a country prefix.
* A changed payload changes three things together: the record in `dto/event`, `../parkview-e2e/contracts/events.json`, and section 4.1 of `platform-standards.md`. `FineEventPayloadTest` pins the fine payloads; the e2e `test_contracts.py` validates what is really published.

## Consuming

* The four `*EventHandler` classes hold the logic and know no transport. `RuleKafkaListeners` calls them and is always active (no condition on a property). Topics and event types, consumed and published: `RuleEvents`.
* `map.updated` must reach every instance: Kafka gives each its own consumer group (`parkviewInstanceGroupId`) that starts at the end of the topic (`RuleKafkaListenersTest`). A shared group would hand the event to one instance only. The other three events are work: one group, one listener over their topics.
* Listeners take typed records. Do not catch-all-and-log: a transient failure propagates so the retry (6 attempts, the in-place back-off of `parkview-messaging`) and the dead letters (`<topic>.rule-service.dlt`) can work; handle only expected business outcomes quietly.
* The unique indexes `spot_violations_open_uq` and `spot_violations_fine_uq` guard redelivery (CLAUDE.md §3). No listener here reads the `message-id` header; do not rely on it.
* An observation older than `observation-max-age-seconds` is dropped; a fine is issued only for a violation seen within `fine-freshness-seconds`. Use the event time and the injected `Clock`.
* A payment the fine cannot account for (voided, already paid, other amount, unknown) becomes a `payment_needs_review` row in `fine_actions` (one per payment id) and counts `ruleengine.payments.needs_review{cause}`; never drop it.

## When it does NOT apply

REST controllers and the rule evaluation itself. Table changes: `baselines-and-schema.md`.
