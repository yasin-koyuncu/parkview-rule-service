-- liquibase formatted sql

--changeset parkview:5-unpaid-fines-index
-- GET /api/v1/fines/site-summaries counts the unpaid, not voided fines per site, for all sites of the caller in one query. Those are a small
-- part of a table that only grows, so the index holds them only.
create index fines_unpaid_site_idx on fines (site_id, issued_at) where not paid and voided_at is null;
