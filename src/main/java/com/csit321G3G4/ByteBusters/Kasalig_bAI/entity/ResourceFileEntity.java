package com.csit321G3G4.ByteBusters.Kasalig_bAI.entity;

import java.time.LocalDateTime;
import jakarta.persistence.*;

/**
 * A file (PDF, Word, PowerPoint or text) a teacher uploaded to the resource library. The resource
 * itself (title, topic, note) is a RESOURCE ClassRecordEntity with the same id (resourceId); this
 * holds what is known about the file. The file and the text read from it, which Kasalig AI uses to
 * recommend the material and to write study guides, are saved in pieces (ResourceFileChunkEntity)
 * so no single row comes near MySQL's max_allowed_packet.
 *
 * data and text are only filled for files uploaded before the pieces existed (new rows keep them
 * empty); ResourceFileService reads those as a fallback. text keeps the pages apart with \f.
 */
@Entity
@Table(name = "resource_file")
public class ResourceFileEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long fileId;

    /** The id of the RESOURCE class record this file belongs to. */
    @Column(name = "resource_id", nullable = false, unique = true, length = 80)
    private String resourceId;

    @Column(nullable = false, length = 255)
    private String fileName;

    @Column(nullable = false, length = 100)
    private String contentType;

    private long sizeBytes;

    private int pageCount;

    /** Whether any text could be read (false for a scanned PDF): the AI can only use readable ones. */
    private boolean readable;

    /** Legacy: the whole file, for uploads saved before ResourceFileChunkEntity. Empty for new ones. */
    @Lob
    @Column(nullable = false, columnDefinition = "LONGBLOB")
    private byte[] data;

    /** Legacy: the text of every page (pages separated by \f), for uploads saved before the pieces. */
    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String text;

    @Column(length = 10)
    private String uploadedByRole;
    private Integer uploadedById;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    public ResourceFileEntity() {
    }

    public Long getFileId() { return fileId; }
    public void setFileId(Long fileId) { this.fileId = fileId; }
    public String getResourceId() { return resourceId; }
    public void setResourceId(String resourceId) { this.resourceId = resourceId; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public void setSizeBytes(long sizeBytes) { this.sizeBytes = sizeBytes; }
    public int getPageCount() { return pageCount; }
    public void setPageCount(int pageCount) { this.pageCount = pageCount; }
    public boolean isReadable() { return readable; }
    public void setReadable(boolean readable) { this.readable = readable; }
    public byte[] getData() { return data; }
    public void setData(byte[] data) { this.data = data; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public String getUploadedByRole() { return uploadedByRole; }
    public void setUploadedByRole(String uploadedByRole) { this.uploadedByRole = uploadedByRole; }
    public Integer getUploadedById() { return uploadedById; }
    public void setUploadedById(Integer uploadedById) { this.uploadedById = uploadedById; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
