# Kasalig bAI – Entity Relationship Diagram

The database as implemented by the Spring Boot backend (JPA entities in
`src/main/java/.../entity`). Accounts, courses and enrollment are
normalized tables. Learning data (quiz attempts, gaps, practice progress, teacher content) is
stored as JSON documents in a `payload` column, with the fields the server filters on kept as
regular columns.

```mermaid
erDiagram
    ADMIN |o--o{ TEACHER : manages
    TEACHER ||--o{ COURSE : teaches
    TEACHER |o--o{ STUDENT : advises
    STUDENT ||--o{ ENROLLMENT : has
    COURSE ||--o{ ENROLLMENT : has
    STUDENT ||--o{ ENROLLMENT_REQUEST : sends
    COURSE ||--o{ ENROLLMENT_REQUEST : receives
    STUDENT ||--o{ QUIZ_ATTEMPT : takes
    STUDENT ||--|| STUDENT_LEARNING_STATE : has
    STUDENT |o--o{ CLASS_RECORD : "is about"

    ADMIN {
        int admin_id PK
        string full_name
        string email UK
        string password_hash
    }
    TEACHER {
        int teacher_id PK
        int admin_id FK
        string full_name
        string email UK
        string password_hash
    }
    STUDENT {
        int student_id PK
        int teacher_id FK
        string full_name
        string email UK "email or student ID"
        int year_level
        string program
        string password_hash
    }
    COURSE {
        int course_id PK
        int teacher_id FK
        string subject_code "e.g. CSIT221"
        string title
        string section
        int grade_level "year level"
        int semester
        float units
        boolean self_enroll "open to join requests"
    }
    ENROLLMENT {
        int enrollment_id PK
        int student_id FK
        int course_id FK
        date enrolled_on
    }
    ENROLLMENT_REQUEST {
        int request_id PK
        int student_id FK
        int course_id FK
        string status "PENDING or DECLINED"
        date requested_on
    }
    QUIZ_ATTEMPT {
        long attempt_id PK
        int student_id FK
        string client_id
        string kind "quiz or check"
        string quiz_id
        string topic_id "mastery check topic"
        string title
        long taken_at
        int correct
        int total
        int pct
        boolean passed
        text payload "answers per question, topic scores, learning gaps"
    }
    STUDENT_LEARNING_STATE {
        int student_id PK, FK
        text payload "practice progress, recommendations done, language"
        datetime updated_at
    }
    CLASS_RECORD {
        long record_id PK
        string kind "QUIZ, RESOURCE, TAUGHT, INTERVENTION, STANDING, ..."
        string client_id
        int student_id FK "INTERVENTION and STANDING only"
        boolean published
        string author_role "teacher or admin"
        int author_id
        text payload "quiz questions, resource, note, grade"
        datetime created_at
        datetime updated_at
    }
```

## Where the learning data lives

| Data | Stored in |
|---|---|
| Assessments (teacher quizzes) | `CLASS_RECORD` rows with `kind = QUIZ`; the questions are in `payload` |
| Assessment items (questions) | Inside the quiz `payload`; built-in diagnostics come from the frontend question bank |
| Assessment results | `QUIZ_ATTEMPT`, one row per attempt; each question's answer and gap type is in `payload` |
| Learning gaps | Detected by the gap engine and saved inside `QUIZ_ATTEMPT.payload` |
| Progress | Worked out from the student's `QUIZ_ATTEMPT` rows; practice progress in `STUDENT_LEARNING_STATE` |
| Learning resources | Teacher-shared: `CLASS_RECORD` with `kind = RESOURCE`; built-in: frontend content |
| Recommendations | Calculated from the latest results; finished ones in `STUDENT_LEARNING_STATE.payload` |
| Grades and attendance | `CLASS_RECORD` with `kind = STANDING` (per student) |
| Intervention notes | `CLASS_RECORD` with `kind = INTERVENTION` (per student) |
| Topics and course outcomes | Frontend curriculum content (`src/data/collegeContent.js`), referenced by id |

## Constraints

- `ENROLLMENT` and `ENROLLMENT_REQUEST`: one row per (`student_id`, `course_id`).
- `QUIZ_ATTEMPT`: unique (`student_id`, `client_id`), so saving the same attempt twice is harmless.
- `CLASS_RECORD`: unique (`kind`, `client_id`).
- Deleting a student deletes their enrollments, requests, attempts, learning state and records
  about them (`ON DELETE CASCADE`).
- `CLASS_RECORD.author_id` points to a teacher or an admin depending on `author_role`, so it has
  no foreign key.
