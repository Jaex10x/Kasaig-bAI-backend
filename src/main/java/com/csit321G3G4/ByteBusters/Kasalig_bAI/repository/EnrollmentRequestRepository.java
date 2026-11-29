package com.csit321G3G4.ByteBusters.Kasalig_bAI.repository;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.stereotype.Repository;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.entity.EnrollmentRequestEntity;

@Repository
public interface EnrollmentRequestRepository extends JpaRepository<EnrollmentRequestEntity, Integer> {

    /** One student's requests (pending and declined). */
    List<EnrollmentRequestEntity> findByStudentStudentId(int studentId);

    Optional<EnrollmentRequestEntity> findByStudentStudentIdAndCourseCourseId(int studentId, int courseId);

    /** Requests waiting in the courses one teacher handles, oldest first. */
    List<EnrollmentRequestEntity> findByCourseTeacherTeacherIdAndStatusOrderByRequestedOnAscRequestIdAsc(int teacherId, String status);

    /** Every request with this status (admins), oldest first. */
    List<EnrollmentRequestEntity> findByStatusOrderByRequestedOnAscRequestIdAsc(String status);

    @Modifying
    void deleteByCourseCourseId(int courseId);
}
