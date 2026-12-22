--liquibase formatted sql

--changeset payment:001-payment
CREATE TABLE payment (
    id             uuid          PRIMARY KEY,
    -- UNIQUE is what makes charging idempotent: one payment per booking, however often the event is redelivered.
    booking_id     uuid          NOT NULL UNIQUE,
    amount         numeric(10,2) NOT NULL,
    status         varchar(16)   NOT NULL CHECK (status IN ('SUCCEEDED', 'FAILED', 'REFUNDED')),
    failure_reason text,
    created_at     timestamptz   NOT NULL DEFAULT now(),
    updated_at     timestamptz   NOT NULL DEFAULT now()
);
