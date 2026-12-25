-- liquibase formatted sql

--changeset parkview:6-fine-list-indexes
-- GET /api/v1/fines lists the fines of many sites newest first and finds a plate by its start. The indexes per site, zone and whole
-- plate do not serve either.
create index fines_issued_idx on fines (issued_at desc, id);
create index fines_plate_start_idx on fines (plate text_pattern_ops);
