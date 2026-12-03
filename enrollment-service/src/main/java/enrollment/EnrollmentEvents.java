package enrollment;

import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class EnrollmentEvents {
    record Created(UUID eventId, UUID enrollmentId, UUID courseId, Instant occurredAt) {}

    record Pending(Created event, String traceparent) {}

    record Receipt(UUID eventId, UUID enrollmentId, UUID courseId,
                   Instant occurredAt, Instant consumedAt, String traceId) {}

    private final JdbcTemplate jdbc;

    EnrollmentEvents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void record(Enrollment enrollment) {
        var headers = new HashMap<String, String>();
        W3CTraceContextPropagator.getInstance().inject(Context.current(), headers, Map::put);
        jdbc.update("""
                INSERT INTO enrollment_outbox (event_id, enrollment_id, course_id, occurred_at, traceparent)
                VALUES (?, ?, ?, ?, ?)
                """, UUID.randomUUID(), enrollment.getId(), enrollment.getCourseId(),
                enrollment.getEnrolledAt().atOffset(ZoneOffset.UTC), headers.get("traceparent"));
    }

    Optional<Pending> lockNext() {
        return jdbc.query("""
                SELECT event_id, enrollment_id, course_id, occurred_at, traceparent
                FROM enrollment_outbox
                WHERE published_at IS NULL
                ORDER BY occurred_at, event_id
                LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (row, index) -> new Pending(new Created(
                    row.getObject("event_id", UUID.class), row.getObject("enrollment_id", UUID.class),
                    row.getObject("course_id", UUID.class), row.getObject("occurred_at", OffsetDateTime.class).toInstant()),
                    row.getString("traceparent"))).stream().findFirst();
    }

    void markPublished(UUID eventId) {
        jdbc.update("UPDATE enrollment_outbox SET published_at = now() WHERE event_id = ?", eventId);
    }

    boolean recordReceipt(Created event, String traceId) {
        return jdbc.update("""
                INSERT INTO enrollment_event_audit (event_id, enrollment_id, course_id, occurred_at, trace_id)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (event_id) DO NOTHING
                """, event.eventId(), event.enrollmentId(), event.courseId(),
                event.occurredAt().atOffset(ZoneOffset.UTC), traceId) == 1;
    }

    Optional<Receipt> receipt(UUID enrollmentId) {
        return jdbc.query("""
                SELECT event_id, enrollment_id, course_id, occurred_at, consumed_at, trace_id
                FROM enrollment_event_audit WHERE enrollment_id = ?
                """, (row, index) -> new Receipt(
                    row.getObject("event_id", UUID.class), row.getObject("enrollment_id", UUID.class),
                    row.getObject("course_id", UUID.class), row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                    row.getObject("consumed_at", OffsetDateTime.class).toInstant(), row.getString("trace_id")),
                enrollmentId).stream().findFirst();
    }
}
