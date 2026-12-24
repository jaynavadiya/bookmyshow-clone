--liquibase formatted sql

--changeset booking:003-show-seat-hold-index
-- Confirm, release and lockHeld all look seats up by hold_id. Without this they walk every held seat
-- (and the dead index entries of past holds), so they get slower exactly when an on-sale is busiest.
CREATE INDEX idx_show_seat_hold_id ON show_seat (hold_id) WHERE status = 'HELD';
