-- Post-run correctness check for one show (psql -v show=<id>). Every count must be 0.
-- Reads all three schemas as the Postgres superuser: fine for a test harness, forbidden for services.
WITH b AS (SELECT * FROM booking.booking WHERE show_id = :show),
     bs AS (SELECT x.*, b.status FROM booking.booking_seat x JOIN b ON b.id = x.booking_id),
     s AS (SELECT * FROM booking.show_seat WHERE show_id = :show)
-- "never": wrong at any moment
SELECT 'never' AS kind, 'seat sold twice' AS check, count(*) AS violations
  FROM (SELECT seat_id FROM bs WHERE status = 'CONFIRMED' GROUP BY seat_id HAVING count(*) > 1) x
UNION ALL
SELECT 'never', 'booked seat without its confirmed booking', count(*) FROM s
  WHERE s.status = 'BOOKED' AND NOT EXISTS
    (SELECT 1 FROM bs WHERE bs.booking_id = s.booking_id AND bs.seat_id = s.seat_id AND bs.status = 'CONFIRMED')
UNION ALL
SELECT 'never', 'confirmed booking without its booked seat', count(*) FROM bs
  WHERE bs.status = 'CONFIRMED' AND NOT EXISTS
    (SELECT 1 FROM s WHERE s.seat_id = bs.seat_id AND s.status = 'BOOKED' AND s.booking_id = bs.booking_id)
UNION ALL
SELECT 'never', 'confirmed booking without successful payment', count(*) FROM b
  WHERE b.status = 'CONFIRMED' AND NOT EXISTS
    (SELECT 1 FROM payment.payment p WHERE p.booking_id = b.id AND p.status = 'SUCCEEDED')
-- "eventually": allowed while the saga is still running, must reach 0 once it has drained
UNION ALL
SELECT 'eventually', 'booking still pending', count(*) FROM b WHERE b.status = 'PENDING'
UNION ALL
SELECT 'eventually', 'seat still held', count(*) FROM s WHERE s.status = 'HELD'
UNION ALL
SELECT 'eventually', 'booking without a payment record', count(*) FROM b
  WHERE NOT EXISTS (SELECT 1 FROM payment.payment p WHERE p.booking_id = b.id)
UNION ALL
SELECT 'eventually', 'cancelled but charged and not refunded', count(*) FROM b
  JOIN payment.payment p ON p.booking_id = b.id WHERE b.status = 'CANCELLED' AND p.status = 'SUCCEEDED';
