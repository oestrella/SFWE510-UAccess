package course;

import java.util.UUID;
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

// Check which catalog actions each account role is allowed to use
@WebMvcTest(CourseController.class)
@Import(ApiSecurity.class)
class ApiSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean CourseService courses;
    @MockitoBean JwtDecoder decoder;


    @Test
    void anonymousCannotReadCatalog() throws Exception {
        mvc.perform(get("/api/v1/courses")).andExpect(status().isUnauthorized());
        verifyNoInteractions(courses);
    }


    @Test
    void studentCanReadButCannotChangeCatalog() throws Exception {
        UUID id = UUID.randomUUID();
        when(courses.read(id))
                .thenReturn(new CourseResponse(id, "SFWE510", "Microservices", "", 3, true));
        var student = jwt().authorities(new SimpleGrantedAuthority("ROLE_STUDENT"));
        mvc.perform(get("/api/v1/courses/" + id).with(student)).andExpect(status().isOk());
        mvc.perform(
                        patch("/api/v1/courses/" + id + "/status")
                                .with(student)
                                .contentType("application/json")
                                .content("{\"active\":false}"))
                .andExpect(status().isForbidden());
        verify(courses, never()).status(any(), anyBoolean());
    }


    @Test
    void administratorCanMaintainCatalog() throws Exception {
        UUID id = UUID.randomUUID();
        when(courses.status(id, false))
                .thenReturn(new CourseResponse(id, "SFWE510", "Microservices", "", 3, false));
        mvc.perform(
                        patch("/api/v1/courses/" + id + "/status")
                                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                                .contentType("application/json")
                                .content("{\"active\":false}"))
                .andExpect(status().isOk());
    }
}
