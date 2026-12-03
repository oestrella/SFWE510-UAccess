CREATE TABLE enrollment_outbox (
    event_id uuid PRIMARY KEY,
    enrollment_id uuid NOT NULL UNIQUE,
    course_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL,
    traceparent text,
    published_at timestamptz
);

CREATE INDEX ix_enrollment_outbox_pending ON enrollment_outbox (occurred_at, event_id)
    WHERE published_at IS NULL;

CREATE TABLE enrollment_event_audit (
    event_id uuid PRIMARY KEY,
    enrollment_id uuid NOT NULL UNIQUE,
    course_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL,
    consumed_at timestamptz NOT NULL DEFAULT now(),
    trace_id varchar(32)
);
