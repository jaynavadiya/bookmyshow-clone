--liquibase formatted sql

--changeset catalog:001-catalog-tables
CREATE TABLE venue (
    id   bigserial PRIMARY KEY,
    name text NOT NULL,
    city text NOT NULL
);

CREATE TABLE section (
    id            bigserial PRIMARY KEY,
    venue_id      bigint NOT NULL REFERENCES venue (id),
    name          text   NOT NULL,
    display_order int    NOT NULL
);
CREATE INDEX idx_section_venue ON section (venue_id);

CREATE TABLE seat (
    id          bigserial PRIMARY KEY,
    section_id  bigint NOT NULL REFERENCES section (id),
    row_label   text   NOT NULL,
    seat_number int    NOT NULL,
    UNIQUE (section_id, row_label, seat_number)
);

CREATE TABLE event (
    id               bigserial PRIMARY KEY,
    title            text NOT NULL,
    category         text NOT NULL,
    duration_minutes int  NOT NULL
);

CREATE TABLE show (
    id        bigserial   PRIMARY KEY,
    event_id  bigint      NOT NULL REFERENCES event (id),
    venue_id  bigint      NOT NULL REFERENCES venue (id),
    starts_at timestamptz NOT NULL,
    status    varchar(16) NOT NULL
);
CREATE INDEX idx_show_event ON show (event_id, starts_at);

CREATE TABLE show_section_price (
    show_id    bigint        NOT NULL REFERENCES show (id),
    section_id bigint        NOT NULL REFERENCES section (id),
    price      numeric(10,2) NOT NULL,
    PRIMARY KEY (show_id, section_id)
);
