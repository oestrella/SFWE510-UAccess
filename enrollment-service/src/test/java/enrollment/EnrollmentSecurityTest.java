package enrollment;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Check that students can only access their own enrollments
@WebMvcTest(EnrollmentController.class)
@Import({ApiSecurity.class, StudentAccess.class})
class EnrollmentSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean EnrollmentService enrollments;
    @MockitoBean StudentRepository students;
    @MockitoBean JwtDecoder decoder;


    @Test
    void studentCannotReadOrDropSomeoneElsesEnrollment() throws Exception {
        UUID other = UUID.randomUUID();
        var token =
                jwt().jwt(j -> j.subject("student-one"))
                        .authorities(new SimpleGrantedAuthority("ROLE_STUDENT"));
        mvc.perform(get("/api/v1/students/" + other + "/enrollments").with(token))
                .andExpect(status().isForbidden());
        mvc.perform(
                        delete("/api/v1/students/" + other + "/enrollments/" + UUID.randomUUID())
                                .with(token))
                .andExpect(status().isForbidden());
        verifyNoInteractions(enrollments);
    }


    @Test
    void studentCanReadOwnEnrollments() throws Exception {
        UUID owner = UUID.randomUUID();
        when(students.existsByIdAndIdentitySubject(owner, "student-one")).thenReturn(true);
        when(enrollments.list(owner, 0, 20)).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));
        mvc.perform(
                        get("/api/v1/students/" + owner + "/enrollments")
                                .with(
                                        jwt().jwt(j -> j.subject("student-one"))
                                                .authorities(
                                                        new SimpleGrantedAuthority(
                                                                "ROLE_STUDENT"))))
                .andExpect(status().isOk());
    }


    @Test
    void studentCannotListAllStudentRecords() throws Exception {
        mvc.perform(
                        get("/api/v1/students")
                                .with(
                                        jwt().authorities(
                                                        new SimpleGrantedAuthority(
                                                                "ROLE_STUDENT"))))
                .andExpect(status().isForbidden());
    }


    @Test
    void administratorCanReadAnyEnrollment() throws Exception {
        UUID owner = UUID.randomUUID();
        when(enrollments.list(owner, 0, 20)).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));
        mvc.perform(
                        get("/api/v1/students/" + owner + "/enrollments")
                                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk());
        verifyNoInteractions(students);
    }
}
