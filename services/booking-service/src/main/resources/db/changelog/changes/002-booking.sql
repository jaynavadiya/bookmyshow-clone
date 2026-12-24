--liquibase formatted sql

--changeset booking:002-booking
-- A booking is created PENDING when seats are held; payment later confirms or cancels it.
-- The booking id doubles as show_seat.hold_id (one id to trace a hold from request to payment).
CREATE TABLE booking (
    id              uuid          PRIMARY KEY,
    show_id         bigint        NOT NULL,
    user_id         text          NOT NULL,
    status          varchar(16)   NOT NULL,
    amount          numeric(10,2),
    hold_expires_at timestamptz   NOT NULL,
    cancel_reason   text,
    idempotency_key text          NOT NULL,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    updated_at      timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT booking_status_check CHECK (status IN ('PENDING', 'CONFIRMED', 'CANCELLED')),
    -- Makes client retries safe: the same (user, key) can only ever create one booking.
    CONSTRAINT booking_idempotency_uq UNIQUE (user_id, idempotency_key)
);

-- For the hold-expiry sweeper: only PENDING rows are indexed, so it stays small.
CREATE INDEX idx_booking_pending_expiry ON booking (hold_expires_at) WHERE status = 'PENDING';

CREATE TABLE booking_seat (
    booking_id uuid   NOT NULL REFERENCES booking (id),
    show_id    bigint NOT NULL,
    seat_id    bigint NOT NULL,
    PRIMARY KEY (booking_id, seat_id)
);
