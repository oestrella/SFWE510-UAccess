package enrollment;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import tools.jackson.databind.ObjectMapper;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

// The API runs against PostgreSQL so persistence and identity conflicts use the real database
// behavior
@SpringBootTest(properties = {"spring.cloud.config.enabled=false", "spring.config.import="})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
// Use an administrator account for the existing API workflow tests
@WithMockUser(roles = "ADMIN")
class StudentApiIT {
    // These workflow tests use a fake decoder; separate security tests check real tokens
    @MockitoBean org.springframework.security.oauth2.jwt.JwtDecoder jwtDecoder;

    // Start a temporary PostgreSQL database instead of using the development database
    @Container static PostgreSQLContainer db = new PostgreSQLContainer("postgres:17.9-alpine");


    // Configure Spring with the temporary database's generated connection values
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", db::getJdbcUrl);
        r.add("spring.datasource.username", db::getUsername);
        r.add("spring.datasource.password", db::getPassword);
    }

    // Send controller requests with MockMvc and read JSON responses with ObjectMapper
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired StudentRepository students;
    @Autowired EnrollmentRepository enrollments;


    // Remove enrollments first because they refer to student records
    @org.junit.jupiter.api.BeforeEach
    void cleanDatabase() {
        enrollments.deleteAll();
        students.deleteAll();
    }


    // A shared email address must not let a second account take over a student
    @Test
    void verifiedIdentityIsProvisionedOnceAndCannotClaimAnExistingEmail() throws Exception {
        var first =
                org.springframework.security.test.web.servlet.request
                        .SecurityMockMvcRequestPostProcessors.jwt()
                        .jwt(
                                j ->
                                        j.subject("identity-one")
                                                .claim("name", "First Student")
                                                .claim("email", "identity@example.test")
                                                .claim("email_verified", true))
                        .authorities(
                                new org.springframework.security.core.authority
                                        .SimpleGrantedAuthority("ROLE_STUDENT"));
        String created =
                mvc.perform(post("/api/v1/me").with(first))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String id = mapper.readTree(created).get("id").asText();
        mvc.perform(post("/api/v1/me").with(first))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
        assertEquals(1, students.count());
        var second =
                org.springframework.security.test.web.servlet.request
                        .SecurityMockMvcRequestPostProcessors.jwt()
                        .jwt(
                                j ->
                                        j.subject("identity-two")
                                                .claim("name", "Other Student")
                                                .claim("email", "identity@example.test")
                                                .claim("email_verified", true))
                        .authorities(
                                new org.springframework.security.core.authority
                                        .SimpleGrantedAuthority("ROLE_STUDENT"));
        mvc.perform(post("/api/v1/me").with(second)).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/me").with(second)).andExpect(status().isNotFound());
        assertEquals(1, students.count());
    }


    // An account must verify its email before creating its student record
    @Test
    void unverifiedAccountCannotProvisionAStudent() throws Exception {
        mvc.perform(
                        post("/api/v1/me")
                                .with(
                                        org.springframework.security.test.web.servlet.request
                                                .SecurityMockMvcRequestPostProcessors.jwt()
                                                .jwt(
                                                        j ->
                                                                j.subject("unverified")
                                                                        .claim(
                                                                                "email",
                                                                                "unverified@example.test")
                                                                        .claim(
                                                                                "email_verified",
                                                                                false))
                                                .authorities(
                                                        new org.springframework.security.core
                                                                .authority.SimpleGrantedAuthority(
                                                                "ROLE_STUDENT"))))
                .andExpect(status().isForbidden());
        assertEquals(0, students.count());
    }


    @Test
    void persistsUpdatesAndEnforcesIdentityConstraints() throws Exception {

        // Use extra spaces and uppercase email text to check how the API cleans up input
        String body =
                "{\"studentNumber\":\" s001 \",\"name\":\"Demo\",\"email\":\"DEMO@example.invalid"
                        + " \"}";

        // Creating a Student should return 201 and a Location header; save its ID for later
        // requests
        String json =
                mvc.perform(post("/api/v1/students").contentType("application/json").content(body))
                        .andExpect(status().isCreated())
                        .andExpect(header().exists("Location"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        String id = mapper.readTree(json).get("id").asText();

        // The response's self link should point back to this Student's API address
        mvc.perform(get("/api/v1/students/" + id))
                .andExpect(jsonPath("$._links.self.href").value("/api/v1/students/" + id));

        // A missing Student returns 404 with a stable error code and the requested Spanish message
        mvc.perform(
                        get("/api/v1/students/" + java.util.UUID.randomUUID())
                                .header("Accept-Language", "es"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STUDENT_NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("No se encontro el estudiante."));

        // Unsupported languages, such as French, use the English error message
        mvc.perform(
                        get("/api/v1/students/" + java.util.UUID.randomUUID())
                                .header("Accept-Language", "fr"))
                .andExpect(jsonPath("$.detail").value("Student was not found."));

        // Reading the saved Student should show the trimmed, lowercase email
        mvc.perform(get("/api/v1/students/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("demo@example.invalid"));

        // Updating the existing Student should change its name and return 200
        mvc.perform(
                        put("/api/v1/students/" + id)
                                .contentType("application/json")
                                .content(body.replace("Demo", "Updated")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Updated"));

        // Reusing the Student number and email must return 409 (conflict)
        mvc.perform(post("/api/v1/students").contentType("application/json").content(body))
                .andExpect(status().isConflict());

        // A different Student number still conflicts if the email is already taken
        mvc.perform(
                        post("/api/v1/students")
                                .contentType("application/json")
                                .content(body.replace("s001", "s002")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STUDENT_EXISTS"));

        // An invalid email returns 400 and identifies the email field in the error response
        mvc.perform(
                        post("/api/v1/students")
                                .contentType("application/json")
                                .content(body.replace("DEMO@example.invalid ", "invalid")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.email").exists());

        // Rejected creations must leave only the original Student in the list
        mvc.perform(get("/api/v1/students")).andExpect(jsonPath("$.totalElements").value(1));

        // A badly formatted ID is a bad request (400), but updating a missing valid ID returns 404
        mvc.perform(get("/api/v1/students/not-a-uuid")).andExpect(status().isBadRequest());
        mvc.perform(
                        put("/api/v1/students/" + java.util.UUID.randomUUID())
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isNotFound());
    }
}
