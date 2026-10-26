package portal;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor;
import java.time.Instant;

// Test pages and permissions with fake API responses instead of running containers
@SpringBootTest(properties = "uaccess.client-secret=test-only-secret")
@AutoConfigureMockMvc
class PortalTest {
    @Autowired MockMvc mvc;
    @MockitoBean PortalApi api;
    private final UUID studentId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID courseId = UUID.fromString("22222222-2222-2222-2222-222222222222");


    // Pretend to be a signed-in student without contacting Keycloak
    private OidcLoginRequestPostProcessor student() {
        return oidcLogin()
                .idToken(t -> t.subject("student-one").claim("name", "Test Student"))
                .authorities(new SimpleGrantedAuthority("ROLE_STUDENT"));
    }


    // Pretend to be a signed-in administrator for page tests
    private OidcLoginRequestPostProcessor admin() {
        return oidcLogin()
                .idToken(t -> t.claim("name", "Project Admin"))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }


    @Test
    void publicPagesIdentifyProjectAndHaveNoBackendDependency() throws Exception {
        for (String route : List.of("/", "/login", "/forgot-password"))
            mvc.perform(get(route))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("INDEPENDENT COURSE PROJECT")));
        verifyNoInteractions(api);
    }


    @Test
    void unauthenticatedAndStudentCannotEnterAdministration() throws Exception {
        mvc.perform(get("/admin/courses")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/admin/courses").with(student())).andExpect(status().isForbidden());
        verifyNoInteractions(api);
    }


    @Test
    void csrfIsRequiredForChanges() throws Exception {
        mvc.perform(post("/enrollments/add").with(student()).param("courseId", courseId.toString()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(api);
    }


    @Test
    void studentCannotSelectAnotherStudentByForgingForm() throws Exception {
        when(api.me())
                .thenReturn(
                        new PortalApi.Student(
                                studentId, "S001", "Test Student", "student@example.test"));
        mvc.perform(
                        post("/enrollments/add")
                                .with(student())
                                .with(csrf())
                                .param("courseId", courseId.toString())
                                .param("studentId", UUID.randomUUID().toString()))
                .andExpect(redirectedUrl("/enrollments"));
        verify(api).enroll(studentId, courseId);
    }


    @Test
    void studentPagesAndEnrollmentDatesRender() throws Exception {
        when(api.me())
                .thenReturn(
                        new PortalApi.Student(
                                studentId, "S001", "Test Student", "student@example.test"));
        when(api.enrollments(studentId, 0))
                .thenReturn(
                        new PortalApi.Page<>(
                                List.of(
                                        new PortalApi.EnrollmentRow(
                                                UUID.randomUUID(),
                                                courseId,
                                                "SFWE510",
                                                "Microservices",
                                                3,
                                                "Active course",
                                                Instant.now())),
                                0,
                                20,
                                1,
                                1));
        when(api.courses(true, "", 0))
                .thenReturn(
                        new PortalApi.Page<>(
                                List.of(
                                        new PortalApi.Course(
                                                courseId,
                                                "SFWE510",
                                                "Microservices",
                                                "Course description",
                                                3,
                                                true)),
                                0,
                                20,
                                1,
                                1));
        for (String route : List.of("/center", "/personal", "/courses", "/enrollments"))
            mvc.perform(get(route).with(student()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("INDEPENDENT COURSE PROJECT")));
    }


    @Test
    void administratorPagesAndFormsRender() throws Exception {
        var student =
                new PortalApi.Student(studentId, "S001", "Test Student", "student@example.test");
        var course =
                new PortalApi.Course(courseId, "SFWE510", "Microservices", "Description", 3, true);
        when(api.courses(true, "", 0))
                .thenReturn(new PortalApi.Page<>(List.of(course), 0, 20, 1, 1));
        when(api.students(0)).thenReturn(new PortalApi.Page<>(List.of(student), 0, 20, 1, 1));
        when(api.student(studentId)).thenReturn(student);
        when(api.course(courseId)).thenReturn(course);
        for (String route :
                List.of(
                        "/admin/courses",
                        "/admin/students",
                        "/admin/courses/new",
                        "/admin/students/new",
                        "/admin/courses/" + courseId + "/edit",
                        "/admin/students/" + studentId + "/edit",
                        "/courses?studentId=" + studentId))
            mvc.perform(get(route).with(admin())).andExpect(status().isOk());
    }


    @Test
    void invalidCourseFormPreservesInputWithoutWriting() throws Exception {
        mvc.perform(
                        post("/admin/courses/new")
                                .with(admin())
                                .with(csrf())
                                .param("courseCode", "TEST")
                                .param("title", "Bad credits")
                                .param("credits", "7")
                                .param("description", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Bad credits")));
        verifyNoInteractions(api);
    }


    @Test
    void registrationKeepsSpringOauthStateAndUsesRegistrationEndpoint() throws Exception {
        mvc.perform(get("/oauth2/authorization/keycloak").param("screen", "register"))
                .andExpect(status().is3xxRedirection())
                .andExpect(
                        header().string(
                                        "Location",
                                        allOf(
                                                org.hamcrest.Matchers.startsWith(
                                                        "http://localhost:8090/realms/uaccess/protocol/openid-connect/registrations?"),
                                                containsString("state="))));
    }
}
