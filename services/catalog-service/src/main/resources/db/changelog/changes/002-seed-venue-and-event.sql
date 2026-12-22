--liquibase formatted sql

--changeset catalog:002-seed-venue-and-event
-- Demo data: 1 venue, 5 sections x 20 rows (A..T) x 50 seats = 5,000 seats, and one event.
-- Shows are NOT seeded: they are created via the API so ShowScheduled flows through the outbox.
INSERT INTO venue (name, city) VALUES ('Harbour Arena', 'Mumbai');

INSERT INTO section (venue_id, name, display_order)
SELECT v.id, s.name, s.display_order
FROM venue v,
     (VALUES ('Platinum', 1), ('Gold A', 2), ('Gold B', 3), ('Silver A', 4), ('Silver B', 5)) AS s (name, display_order)
WHERE v.name = 'Harbour Arena';

INSERT INTO seat (section_id, row_label, seat_number)
SELECT sec.id, chr(64 + r), n
FROM section sec, generate_series(1, 20) AS r, generate_series(1, 50) AS n;

INSERT INTO event (title, category, duration_minutes)
VALUES ('Midnight Echoes — World Tour', 'CONCERT', 150);
