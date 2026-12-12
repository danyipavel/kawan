-- Bookable resources (REQ-BK-001), bookings (REQ-BK-002..005) and check-ins (REQ-CI-001..003, REQ-MB-006).
-- Every table is tenant-owned: tenant_id NOT NULL, row-level security enabled and forced via
-- kawan_enable_tenant_rls (V1). Grants come from the default privileges of V1.
-- Credits reserved by bookings live in the members module (credit_reservation); a booking stores only what it used
-- and its own charge.

-- btree_gist lets the exclusion constraint combine "same resource" (uuid =) with "overlapping time" (range &&).
-- It is a trusted extension (PostgreSQL 13+), so a database owner without superuser rights may create it.
CREATE EXTENSION IF NOT EXISTS btree_gist;

-- Resources (BK-001). Opening hours are the location's; capacity is informational (always booked as one unit).
-- Credits per hour in hundredths of a credit, money in minor units.
CREATE TABLE resource (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid        NOT NULL REFERENCES tenant (id),
    location_id        uuid        NOT NULL REFERENCES location (id),
    name               text        NOT NULL,
    kind               text        NOT NULL CHECK (kind IN ('MEETING_ROOM', 'DESK', 'PHONE_BOOTH')),
    capacity           int         NOT NULL CHECK (capacity BETWEEN 1 AND 100),
    hourly_price_minor bigint      NOT NULL CHECK (hourly_price_minor BETWEEN 0 AND 100000000),
    currency           text        NOT NULL,
    credits_per_hour   int         NOT NULL CHECK (credits_per_hour BETWEEN 0 AND 10000),
    created_at         timestamptz NOT NULL
);
CREATE INDEX resource_location ON resource (location_id);
SELECT kawan_enable_tenant_rls('resource');

-- Bookings (BK-002..005). booking_date is the local date of start in the location's zone (the date whose
-- membership and credit period apply). charge_minor is the current charge: set to 0 when a cancellation refunds it.
-- credits_used is what the booking took from its period; credits_returned what a cancellation gave back.
-- member_id stays after erasure: the member row is then an anonymous reference (MB-005).
CREATE TABLE booking (
    id               uuid PRIMARY KEY,
    tenant_id        uuid        NOT NULL REFERENCES tenant (id),
    resource_id      uuid        NOT NULL REFERENCES resource (id),
    location_id      uuid        NOT NULL REFERENCES location (id),
    member_id        uuid        NOT NULL REFERENCES member (id),
    membership_id    uuid,
    start_at         timestamptz NOT NULL,
    end_at           timestamptz NOT NULL,
    booking_date     date        NOT NULL,
    status           text        NOT NULL CHECK (status IN ('CONFIRMED', 'CANCELLED')),
    price_minor      bigint      NOT NULL,
    charge_minor     bigint      NOT NULL CHECK (charge_minor >= 0),
    currency         text        NOT NULL,
    credits_used     int         NOT NULL DEFAULT 0,
    credits_returned int         NOT NULL DEFAULT 0,
    refunded         boolean     NOT NULL DEFAULT false,
    created_by       uuid,
    created_at       timestamptz NOT NULL,
    cancelled_by     uuid,
    cancelled_at     timestamptz,
    CHECK (end_at > start_at),
    -- BK-002: no two non-cancelled bookings of one resource overlap. Half-open ranges, so 10:00-11:00 and
    -- 11:00-12:00 do not overlap. Enforced by the database, so it holds under concurrent requests.
    CONSTRAINT booking_no_overlap EXCLUDE USING gist (
        resource_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&
    ) WHERE (status <> 'CANCELLED')
);
CREATE INDEX booking_member ON booking (member_id, start_at);
CREATE INDEX booking_member_charge ON booking (member_id) WHERE charge_minor > 0;
SELECT kawan_enable_tenant_rls('booking');

-- Check-ins (CI-001..003). One per member, location and local date (location zone); a second scan returns it.
-- Deleted after 24 months by the retention job (MB-006).
CREATE TABLE checkin (
    id           uuid PRIMARY KEY,
    tenant_id    uuid        NOT NULL REFERENCES tenant (id),
    location_id  uuid        NOT NULL REFERENCES location (id),
    member_id    uuid        NOT NULL REFERENCES member (id),
    checkin_date date        NOT NULL,
    checked_in_at timestamptz NOT NULL,
    CONSTRAINT checkin_member_location_day_key UNIQUE (member_id, location_id, checkin_date)
);
CREATE INDEX checkin_location_day ON checkin (location_id, checkin_date);
CREATE INDEX checkin_time ON checkin (tenant_id, checked_in_at);
SELECT kawan_enable_tenant_rls('checkin');
