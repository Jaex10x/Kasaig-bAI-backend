package com.csit321G3G4.ByteBusters.Kasalig_bAI.controller;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.ResourceFileService;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.TokenService;
import tools.jackson.databind.JsonNode;

/**
 * Uploaded files in the resource library: PDF, Word, PowerPoint or text (ResourceFileService).
 *
 *   POST /api/learning/resources              multipart: file, title, topicId, competencyId?, note?
 *                                             -> the new resource record   (teachers, admins)
 *   GET  /api/learning/resources/{id}/file    the file itself               (anyone signed in)
 *
 * Deleting goes through DELETE /api/learning/class/resources/{id}, which removes the file too.
 * The file is sent with the login token (fetch), never through a public link.
 */
@RestController
@RequestMapping("/api/learning/resources")
public class ResourceFileController {

    @Autowired
    private ResourceFileService resources;

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public JsonNode upload(@AuthenticationPrincipal Jwt jwt, @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String title, @RequestParam(required = false) String topicId,
            @RequestParam(required = false) String competencyId, @RequestParam(required = false) String note) {
        String role = jwt.getClaimAsString(TokenService.ROLES_CLAIM).toLowerCase(Locale.ROOT);
        return resources.upload(file, title, topicId, competencyId, note, role, Access.id(jwt));
    }

    @GetMapping("/{resourceId}/file")
    public ResponseEntity<byte[]> file(@PathVariable String resourceId) {
        ResourceFileService.StoredFile f = resources.file(resourceId);
        // PDFs and text show in the browser; Word and PowerPoint files are downloaded.
        ContentDisposition.Builder disposition = f.viewable() ? ContentDisposition.inline() : ContentDisposition.attachment();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(f.contentType()))
                .contentLength(f.data().length)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        disposition.filename(f.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .body(f.data());
    }
}
