package portal;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

// Build page data and pass form changes to the service APIs
@Controller
class PortalController {
    record CourseForm(
            @NotBlank @Size(max = 32) String courseCode,
            @NotBlank @Size(max = 160) String title,
            @Size(max = 2000) String description,
            @NotNull @Min(1) @Max(6) Integer credits) {}

    record StudentForm(
            @NotBlank @Size(max = 32) String studentNumber,
            @NotBlank @Size(max = 160) String name,
            @NotBlank @Email @Size(max = 254) String email) {}

    private final PortalApi api;
    private final String identityUrl;


    // Keep the API client and account settings ready for each page
    PortalController(PortalApi api, @Value("${uaccess.identity-public-url}") String identityUrl) {
        this.api = api;
        this.identityUrl = identityUrl;
    }


    // Give every page the account name and menu settings it needs
    @ModelAttribute
    void shared(Model model, Authentication authentication) {
        boolean signedIn =
                authentication != null && authentication.getPrincipal() instanceof OidcUser;
        model.addAttribute("signedIn", signedIn);
        model.addAttribute("admin", signedIn && isAdmin(authentication));
        model.addAttribute(
                "displayName",
                signedIn ? ((OidcUser) authentication.getPrincipal()).getFullName() : "Guest");
        model.addAttribute("accountUrl", identityUrl + "/realms/uaccess/account/");
    }


    // Check whether the signed-in account has the administrator role
    static boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }


    // Reject page numbers that are outside the supported range
    private static int page(int page) {
        if (page < 0 || page > 100000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return page;
    }


    // Show the public welcome page
    @GetMapping("/")
    String home() {
        return "home";
    }


    // Show the page that starts account sign-in
    @GetMapping("/login")
    String login() {
        return "login";
    }


    // Let Keycloak create the account and verify its email
    @GetMapping("/register")
    String register() {
        return "redirect:/oauth2/authorization/keycloak?screen=register";
    }


    // Explain how to request a password reset email
    @GetMapping("/forgot-password")
    String forgot() {
        return "forgot-password";
    }


    // Show a helpful page when the account cannot open a screen
    @GetMapping("/access-denied")
    @ResponseStatus(HttpStatus.FORBIDDEN)
    String denied() {
        return "access-denied";
    }


    // Show the student dashboard, or send administrators to course management
    @GetMapping("/center")
    String center(Authentication authentication, Model model) {
        if (isAdmin(authentication))
            return "redirect:/admin/courses";
        var student = api.me();
        model.addAttribute("student", student);
        model.addAttribute("enrollments", api.enrollments(student.id(), 0));
        return "center";
    }


    // Read the student record linked to the signed-in account
    @GetMapping("/personal")
    String personal(Model model) {
        model.addAttribute("student", api.me());
        return "personal";
    }


    // Search active courses and keep an administrator's selected student
    @GetMapping("/courses")
    String courses(
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(required = false) UUID studentId,
            Authentication authentication,
            Model model) {
        if (isAdmin(authentication) && studentId != null)
            model.addAttribute("selectedStudent", api.student(studentId));
        model.addAttribute("courses", api.courses(true, search, page(page)));
        model.addAttribute("search", search);
        return "courses";
    }


    // Students see their own classes; administrators can select a student
    @GetMapping("/enrollments")
    String enrollments(
            @RequestParam(required = false) UUID studentId,
            @RequestParam(defaultValue = "0") int page,
            Authentication authentication,
            Model model) {
        var student =
                isAdmin(authentication) && studentId != null ? api.student(studentId) : api.me();
        model.addAttribute("student", student);
        model.addAttribute("enrollments", api.enrollments(student.id(), page(page)));
        return "enrollments";
    }


    // Use the account's own student ID unless an administrator is choosing
    @PostMapping("/enrollments/add")
    String enroll(
            @RequestParam UUID courseId,
            @RequestParam(required = false) UUID studentId,
            Authentication authentication,
            RedirectAttributes flash) {
        UUID owner = isAdmin(authentication) && studentId != null ? studentId : api.me().id();
        try {
            api.enroll(owner, courseId);
            flash.addFlashAttribute("success", "You have been enrolled in the course.");
        } catch (PortalFailure ex) {
            flash.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/enrollments" + (isAdmin(authentication) ? "?studentId=" + owner : "");
    }


    // Drop the selected class and show the result after the redirect
    @PostMapping("/enrollments/{id}/drop")
    String drop(
            @PathVariable UUID id,
            @RequestParam(required = false) UUID studentId,
            Authentication authentication,
            RedirectAttributes flash) {
        UUID owner = isAdmin(authentication) && studentId != null ? studentId : api.me().id();
        try {
            api.drop(owner, id);
            flash.addFlashAttribute("success", "The course has been dropped.");
        } catch (PortalFailure ex) {
            flash.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/enrollments" + (isAdmin(authentication) ? "?studentId=" + owner : "");
    }


    // List active or archived courses for administrators
    @GetMapping("/admin/courses")
    String adminCourses(
            @RequestParam(defaultValue = "true") boolean active,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "0") int page,
            Model model) {
        model.addAttribute("courses", api.courses(active, search, page(page)));
        model.addAttribute("active", active);
        model.addAttribute("search", search);
        return "admin-courses";
    }


    // Start a blank course form with the usual credit value
    @GetMapping("/admin/courses/new")
    String newCourse(Model model) {
        model.addAttribute("courseForm", new CourseForm("", "", "", 3));
        return courseForm(null, model);
    }


    // Load the current course values into the edit form
    @GetMapping("/admin/courses/{id}/edit")
    String editCourse(@PathVariable UUID id, Model model) {
        var c = api.course(id);
        model.addAttribute(
                "courseForm",
                new CourseForm(c.courseCode(), c.title(), c.description(), c.credits()));
        return courseForm(id, model);
    }


    // Use the same form for a new course and an existing course
    private String courseForm(UUID id, Model model) {
        model.addAttribute("recordId", id);
        return "course-form";
    }


    // Keep entered values on screen when validation or saving fails
    @PostMapping({"/admin/courses/new", "/admin/courses/{id}/edit"})
    String saveCourse(
            @PathVariable(required = false) UUID id,
            @Valid @ModelAttribute CourseForm courseForm,
            BindingResult errors,
            Model model,
            RedirectAttributes flash) {
        if (errors.hasErrors())
            return courseForm(id, model);
        try {
            api.saveCourse(id, courseForm);
        } catch (PortalFailure ex) {
            model.addAttribute("error", ex.getMessage());
            return courseForm(id, model);
        }
        flash.addFlashAttribute("success", "Course saved.");
        return "redirect:/admin/courses";
    }


    // Archive or reactivate a course without deleting its enrollments
    @PostMapping("/admin/courses/{id}/status")
    String courseStatus(
            @PathVariable UUID id, @RequestParam boolean active, RedirectAttributes flash) {
        try {
            api.status(id, active);

            flash.addFlashAttribute(
                    "success",
                    active
                            ? "Course reactivated."
                            : "Course archived. Existing enrollments are retained.");
        } catch (PortalFailure ex) {
            flash.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/courses?active=" + !active;
    }


    // List student records for administrators
    @GetMapping("/admin/students")
    String students(@RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("students", api.students(page(page)));
        return "admin-students";
    }


    // Start a blank student form
    @GetMapping("/admin/students/new")
    String newStudent(Model model) {
        model.addAttribute("studentForm", new StudentForm("", "", ""));
        return studentForm(null, model);
    }


    // Load the current student values into the edit form
    @GetMapping("/admin/students/{id}/edit")
    String editStudent(@PathVariable UUID id, Model model) {
        var s = api.student(id);
        model.addAttribute("studentForm", new StudentForm(s.studentNumber(), s.name(), s.email()));

        return studentForm(id, model);
    }


    // Use the same form for a new student and an existing student
    private String studentForm(UUID id, Model model) {
        model.addAttribute("recordId", id);
        return "student-form";
    }


    // Check the form before sending student changes to the API
    @PostMapping({"/admin/students/new", "/admin/students/{id}/edit"})
    String saveStudent(
            @PathVariable(required = false) UUID id,
            @Valid @ModelAttribute StudentForm studentForm,
            BindingResult errors,
            Model model,
            RedirectAttributes flash) {
        if (errors.hasErrors())
            return studentForm(id, model);
        try {
            api.saveStudent(id, studentForm);
        } catch (PortalFailure ex) {
            model.addAttribute("error", ex.getMessage());
            return studentForm(id, model);
        }
        flash.addFlashAttribute("success", "Student saved.");
        return "redirect:/admin/students";
    }
}
