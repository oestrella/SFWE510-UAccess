# How the project works

UAccess has four Java applications: the Thymeleaf portal and the three services below. Keycloak supplies identity and Mailpit captures development email. See [portal and identity](portal.md) for account behavior and the [README](../README.md) for setup.

```mermaid
flowchart LR
  Client[Postman or Python checks] --> Gateway[NGINX gateway]
  Gateway --> Course[Course service :8081]
  Gateway --> Enrollment[Enrollment service :8082]
  Enrollment -->|Check that the course is active| Gateway
  Course --> CourseDB[(Course PostgreSQL)]
  Enrollment --> EnrollmentDB[(Enrollment PostgreSQL)]
  Enrollment -->|Publish and consume JMS events| Artemis[ActiveMQ Artemis]
  Enrollment -.->|OTLP| Jaeger[Jaeger]
  Course -.->|OTLP| Jaeger
  Course --> Config[Config Server :8071]
  Enrollment --> Config
  Config --> Repo[Settings in config-repo]
```

## What each service does

| Service | Job |
| --- | --- |
| Course | Manages courses in its own database. |
| Enrollment | Manages students and enrollments in a separate database. |
| Config Server | Supplies settings to both services. |

PostgreSQL stores the records. JPA lets Java read and save them. Docker volumes keep the database files when containers are replaced.

Enrollment asks Course for information through its API via the gateway. Each service accesses only its own database.

## What happens when a student enrolls?

Enrollment checks that the student exists and the course is active, then saves the enrollment. Success returns **201** with a new ID and enrollment time.

```mermaid
sequenceDiagram
  participant Client
  participant Gateway as NGINX gateway
  participant App as Enrollment service
  participant Course as Course API
  participant DB as Enrollment PostgreSQL
  Client->>Gateway: Enroll this student in this course
  Gateway->>App: Forward request and bearer token
  App->>DB: Check that the Student exists
  App->>Gateway: Check the course with the same bearer token
  Gateway->>Course: Forward course lookup
  Course-->>Gateway: Course ID and active status
  Gateway-->>App: Relay course response
  App->>DB: Start transaction, recheck Student and duplicate, save
  DB-->>App: Enrollment saved
  App-->>Gateway: 201, new ID, UTC time, Location
  Gateway-->>Client: Relay enrollment response
```

The Course check happens before the database transaction, which groups the saving steps so they succeed or fail together.

## Rules on Enrollment

- **Duplicates:** A student can have only one enrollment in a course. The database enforces this even when requests arrive together.
- **Archiving:** Keeps the course and existing enrollments, but blocks new enrollments.
- **Dropping:** Deletes the enrollment. Enrolling again creates a new ID and time.
- **Course outages:** Block new enrollments. Student requests and reading, listing, or dropping existing enrollments still work while Enrollment's database is available.

## How the Java code is organized

- **Controllers** receive API requests and check their input.
- **Services** apply the rules.
- **Repositories** read and save records through JPA.

See the [API guide](api.md) for request examples, [field rules](api.md#field-rules), lists, and error responses.

## Scope and consistency

The application covers the catalog, student identities, and enrollments. An enrollment and its JMS outbox entry commit in the same PostgreSQL transaction. Artemis delivery records an idempotent receipt that administrators can retrieve by enrollment ID. A trace can follow the request, Course lookup, JMS send, and listener.

The course is checked before saving. It could be archived between that check and the save; the two service databases have independent transactions.
