package portal;

import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import jakarta.servlet.http.HttpServletResponse;

// Use one shared page for service errors
@ControllerAdvice
class PortalAdvice {
    // Show an API error page while keeping the correct HTTP status
    @ExceptionHandler(PortalFailure.class)
    String upstream(PortalFailure failure, Model model, HttpServletResponse response) {
        response.setStatus(failure.status);
        model.addAttribute("message", failure.getMessage());
        return "service-error";
    }
}
