package enrollment;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;

// Student operations stay local, so they can still work when the Course service is unavailable
@Service
@Transactional(readOnly = true)
class StudentService {
    private final StudentRepository repository;


    StudentService(StudentRepository repository) {
        this.repository = repository;
    }


    Student get(UUID id) {
        return repository
                .findById(id)
                .orElseThrow(() -> new ApiException(404, "STUDENT_NOT_FOUND"));
    }


    @Transactional
    StudentResponse create(StudentRequest request) {
        if (repository.existsByStudentNumberOrEmail(
                request.studentNumber().trim().toUpperCase(Locale.ROOT), request.email()))
            throw new ApiException(409, "STUDENT_EXISTS");

        return StudentResponse.from(repository.saveAndFlush(new Student(request)));
    }


    @Transactional
    StudentResponse update(UUID id, StudentRequest request) {
        Student student = get(id);
        student.update(request);
        return StudentResponse.from(repository.saveAndFlush(student));
    }


    StudentResponse read(UUID id) {
        return StudentResponse.from(get(id));
    }


    // Read the student linked to this signed-in account
    StudentResponse forIdentity(String subject) {
        requireSubject(subject);
        return StudentResponse.from(
                repository
                        .findByIdentitySubject(subject)
                        .orElseThrow(() -> new ApiException(404, "STUDENT_NOT_FOUND")));
    }


    // Create a linked student once; later calls return the same student
    @Transactional
    StudentResponse provisionIdentity(String subject, String name, String email) {
        requireSubject(subject);
        return repository
                .findByIdentitySubject(subject)
                .map(StudentResponse::from)
                .orElseGet(
                        () -> {
                            if (email == null || email.isBlank() || email.length() > 254)
                                throw new ApiException(400, "INVALID_INPUT");
                            // Use the account ID for ownership. A matching email alone is not
                            // proof.
                            // Build the same project student number each time for this account
                            String number =
                                    "S"
                                            + UUID.nameUUIDFromBytes(
                                                            subject.getBytes(
                                                                    StandardCharsets.UTF_8))
                                                    .toString()
                                                    .replace("-", "")
                                                    .substring(0, 20)
                                                    .toUpperCase(Locale.ROOT);
                            String displayName = name == null || name.isBlank() ? email : name;
                            if (displayName.length() > 160)
                                displayName = displayName.substring(0, 160);
                            var student =
                                    new Student(new StudentRequest(number, displayName, email));
                            student.linkIdentity(subject);
                            return StudentResponse.from(repository.saveAndFlush(student));
                        });
    }


    // A missing account ID must never match an older, unlinked student
    private static void requireSubject(String subject) {
        if (subject == null || subject.isBlank())
            throw new ApiException(400, "INVALID_INPUT");
    }


    PageResponse<StudentResponse> list(int page, int size) {
        return PageResponse.from(
                repository
                        .findAll(PageResponse.pageable(page, size, "studentNumber"))
                        .map(StudentResponse::from));
    }
}
