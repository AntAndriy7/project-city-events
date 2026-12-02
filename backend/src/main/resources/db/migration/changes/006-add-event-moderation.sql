--liquibase formatted sql

--changeset cityevents:006-add-event-moderation
ALTER TABLE events
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN rejection_reason VARCHAR(1000);

-- The old API could not reject events, but local test data may contain manually rejected rows.
UPDATE events
SET rejection_reason = 'Rejection reason was not recorded before administrative moderation was added.'
WHERE status = 'REJECTED';

ALTER TABLE events ADD CONSTRAINT ck_events_rejection_reason CHECK (
    (status = 'REJECTED' AND rejection_reason IS NOT NULL AND rejection_reason ~ '[^[:space:]]')
    OR (status <> 'REJECTED' AND rejection_reason IS NULL)
);

--rollback ALTER TABLE events DROP CONSTRAINT ck_events_rejection_reason, DROP COLUMN rejection_reason, DROP COLUMN version;
