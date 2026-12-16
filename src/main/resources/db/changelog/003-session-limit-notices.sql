-- liquibase formatted sql

--changeset parkview:3-session-limit-notices
-- The notice before the longest stay of a parking is reached (ADR 0036 of parkview-e2e): one per parking session. The session belongs to
-- session-service, so the claim lives here, in a table of its own (no foreign key across schemas). A row is written in the transaction that writes the
-- event to the outbox, so the notice goes out once however many instances sweep; a parking that is left unannounced for a reason (a limit no longer
-- than the window, a limit already passed) gets a row too, without an event, so the sweep does not look at it again. Old rows are purged by the sweep.
create table session_limit_notices (
  session_id uuid        primary key,
  sent_at    timestamptz not null
);
