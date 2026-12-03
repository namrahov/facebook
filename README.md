# Facebook Messenger — System Design, Built for Real

Learning project for topic 5/30 (Facebook Messenger system design): multi-device delivery, per-device ACKs and
sync cursors, monotonic read cursors, unread counts and the read/new-message race. The design references are
[docs/reference/05_Facebook_Messenger_System_Design_Detailed_Explanation.pdf](docs/reference/05_Facebook_Messenger_System_Design_Detailed_Explanation.pdf)
and [the short summary](docs/reference/05_Facebook_Messenger_System_Design_Short_Summary.pdf).

Status: scaffold only — no feature from the PDFs is implemented yet.

Stack: Java 26, Gradle, Spring Boot 4.1, JPA, PostgreSQL, Liquibase (same as `../twitter`). Kafka, Redis and
WebSocket are added when a feature needs them.

## Run locally

- JDK 26 (Project SDK and Gradle JVM in IntelliJ).
- Create the database: `CREATE DATABASE facebook;` on `localhost:5433`.
- Copy `.env.example` to `.env` and set `DB_PASSWORD` (environment variables override `.env`).
  No password is stored in the project.
- The app listens on port `8083` (`SERVER_PORT`), so it can run next to the other projects.

```
./gradlew bootRun
./gradlew test
```

## Authentication (development)

Same as twitter/whatsapp: the caller's id comes from the `X-User-Id` header (the API-gateway pattern, where the
gateway validates the token and forwards the user id). A missing, non-numeric or non-positive value returns `401`.
Controllers get the id with `@CurrentUser long userId`; business code depends only on `CurrentUserProvider`, so
the header implementation can later be swapped for Spring Security / JWT.
