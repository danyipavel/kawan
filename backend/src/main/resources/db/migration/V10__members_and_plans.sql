-- Members (REQ-MB-001..006), plans and memberships (REQ-PL-001..005), credit reservations, imports.
-- Every table is tenant-owned: tenant_id NOT NULL, row-level security enabled and forced via
-- kawan_enable_tenant_rls (V1). Grants come from the default privileges of V1.

-- Members. Personal fields are NULL after erasure (MB-005); the row stays as the anonymous reference of bookings
-- and check-ins.
CREATE TABLE member (
    id              uuid PRIMARY KEY,
    tenant_id       uuid        NOT NULL REFERENCES tenant (id),
    member_number   int         NOT NULL,
    full_name       text,
    email           text,                     -- lower case
    phone           text,
    company         text,
    external_id     text,
    adult_confirmed boolean     NOT NULL,
    status          text        NOT NULL CHECK (status IN ('ACTIVE', 'INACTIVE', 'ERASED')),
    restricted      boolean     NOT NULL DEFAULT false,
    deactivated_on  date,
    erased_at       timestamptz,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    CONSTRAINT member_tenant_number_key UNIQUE (tenant_id, member_number)
);
CREATE UNIQUE INDEX member_tenant_email ON member (tenant_id, email) WHERE email IS NOT NULL;
CREATE UNIQUE INDEX member_tenant_external_id ON member (tenant_id, external_id) WHERE external_id IS NOT NULL;
CREATE INDEX member_tenant_status ON member (tenant_id, status);
SELECT kawan_enable_tenant_rls('member');

-- Next member number per tenant (MB-001: next integer, starting at 1).
CREATE TABLE member_counter (
    tenant_id   uuid PRIMARY KEY REFERENCES tenant (id),
    last_number int NOT NULL
);
SELECT kawan_enable_tenant_rls('member_counter');

-- Rights requests (MB-005): request and completion dates.
CREATE TABLE member_rights_request (
    id           uuid PRIMARY KEY,
    tenant_id    uuid        NOT NULL REFERENCES tenant (id),
    member_id    uuid        NOT NULL REFERENCES member (id),
    kind         text        NOT NULL CHECK (kind IN ('RECTIFICATION', 'EXPORT', 'ERASURE')),
    outcome      text        NOT NULL CHECK (outcome IN ('COMPLETED', 'BLOCKED')),
    requested_by uuid,
    requested_at timestamptz NOT NULL,
    completed_at timestamptz
);
CREATE INDEX member_rights_request_member ON member_rights_request (member_id);
SELECT kawan_enable_tenant_rls('member_rights_request');

-- Plans (PL-001). Credits in hundredths of a credit, money in minor units.
CREATE TABLE plan (
    id                   uuid PRIMARY KEY,
    tenant_id            uuid        NOT NULL REFERENCES tenant (id),
    name                 text        NOT NULL,
    price_minor          bigint      NOT NULL CHECK (price_minor BETWEEN 0 AND 1000000000),
    currency             text        NOT NULL,
    period               text        NOT NULL CHECK (period IN ('MONTH', 'WEEK', 'DAY')),
    credits_per_period   int         NOT NULL CHECK (credits_per_period BETWEEN 0 AND 100000),
    access_type          text        NOT NULL CHECK (access_type IN ('FLEX_DESK', 'FIXED_DESK', 'PRIVATE_OFFICE', 'DAY_PASS')),
    minimum_term_periods int         NOT NULL DEFAULT 0,
    notice_days          int         NOT NULL DEFAULT 0,
    created_at           timestamptz NOT NULL,
    updated_at           timestamptz NOT NULL,
    CHECK (access_type <> 'DAY_PASS' OR period = 'DAY')
);
CREATE INDEX plan_tenant ON plan (tenant_id);
SELECT kawan_enable_tenant_rls('plan');

-- Memberships and day passes (PL-002..005). Period, access type, currency and contract terms are copied from the
-- plan at assignment. price_minor / credits_per_period are the terms of the period starting terms_period_start;
-- later periods use the plan's then current values (renewal, PL-001/PL-003). end_date is inclusive; a day pass
-- has end_date = start_date. status is maintained by the membership job (reads derive it from the dates).
CREATE TABLE membership (
    id                   uuid PRIMARY KEY,
    tenant_id            uuid        NOT NULL REFERENCES tenant (id),
    member_id            uuid        NOT NULL REFERENCES member (id),
    plan_id              uuid        NOT NULL REFERENCES plan (id),
    access_type          text        NOT NULL,
    period               text        NOT NULL,
    currency             text        NOT NULL,
    minimum_term_periods int         NOT NULL,
    notice_days          int         NOT NULL,
    start_date           date        NOT NULL,
    end_date             date,
    status               text        NOT NULL CHECK (status IN ('SCHEDULED', 'ACTIVE', 'ENDED')),
    terms_period_start   date        NOT NULL,
    price_minor          bigint      NOT NULL,
    credits_per_period   int         NOT NULL,
    cancelled_at         timestamptz,
    created_at           timestamptz NOT NULL,
    updated_at           timestamptz NOT NULL
);
CREATE INDEX membership_member ON membership (member_id);
CREATE INDEX membership_tenant_status ON membership (tenant_id, status);
SELECT kawan_enable_tenant_rls('membership');

-- Credits reserved by bookings, per membership period (13.3: future periods and refunds to the booking's period).
CREATE TABLE credit_reservation (
    id            uuid PRIMARY KEY,
    tenant_id     uuid        NOT NULL REFERENCES tenant (id),
    membership_id uuid        NOT NULL REFERENCES membership (id),
    period_start  date        NOT NULL,
    booking_id    uuid        NOT NULL,
    amount        int         NOT NULL CHECK (amount >= 0),
    created_at    timestamptz NOT NULL,
    CONSTRAINT credit_reservation_booking_key UNIQUE (booking_id)
);
CREATE INDEX credit_reservation_period ON credit_reservation (membership_id, period_start);
SELECT kawan_enable_tenant_rls('credit_reservation');

-- Import dry runs (MB-004). The uploaded file is kept encrypted only until it is applied or the dry run expires.
CREATE TABLE member_import (
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL REFERENCES tenant (id),
    created_by uuid        NOT NULL,
    format     text        NOT NULL,
    content    bytea,
    status     text        NOT NULL CHECK (status IN ('DRY_RUN', 'APPLIED', 'EXPIRED')),
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    applied_at timestamptz
);
CREATE INDEX member_import_expiry ON member_import (status, expires_at);
SELECT kawan_enable_tenant_rls('member_import');
