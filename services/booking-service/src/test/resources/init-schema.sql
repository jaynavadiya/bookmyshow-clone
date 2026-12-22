-- Mirrors deploy/compose/postgres/init: the service's schema must exist before Liquibase runs,
-- and the connecting role resolves unqualified table names to it.
CREATE SCHEMA booking;
ALTER ROLE test SET search_path = booking;
