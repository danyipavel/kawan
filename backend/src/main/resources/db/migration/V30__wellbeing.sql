-- Wellbeing core (REQ-WB-001..013, REQ-PLT-008, wave1.md 13.1-13.3).
-- Every table is tenant-owned and protected by row-level security (kawan_enable_tenant_rls).
-- Message texts, replies and contact details are stored only as AES-256-GCM ciphertext (FieldCrypto); tracking codes
-- only as HMAC-SHA-256. No IP address, user agent, account ID or session is stored for a request.

-- Discreet channel state per location (REQ-PLT-008). No row means disabled.
CREATE TABLE wb_channel (
    location_id uuid PRIMARY KEY REFERENCES location (id) ON DELETE CASCADE,
    tenant_id   uuid        NOT NULL REFERENCES tenant (id),
    enabled     boolean     NOT NULL,
    changed_at  timestamptz NOT NULL
);
CREATE INDEX wb_channel_tenant ON wb_channel (tenant_id);
SELECT kawan_enable_tenant_rls('wb_channel');

-- Crisis lines (REQ-WB-009). Public data.
CREATE TABLE wb_crisis_line (
    id          uuid PRIMARY KEY,
    tenant_id   uuid        NOT NULL REFERENCES tenant (id),
    location_id uuid        NOT NULL REFERENCES location (id) ON DELETE CASCADE,
    name        text        NOT NULL,
    contact     text        NOT NULL,
    languages   text[]      NOT NULL,
    hours       text        NOT NULL,
    verified_on date        NOT NULL,
    active      boolean     NOT NULL,
    created_at  timestamptz NOT NULL,
    updated_at  timestamptz NOT NULL
);
CREATE INDEX wb_crisis_line_location ON wb_crisis_line (location_id);
SELECT kawan_enable_tenant_rls('wb_crisis_line');

-- Referral map (REQ-WB-010). Public data.
CREATE TABLE wb_referral (
    id              uuid PRIMARY KEY,
    tenant_id       uuid        NOT NULL REFERENCES tenant (id),
    location_id     uuid        NOT NULL REFERENCES location (id) ON DELETE CASCADE,
    name            text        NOT NULL,
    type            text        NOT NULL CHECK (type IN ('PSYCHOLOGIST', 'PSYCHIATRIST', 'COUNSELLOR', 'TELEHEALTH',
                                                         'SUPPORT_GROUP', 'HOSPITAL')),
    languages       text[]      NOT NULL,
    cost_range      text        NOT NULL,
    contact         text        NOT NULL,
    licence_type    text        NOT NULL,
    verified_on     date        NOT NULL,
    provider_agreed boolean     NOT NULL CHECK (provider_agreed),
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL
);
CREATE INDEX wb_referral_location ON wb_referral (location_id);
SELECT kawan_enable_tenant_rls('wb_referral');

-- One anonymous statistics row per request (REQ-WB-012, 13.3). It has no reference to the request: the request
-- points to it, so once the request is deleted (retention) the row cannot be linked to anything. Withdrawal deletes
-- it together with the request (withdrawn requests are not counted).
CREATE TABLE wb_statistic (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant (id),
    location_id      uuid NOT NULL REFERENCES location (id) ON DELETE CASCADE,
    month            text NOT NULL CHECK (month ~ '^[0-9]{4}-[0-9]{2}$'),  -- month of submission, location time zone
    seconds_to_claim int,                                                  -- NULL: not claimed
    hand_off_type    text CHECK (hand_off_type IN ('NONE', 'PEER_SUPPORT', 'PROFESSIONAL', 'TELEHEALTH',
                                                   'CRISIS_LINE', 'EMERGENCY'))
);
CREATE INDEX wb_statistic_location_month ON wb_statistic (location_id, month);
SELECT kawan_enable_tenant_rls('wb_statistic');

-- Discreet requests (REQ-WB-001..011).
CREATE TABLE wb_request (
    id                       uuid PRIMARY KEY,
    tenant_id                uuid        NOT NULL REFERENCES tenant (id),
    location_id              uuid        NOT NULL REFERENCES location (id) ON DELETE CASCADE,
    statistic_id             uuid REFERENCES wb_statistic (id) ON DELETE SET NULL,
    code_hash                text        NOT NULL,   -- HMAC-SHA-256 of the tracking code; the code itself is never stored
    language                 text        NOT NULL CHECK (language IN ('en', 'id', 'cs')),
    status                   text        NOT NULL CHECK (status IN ('OPEN', 'ESCALATED', 'IN_PROGRESS', 'CLOSED')),
    submitted_at             timestamptz NOT NULL,
    deadline                 timestamptz NOT NULL,
    escalated_at             timestamptz,
    next_reminder_at         timestamptz,            -- next escalation reminder while ESCALATED
    claimed_by               uuid,
    claimed_at               timestamptz,
    last_activity_at         timestamptz,            -- claim, reply, follow-up message or protocol step
    close_warning_for        timestamptz,            -- last_activity_at value for which the auto-close warning was sent
    closed_at                timestamptz,
    staff_replied            boolean     NOT NULL DEFAULT false,
    contact                  bytea,                  -- encrypted JSON {email, whatsapp}; only with consent
    consent_version          text,
    consent_at               timestamptz,
    follow_up_date           date,
    follow_up_reminded       boolean     NOT NULL DEFAULT false,
    CONSTRAINT wb_request_code_hash_key UNIQUE (code_hash),
    CHECK ((contact IS NULL) = (consent_version IS NULL))
);
CREATE INDEX wb_request_tenant_status ON wb_request (tenant_id, status);
CREATE INDEX wb_request_location ON wb_request (location_id);
SELECT kawan_enable_tenant_rls('wb_request');

-- Messages of a request: the submitter's first message and follow-ups, and staff replies. Body is ciphertext.
CREATE TABLE wb_message (
    id         uuid PRIMARY KEY,
    seq        bigint GENERATED ALWAYS AS IDENTITY,
    tenant_id  uuid        NOT NULL REFERENCES tenant (id),
    request_id uuid        NOT NULL REFERENCES wb_request (id) ON DELETE CASCADE,
    author     text        NOT NULL CHECK (author IN ('SUBMITTER', 'STAFF')),
    created_at timestamptz NOT NULL,
    body       bytea       NOT NULL
);
CREATE INDEX wb_message_request ON wb_message (request_id, seq);
SELECT kawan_enable_tenant_rls('wb_message');

-- Protocol steps (REQ-WB-008). No free text exists.
CREATE TABLE wb_step (
    id             uuid PRIMARY KEY,
    seq            bigint GENERATED ALWAYS AS IDENTITY,
    tenant_id      uuid        NOT NULL REFERENCES tenant (id),
    request_id     uuid        NOT NULL REFERENCES wb_request (id) ON DELETE CASCADE,
    step           text        NOT NULL CHECK (step IN ('NOTICE', 'CHECK_IN', 'LISTEN', 'HAND_OFF', 'STAY_OPEN')),
    hand_off_type  text CHECK (hand_off_type IN ('NONE', 'PEER_SUPPORT', 'PROFESSIONAL', 'TELEHEALTH', 'CRISIS_LINE',
                                                 'EMERGENCY')),
    follow_up_date date,
    recorded_by    uuid        NOT NULL,
    recorded_at    timestamptz NOT NULL
);
CREATE INDEX wb_step_request ON wb_step (request_id, seq);
SELECT kawan_enable_tenant_rls('wb_step');
