package enrollment;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.AccessDeniedException;

// Let a signed-in account access its own student record
@RestController
@RequestMapping("/api/v1/me")
class MyStudentController {
    private final StudentService students;


    // Use the student service to read and create account-linked records
    MyStudentController(StudentService students) {
        this.students = students;
    }


    // Find the student using the account ID in the verified token
    @GetMapping
    StudentResponse read(@AuthenticationPrincipal Jwt jwt) {
        return students.forIdentity(jwt.getSubject());
    }


    // Only create a student record after the account email is verified
    @PostMapping
    StudentResponse provision(@AuthenticationPrincipal Jwt jwt) {
        if (!Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified")))
            throw new AccessDeniedException("Verify your account email first.");
        return students.provisionIdentity(
                jwt.getSubject(), jwt.getClaimAsString("name"), jwt.getClaimAsString("email"));
    }
}
