package com.csit321G3G4.ByteBusters.Kasalig_bAI.entity;

import jakarta.persistence.*;

/**
 * One piece of an uploaded resource file (the file itself, or the text read from it).
 *
 * Files are saved in pieces of at most ResourceFileService.CHUNK_BYTES so that no single INSERT
 * comes near MySQL's max_allowed_packet. XAMPP's MariaDB and many hosted MySQL servers keep it at
 * 1 MB, which made every upload over 1 MB fail when the whole file went into one row.
 * Reading a file back joins its pieces in seq order.
 */
@Entity
@Table(name = "resource_file_chunk",
        uniqueConstraints = @UniqueConstraint(name = "uk_resource_file_chunk", columnNames = { "resource_id", "part", "seq" }))
public class ResourceFileChunkEntity {

    /** Which stream of the file a piece belongs to. */
    public enum Part {
        /** The uploaded file's bytes. */
        DATA,
        /** The text read from it (UTF-8), pages separated by \f. */
        TEXT
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long chunkId;

    /** The id of the RESOURCE class record (and ResourceFileEntity) this piece belongs to. */
    @Column(name = "resource_id", nullable = false, length = 80)
    private String resourceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private Part part;

    /** Position of this piece in its stream, from 0. */
    @Column(nullable = false)
    private int seq;

    @Lob
    @Column(nullable = false, columnDefinition = "MEDIUMBLOB")
    private byte[] content;

    public ResourceFileChunkEntity() {
    }

    public ResourceFileChunkEntity(String resourceId, Part part, int seq, byte[] content) {
        this.resourceId = resourceId;
        this.part = part;
        this.seq = seq;
        this.content = content;
    }

    public Long getChunkId() { return chunkId; }
    public String getResourceId() { return resourceId; }
    public Part getPart() { return part; }
    public int getSeq() { return seq; }
    public byte[] getContent() { return content; }
}
