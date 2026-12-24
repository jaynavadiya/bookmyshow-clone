--liquibase formatted sql

--changeset bms-messaging:001-outbox-event
-- No schema prefix: each service applies this into its own default schema.
CREATE TABLE outbox_event (
    id           uuid        PRIMARY KEY,
    topic        text        NOT NULL,
    aggregate_id text        NOT NULL,
    event_type   text        NOT NULL,
    version      int         NOT NULL,
    payload      jsonb       NOT NULL,  -- the full envelope, sent to Kafka verbatim
    created_at   timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz
);

-- The relay only ever looks at unpublished rows; keep that index tiny.
CREATE INDEX idx_outbox_event_unpublished ON outbox_event (created_at) WHERE published_at IS NULL;

--changeset bms-messaging:002-processed-event
CREATE TABLE processed_event (
    event_id     uuid        PRIMARY KEY,
    processed_at timestamptz NOT NULL DEFAULT now()
);
