package enrollment;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.JMSException;
import jakarta.jms.TextMessage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jms.JmsException;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "uaccess.messaging.enabled", havingValue = "true")
class EnrollmentMessaging {
    private static final String QUEUE = "uaccess.enrollment.created";
    private static final String TRACE_PARENT = "traceparent";
    private static final Logger LOG = LoggerFactory.getLogger(EnrollmentMessaging.class);
    private static final W3CTraceContextPropagator PROPAGATOR = W3CTraceContextPropagator.getInstance();
    private static final TextMapGetter<String> TRACE_HEADER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(String value) {
            return List.of(TRACE_PARENT);
        }

        @Override
        public String get(String value, String key) {
            return TRACE_PARENT.equals(key) ? value : null;
        }
    };

    private final EnrollmentEvents events;
    private final TransactionTemplate transactions;
    private final JmsTemplate jms;
    private final ObjectMapper json;
    private final Tracer tracer;

    EnrollmentMessaging(EnrollmentEvents events, TransactionTemplate transactions,
                        ConnectionFactory connectionFactory, ObjectMapper json, OpenTelemetry telemetry) {
        this.events = events;
        this.transactions = transactions;
        // The outbox producer sets traceparent explicitly from the original HTTP trace.
        this.jms = new JmsTemplate(connectionFactory);
        this.json = json;
        this.tracer = telemetry.getTracer("uaccess.enrollment.jms");
    }

    @Scheduled(fixedDelayString = "${uaccess.messaging.poll-interval:1000}")
    void publishPending() {
        try {
            // Use one transaction per message so a broker failure releases the row for a later retry.
            for (int published = 0; published < 50; published++) {
                if (!Boolean.TRUE.equals(transactions.execute(transaction ->
                        events.lockNext().map(this::publish).orElse(false)))) {
                    return;
                }
            }
        } catch (JmsException ex) {
            LOG.warn("Enrollment events remain queued in PostgreSQL. JMS send failed ({})",
                    ex.getClass().getSimpleName());
        }
    }

    private boolean publish(EnrollmentEvents.Pending pending) {
        var event = pending.event();
        var span = tracer.spanBuilder("uaccess.enrollment.created send")
                .setSpanKind(SpanKind.PRODUCER)
                .setParent(PROPAGATOR.extract(Context.root(), pending.traceparent(), TRACE_HEADER))
                .setAttribute("messaging.system", "activemq")
                .setAttribute("messaging.destination.name", QUEUE)
                .setAttribute("enrollment.id", event.enrollmentId().toString())
                .startSpan();
        try (var scope = span.makeCurrent()) {
            var headers = new HashMap<String, String>();
            PROPAGATOR.inject(Context.current(), headers, Map::put);
            jms.send(QUEUE, session -> {
                var message = session.createTextMessage(json.writeValueAsString(event));
                message.setJMSType("EnrollmentCreated");
                if (headers.containsKey(TRACE_PARENT)) {
                    message.setStringProperty(TRACE_PARENT, headers.get(TRACE_PARENT));
                }
                return message;
            });
            events.markPublished(event.eventId());
            return true;
        } catch (RuntimeException ex) {
            span.setStatus(StatusCode.ERROR);
            span.recordException(ex);
            throw ex;
        } finally {
            span.end();
        }
    }

    @JmsListener(destination = QUEUE)
    void consume(TextMessage message) throws JMSException {
        var event = json.readValue(message.getText(), EnrollmentEvents.Created.class);
        var parent = PROPAGATOR.extract(Context.root(), message.getStringProperty(TRACE_PARENT), TRACE_HEADER);
        var span = tracer.spanBuilder("uaccess.enrollment.created process")
                .setParent(parent)
                .setSpanKind(SpanKind.CONSUMER)
                .setAttribute("messaging.system", "activemq")
                .setAttribute("messaging.destination.name", QUEUE)
                .setAttribute("enrollment.id", event.enrollmentId().toString())
                .startSpan();
        try (var scope = span.makeCurrent()) {
            String traceId = span.getSpanContext().isValid() ? span.getSpanContext().getTraceId() : null;
            if (events.recordReceipt(event, traceId)) {
                LOG.info("Consumed EnrollmentCreated event {} for enrollment {}", event.eventId(), event.enrollmentId());
            }
        } catch (RuntimeException ex) {
            span.setStatus(StatusCode.ERROR);
            span.recordException(ex);
            throw ex;
        } finally {
            span.end();
        }
    }
}
