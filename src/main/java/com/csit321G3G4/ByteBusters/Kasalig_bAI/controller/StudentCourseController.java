package com.csit321G3G4.ByteBusters.Kasalig_bAI.controller;

import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.CourseService;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.CourseService.OfferedCourse;

/**
 * Students joining courses (students only; see SecurityConfig). A student always acts for
 * themselves: the student id comes from their login token, never from the request. Joining is a
 * request: the teacher approves it before the student is enrolled.
 *
 *   GET    /api/enroll/courses        open courses + mine, each with status enrolled | pending | declined | none
 *   POST   /api/enroll/courses/{id}   ask to join (the course must be open to requests)
 *   DELETE /api/enroll/courses/{id}   drop the course, or cancel my request
 */
@RestController
@RequestMapping("/api/enroll")
public class StudentCourseController {

    @Autowired
    private CourseService courseService;

    @GetMapping("/courses")
    public List<OfferedCourse> offered(@AuthenticationPrincipal Jwt jwt) {
        return courseService.offeredTo(Access.id(jwt));
    }

    @PostMapping("/courses/{courseId}")
    @ResponseStatus(HttpStatus.CREATED)
    public OfferedCourse requestToJoin(@AuthenticationPrincipal Jwt jwt, @PathVariable int courseId) {
        return courseService.requestToJoin(courseId, Access.id(jwt));
    }

    @DeleteMapping("/courses/{courseId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(@AuthenticationPrincipal Jwt jwt, @PathVariable int courseId) {
        courseService.leave(courseId, Access.id(jwt));
    }
}
