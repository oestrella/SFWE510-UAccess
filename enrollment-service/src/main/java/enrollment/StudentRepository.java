package enrollment;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

// Look up students in the Enrollment service's own database
interface StudentRepository extends JpaRepository<Student, UUID> {
    boolean existsByStudentNumberOrEmail(String studentNumber, String email);


    // Find the student linked to this account
    Optional<Student> findByIdentitySubject(String subject);


    // Check both the student ID and account ID before allowing access
    boolean existsByIdAndIdentitySubject(UUID id, String subject);
}
