package enrollment;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

// Keep student ownership checks in one shared place
@Component("studentAccess")
class StudentAccess {
    private final StudentRepository students;


    // Use this service's database to check student ownership
    StudentAccess(StudentRepository students) {
        this.students = students;
    }


    // Allow access only when this student belongs to the token's account
    public boolean owns(Authentication authentication, UUID id) {
        return authentication instanceof JwtAuthenticationToken token
                && students.existsByIdAndIdentitySubject(id, token.getToken().getSubject());
    }
}
