package enrollment;

import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// The API security policy restricts this receipt to administrators.
@RestController
@RequestMapping("/api/v1/enrollment-events")
class EnrollmentEventController {
    private final EnrollmentEvents events;

    EnrollmentEventController(EnrollmentEvents events) {
        this.events = events;
    }

    @GetMapping("/{enrollmentId}")
    EnrollmentEvents.Receipt receipt(@PathVariable UUID enrollmentId) {
        return events.receipt(enrollmentId)
                .orElseThrow(() -> new ApiException(404, "ENROLLMENT_EVENT_NOT_FOUND"));
    }
}
