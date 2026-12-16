-- liquibase formatted sql

--changeset parkview:2-permit-expiry-reminders
-- The notice before a permit ends (ADR 0035 of parkview-e2e): one at the first threshold ("soon", 7 days by default) and one at the second
-- ("urgent", 24 hours). Each is claimed with a guarded update on these columns, in the transaction that writes the event to the outbox, so a notice
-- goes out once per permit however many instances sweep. A permit that is not announced for a reason (too short to need it, renewed by a later
-- permit) is claimed too, without an event, so the sweep does not look at it again.
alter table plate_permits
  add column expiry_soon_sent_at   timestamptz,
  add column expiry_urgent_sent_at timestamptz;
