package portal;

import java.util.*;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

// Keep calls to the two business services in one place
@Component
class PortalApi {
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Course(
            UUID id,
            String courseCode,
            String title,
            String description,
            Integer credits,
            Boolean active) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Student(UUID id, String studentNumber, String name, String email) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Enrollment(UUID id, UUID studentId, UUID courseId, Instant enrolledAt) {}

    record Page<T>(List<T> content, int page, int size, long totalElements, int totalPages) {}

    record EnrollmentRow(
            UUID id,
            UUID courseId,
            String code,
            String title,
            Integer credits,
            String status,
            Instant enrolledAt) {}

    private final RestClient course;
    private final RestClient enrollment;


    // Set short wait limits and attach the signed-in user's access token
    PortalApi(
            OAuth2AuthorizedClientManager manager,
            RestClient.Builder restClientBuilder,
            @Value("${uaccess.course-url}") String courseUrl,
            @Value("${uaccess.enrollment-url}") String enrollmentUrl) {
        var factory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        var builder =
                restClientBuilder
                        .requestFactory(factory)
                        .requestInterceptor(
                                (request, body, execution) -> {
                                    var authentication =
                                            SecurityContextHolder.getContext().getAuthentication();
                                    // Spring refreshes the access token here when needed
                                    var client =
                                            manager.authorize(
                                                    OAuth2AuthorizeRequest.withClientRegistrationId(
                                                                    "keycloak")
                                                            .principal(authentication)
                                                            .build());
                                    if (client == null)
                                        throw new PortalFailure(
                                                401, "Please sign in again to continue.");
                                    request.getHeaders()
                                            .setBearerAuth(client.getAccessToken().getTokenValue());
                                    return execution.execute(request, body);
                                });
        course = builder.clone().baseUrl(courseUrl).build();
        enrollment = builder.clone().baseUrl(enrollmentUrl).build();
    }


    // Ask the Course service for one page of matching courses
    Page<Course> courses(boolean active, String search, int page) {
        return call(
                () ->
                        course.get()
                                .uri(
                                        u ->
                                                u.path("/api/v1/courses")
                                                        .queryParam("active", active)
                                                        .queryParam(
                                                                "search",
                                                                search == null ? "" : search)
                                                        .queryParam("page", page)
                                                        .build())
                                .retrieve()
                                .body(new ParameterizedTypeReference<Page<Course>>() {}));
    }


    // Read one course by its ID
    Course course(UUID id) {
        return call(
                () -> course.get().uri("/api/v1/courses/{id}", id).retrieve().body(Course.class));
    }


    // Create a course when there is no ID, or update the existing course
    void saveCourse(UUID id, Object form) {
        call(
                () ->
                        (id == null
                                        ? course.post().uri("/api/v1/courses")
                                        : course.put().uri("/api/v1/courses/{id}", id))
                                .body(form)
                                .retrieve()
                                .toBodilessEntity());
    }


    // Change whether the course is available for new enrollments
    void status(UUID id, boolean active) {
        call(
                () ->
                        course.patch()
                                .uri("/api/v1/courses/{id}/status", id)
                                .body(Map.of("active", active))
                                .retrieve()
                                .toBodilessEntity());
    }


    // Ask the Enrollment service for one page of students
    Page<Student> students(int page) {
        return call(
                () ->
                        enrollment
                                .get()
                                .uri("/api/v1/students?page={page}", page)
                                .retrieve()
                                .body(new ParameterizedTypeReference<Page<Student>>() {}));
    }


    // Read one student for an administrator
    Student student(UUID id) {
        return call(
                () ->
                        enrollment
                                .get()
                                .uri("/api/v1/students/{id}", id)
                                .retrieve()
                                .body(Student.class));
    }


    // Create the account's student record on first use, or return its existing record
    Student me() {
        return call(
                () ->
                        enrollment
                                .post()
                                .uri("/api/v1/me")
                                .body(Map.of())
                                .retrieve()
                                .body(Student.class));
    }


    // Create or update a student through the Enrollment service
    void saveStudent(UUID id, Object form) {
        call(
                () ->
                        (id == null
                                        ? enrollment.post().uri("/api/v1/students")
                                        : enrollment.put().uri("/api/v1/students/{id}", id))
                                .body(form)
                                .retrieve()
                                .toBodilessEntity());
    }


    // Add course names to enrollment rows so the page can display them
    Page<EnrollmentRow> enrollments(UUID studentId, int page) {
        Page<Enrollment> data =
                call(
                        () ->
                                enrollment
                                        .get()
                                        .uri(
                                                "/api/v1/students/{id}/enrollments?page={page}",
                                                studentId,
                                                page)
                                        .retrieve()
                                        .body(
                                                new ParameterizedTypeReference<
                                                        Page<Enrollment>>() {}));
        var courseUnavailable = new AtomicBoolean(false);
        var rows =
                data.content().stream()
                        .map(
                                item -> {
                                    try {
                                        if (courseUnavailable.get())
                                            throw new PortalFailure(
                                                    503, "Course details unavailable.");
                                        Course c = course(item.courseId());
                                        return new EnrollmentRow(
                                                item.id(),
                                                c.id(),
                                                c.courseCode(),
                                                c.title(),
                                                c.credits(),
                                                Boolean.TRUE.equals(c.active())
                                                        ? "Active course"
                                                        : "Archived course",
                                                item.enrolledAt());
                                    } catch (PortalFailure ex) {
                                        // Keep showing enrollments even when course details cannot
                                        // be loaded
                                        if (ex.status == 401 || ex.status == 403)
                                            throw ex;
                                        // Stop trying the Course service again for the rest of this
                                        // page
                                        if (ex.status >= 500) courseUnavailable.set(true);
                                        return new EnrollmentRow(
                                                item.id(),
                                                item.courseId(),
                                                "Unavailable",
                                                "Course details temporarily unavailable",
                                                null,
                                                "Enrollment retained",
                                                item.enrolledAt());
                                    }
                                })
                        .toList();
        return new Page<>(rows, data.page(), data.size(), data.totalElements(), data.totalPages());
    }


    // Ask the Enrollment service to add a class for this student
    void enroll(UUID student, UUID courseId) {
        call(
                () ->
                        enrollment
                                .post()
                                .uri("/api/v1/students/{id}/enrollments", student)
                                .body(Map.of("courseId", courseId))
                                .retrieve()
                                .toBodilessEntity());
    }


    // Ask the Enrollment service to remove this enrollment
    void drop(UUID student, UUID enrollmentId) {
        call(
                () ->
                        enrollment
                                .delete()
                                .uri(
                                        "/api/v1/students/{id}/enrollments/{enrollment}",
                                        student,
                                        enrollmentId)
                                .retrieve()
                                .toBodilessEntity());
    }


    // Turn API errors into messages the page can show safely
    private <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (RestClientResponseException ex) {
            String message =
                    switch (ex.getStatusCode().value()) {
                        case 400 -> "Please check the values you entered.";
                        case 401 ->
                                "Your session needs to be renewed. Please sign out and sign in"
                                        + " again.";
                        case 403 -> "You do not have permission to perform this action.";
                        case 404 -> "This record could not be found.";
                        case 409 ->
                                "This request conflicts with an existing record. Please check for"
                                        + " duplicates.";
                        default -> "The service is temporarily unavailable. Please try again.";
                    };
            // Show useful request errors, but keep server failure details off the page
            try {
                ProblemDetail problem = ex.getResponseBodyAs(ProblemDetail.class);
                if (problem != null
                        && ex.getStatusCode().value() < 500
                        && problem.getDetail() != null) message = problem.getDetail();
            } catch (RuntimeException ignored) {
            }
            throw new PortalFailure(ex.getStatusCode().value(), message);
        } catch (ResourceAccessException ex) {
            throw new PortalFailure(
                    503, "The service is temporarily unavailable. Please try again.");
        }
    }
}
