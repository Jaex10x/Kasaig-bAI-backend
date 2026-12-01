# Kasalig bAI — Backend

REST API for **Kasalig bAI**, a learning platform that tracks student progress, detects learning
gaps and recommends what to study next, with an AI tutor and AI gap analysis.

> Frontend (React + Vite): https://github.com/Jaex10x/Kasalig_bAI

## Tech stack

- Java 17, Spring Boot 4
- Spring Data JPA + MySQL
- Spring Security with JWT login tokens and hashed passwords
- Google Gemini API (AI tutor and gap insights)

## Project structure

```
src/main/java/com/csit321G3G4/ByteBusters/Kasalig_bAI/
├── config/       Security, CORS, JWT, admin bootstrap
├── controller/   REST endpoints
├── dto/          Request/response objects
├── entity/       JPA entities (database tables)
├── repository/   Spring Data repositories
└── service/      Business logic, AI clients
```

The database design is in [docs/erd.md](docs/erd.md).

## Running locally

**Requirements:** JDK 17+, MySQL 8 running on `localhost:3306`.

1. Copy `.env.example` to `.env` and fill in the values.
2. Check the MySQL username/password in `src/main/resources/application.properties`
   (defaults: `root`, no password). The `kasalig_bai_db` database is created automatically.
3. Start the server:

   ```bash
   ./mvnw spring-boot:run        # macOS/Linux
   mvnw.cmd spring-boot:run      # Windows
   ```

The API runs at `http://localhost:8080` and accepts browser requests from the frontend at
`http://localhost:5173` (change `app.cors.allowed-origins` if needed).

## Team

ByteBusters — CSIT321 G3/G4
