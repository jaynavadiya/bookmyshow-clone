-- Runs once, on first start of an empty data volume (docker-entrypoint-initdb.d).
-- Database-per-service ideal, schema-per-service locally to save RAM: one Postgres,
-- three isolated schemas, each reachable only by its own role.
-- NOTE: passwords equal role names. LOCAL DEV ONLY.

CREATE DATABASE bms;
\connect bms

REVOKE ALL ON SCHEMA public FROM PUBLIC;
REVOKE CONNECT ON DATABASE bms FROM PUBLIC;

CREATE ROLE catalog_svc LOGIN PASSWORD 'catalog_svc';
CREATE ROLE booking_svc LOGIN PASSWORD 'booking_svc';
CREATE ROLE payment_svc LOGIN PASSWORD 'payment_svc';

GRANT CONNECT ON DATABASE bms TO catalog_svc, booking_svc, payment_svc;

CREATE SCHEMA catalog AUTHORIZATION catalog_svc;
CREATE SCHEMA booking AUTHORIZATION booking_svc;
CREATE SCHEMA payment AUTHORIZATION payment_svc;

-- Unqualified table names resolve to the service's own schema.
ALTER ROLE catalog_svc IN DATABASE bms SET search_path = catalog;
ALTER ROLE booking_svc IN DATABASE bms SET search_path = booking;
ALTER ROLE payment_svc IN DATABASE bms SET search_path = payment;
