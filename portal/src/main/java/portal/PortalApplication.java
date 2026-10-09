package portal;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

// The starting point for the student and administrator UI
@SpringBootApplication
public class PortalApplication {
    // Start the Spring Boot web application
    public static void main(String[] args) {
        SpringApplication.run(PortalApplication.class, args);
    }
}
