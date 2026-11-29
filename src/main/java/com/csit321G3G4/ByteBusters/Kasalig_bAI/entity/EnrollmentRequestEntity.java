package com.csit321G3G4.ByteBusters.Kasalig_bAI.entity;

import java.time.LocalDate;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import jakarta.persistence.*;

/**
 * A student's request to join a course. The student is not enrolled (EnrollmentEntity) until the
 * teacher approves; approving creates the enrollment and deletes this request. A declined request
 * stays, marked DECLINED, so the student sees the answer and can ask again.
 * At most one request per student and course.
 */
@Entity
@Table(name = "enrollment_request", uniqueConstraints = @UniqueConstraint(columnNames = { "student_id", "course_id" }))
public class EnrollmentRequestEntity {

    public static final String PENDING = "PENDING";
    public static final String DECLINED = "DECLINED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int requestId;

    @ManyToOne(optional = false)
    @JoinColumn(name = "student_id")
    @OnDelete(action = OnDeleteAction.CASCADE)
    private StudentEntity student;

    @ManyToOne(optional = false)
    @JoinColumn(name = "course_id")
    @OnDelete(action = OnDeleteAction.CASCADE)
    private CourseEntity course;

    /** PENDING or DECLINED. */
    @Column(nullable = false, length = 12)
    private String status = PENDING;

    private LocalDate requestedOn;

    public EnrollmentRequestEntity() {
    }

    public EnrollmentRequestEntity(StudentEntity student, CourseEntity course, LocalDate requestedOn) {
        this.student = student;
        this.course = course;
        this.requestedOn = requestedOn;
    }

    public boolean isPending() { return PENDING.equals(status); }

    public int getRequestId() { return requestId; }
    public void setRequestId(int requestId) { this.requestId = requestId; }
    public StudentEntity getStudent() { return student; }
    public void setStudent(StudentEntity student) { this.student = student; }
    public CourseEntity getCourse() { return course; }
    public void setCourse(CourseEntity course) { this.course = course; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDate getRequestedOn() { return requestedOn; }
    public void setRequestedOn(LocalDate requestedOn) { this.requestedOn = requestedOn; }
}
