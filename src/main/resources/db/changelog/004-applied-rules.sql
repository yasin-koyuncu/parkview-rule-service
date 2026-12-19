-- liquibase formatted sql

--changeset parkview:4-applied-rules
-- The rule that decided a violation as data, next to the text (`rule_summary`) (review F17 of 2026-12): the rules as they were when the violation
-- was opened (id, label, window, vehicles, limit, the role they played), frozen onto the violation and into the evidence of the fine. The id is the one
-- the rule has in mapping-service, whose rule history shows who changed it and when, so a disputed fine can be traced to its rule even after the rule
-- was changed or deleted. null = not recorded (rows from before this changeset), [] = no rule decided it (spot type, the zone, a spot's own limit).
-- fine_evidence is immutable (trigger on update and delete); adding a column does not touch that, and old rows keep null.
alter table spot_violations add column applied_rules jsonb;
alter table fine_evidence add column applied_rules jsonb;
