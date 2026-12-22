--liquibase formatted sql

--changeset booking:001-show-seat
-- Per-show seat inventory. Section/row/number/price are copied from catalog at show creation,
-- so booking never needs to call catalog on the hot path.
CREATE TABLE show_seat (
    show_id     bigint        NOT NULL,
    seat_id     bigint        NOT NULL,
    section     text          NOT NULL,
    row_label   text          NOT NULL,
    seat_number int           NOT NULL,
    price       numeric(10,2) NOT NULL,
    status      varchar(16)   NOT NULL DEFAULT 'AVAILABLE',
    hold_id     uuid,
    held_until  timestamptz,
    booking_id  uuid,
    updated_at  timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (show_id, seat_id),
    CONSTRAINT show_seat_status_check CHECK (status IN ('AVAILABLE', 'HELD', 'BOOKED'))
);

-- For the expiry sweeper: only HELD rows are indexed, so it stays small.
CREATE INDEX idx_show_seat_held_until ON show_seat (held_until) WHERE status = 'HELD';
