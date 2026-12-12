CREATE TABLE invoices (
    id          UUID PRIMARY KEY,
    member_id   UUID NOT NULL REFERENCES members(id),
    issued_at   TIMESTAMPTZ NOT NULL,
    amount      DOUBLE PRECISION NOT NULL,
    currency    CHAR(3) NOT NULL,
    status      VARCHAR(20) NOT NULL
);
