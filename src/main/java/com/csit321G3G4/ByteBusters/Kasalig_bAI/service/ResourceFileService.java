package com.csit321G3G4.ByteBusters.Kasalig_bAI.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.entity.ClassRecordEntity;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.entity.ClassRecordKind;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.entity.ResourceFileChunkEntity;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.entity.ResourceFileEntity;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.repository.ClassRecordRepository;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.repository.ResourceFileChunkRepository;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.repository.ResourceFileRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Documents teachers upload to the resource library: PDF, Word, PowerPoint or text
 * (DocumentReader decides which and reads the text).
 *
 * An upload becomes an ordinary RESOURCE record (title, topic, competency, note) plus the file and
 * the text read from it, both saved in small pieces (ResourceFileChunkEntity). Every student sees
 * it in their course notes; students with a gap in
 * the topic also get it in their learning path and recommendations. Kasalig AI reads the most
 * relevant pages of it: the gap analysis recommends the material that fits the student's mistakes
 * (and which pages to read), and the study guide uses it as a source next to the GeeksforGeeks
 * articles.
 *
 * A file without readable text (a scanned PDF, an old .doc/.ppt) is still accepted and shared;
 * the AI just cannot read it, which the record says ("readable": false) so the teacher page can
 * tell the teacher.
 */
@Service
public class ResourceFileService {

    /** Largest file accepted. Keep spring.servlet.multipart.max-file-size at or above this. */
    public static final long MAX_BYTES = 20L * 1024 * 1024;

    private static final Pattern CLIENT_ID = Pattern.compile("^[A-Za-z0-9_.:-]{1,80}$");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}_]+");
    private static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "for", "that", "this", "with", "from", "what", "which", "when", "where", "who",
            "why", "how", "are", "was", "were", "is", "of", "to", "in", "on", "an", "a", "it", "its", "be",
            "by", "as", "or", "at", "if", "do", "does", "did", "not", "no", "yes", "true", "false", "you",
            "your", "will", "can", "has", "have", "had", "than", "then", "there", "these", "those", "into",
            "each", "every", "following", "answer", "correct", "question", "select", "choose", "value");

    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * One teacher material for a topic, as the AI sees it. pages and excerpt are 0 and "" for a
     * link (the AI then only has the title and the note). The excerpt holds the pages that best
     * match the student's mistakes, each starting with "[Page N]".
     */
    public record Material(String id, String title, String type, String note, int pages, String excerpt) {
    }

    @Autowired
    private ResourceFileRepository files;

    @Autowired
    private ResourceFileChunkRepository chunks;

    @Autowired
    private ClassRecordRepository records;

    @Autowired
    private LearningDataService learning;

    @Autowired
    private ObjectMapper json;

    /* ============================== UPLOAD ============================== */

    /**
     * Saves an uploaded document (PDF, Word, PowerPoint or text) as a new resource for a topic and
     * returns the resource record as the frontend stores it (with a "file" object: name, size,
     * pages, readable, format). Every student sees it in their course notes.
     */
    @Transactional
    public JsonNode upload(MultipartFile file, String title, String topicId, String competencyId, String note,
            String authorRole, int authorId) {
        if (file == null || file.isEmpty()) {
            throw bad("Choose a file to upload.");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "That file is larger than 20 MB.");
        }
        String cleanTitle = GeminiClient.text(title, 200);
        if (cleanTitle.isEmpty()) {
            throw bad("Give the resource a title.");
        }
        if (topicId == null || !CLIENT_ID.matcher(topicId).matches()) {
            throw bad("Choose the topic this file is for.");
        }
        String competency = competencyId == null || competencyId.isBlank() ? "" : competencyId.trim();
        if (!competency.isEmpty() && !CLIENT_ID.matcher(competency).matches()) {
            throw bad("That competency is not valid.");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw bad("The file could not be read. Try uploading it again.");
        }
        DocumentReader.Document doc = DocumentReader.read(bytes, file.getOriginalFilename());

        String id = "res-" + Long.toString(System.currentTimeMillis(), 36) + "-" + randomSuffix();
        ResourceFileEntity entity = new ResourceFileEntity();
        entity.setResourceId(id);
        entity.setFileName(fileName(file.getOriginalFilename(), doc.format()));
        entity.setContentType(doc.format().contentType);
        entity.setSizeBytes(bytes.length);
        entity.setPageCount(doc.pages());
        entity.setReadable(!doc.text().isBlank());
        // The file and its text go in pieces (store below), never in this row: one row holding a
        // whole file is what broke on servers with a 1 MB max_allowed_packet.
        entity.setData(new byte[0]);
        entity.setText("");
        entity.setUploadedByRole(authorRole);
        entity.setUploadedById(authorId);
        entity.setCreatedAt(LocalDateTime.now());
        files.saveAndFlush(entity);
        store(id, ResourceFileChunkEntity.Part.DATA, bytes);
        store(id, ResourceFileChunkEntity.Part.TEXT, doc.text().getBytes(StandardCharsets.UTF_8));

        ObjectNode body = json.createObjectNode();
        body.put("title", cleanTitle);
        body.put("type", doc.format().label);
        body.put("topicId", topicId);
        body.put("competencyId", competency);
        body.put("note", GeminiClient.text(note, 300));
        body.put("addedAt", System.currentTimeMillis());
        // putRecord adds the "file" object from the row saved above.
        return learning.putRecord(ClassRecordKind.RESOURCE, id, null, body, authorRole, authorId);
    }

    /** An uploaded file, ready to send: its display name, how to serve it and its bytes. */
    public record StoredFile(String fileName, String contentType, boolean viewable, byte[] data) {
    }

    /** The uploaded file of a resource, for viewing or downloading; 404 when the resource has none. */
    @Transactional(readOnly = true)
    public StoredFile file(String resourceId) {
        if (resourceId == null || !CLIENT_ID.matcher(resourceId).matches()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found.");
        }
        ResourceFileEntity f = files.findByResourceId(resourceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found."));
        byte[] data = load(resourceId, ResourceFileChunkEntity.Part.DATA);
        if (data.length == 0 && f.getData() != null) {
            data = f.getData(); // uploaded before files were saved in pieces
        }
        DocumentReader.Format format = DocumentReader.Format.ofContentType(f.getContentType());
        return new StoredFile(f.getFileName(), format.contentType, format.viewable, data);
    }

    /* ============================== STORAGE ============================== */

    /**
     * Largest piece saved in one row. MySQL's client may escape binary data to up to twice its
     * size, so 256 KB keeps every INSERT under 1 MB, the smallest max_allowed_packet in use.
     */
    static final int CHUNK_BYTES = 256 * 1024;

    /** Saves one stream of a file in pieces of at most CHUNK_BYTES. */
    private void store(String resourceId, ResourceFileChunkEntity.Part part, byte[] bytes) {
        for (int seq = 0, from = 0; from < bytes.length; seq++, from += CHUNK_BYTES) {
            byte[] piece = Arrays.copyOfRange(bytes, from, Math.min(bytes.length, from + CHUNK_BYTES));
            // Saved and flushed one at a time, so each piece is its own small statement.
            chunks.saveAndFlush(new ResourceFileChunkEntity(resourceId, part, seq, piece));
        }
    }

    /** One stream of a file, its pieces joined; empty when it has none. */
    private byte[] load(String resourceId, ResourceFileChunkEntity.Part part) {
        return join(chunks.findByResourceIdAndPartOrderBySeqAsc(resourceId, part));
    }

    private static byte[] join(List<ResourceFileChunkEntity> pieces) {
        int size = pieces.stream().mapToInt(c -> c.getContent().length).sum();
        byte[] out = new byte[size];
        int at = 0;
        for (ResourceFileChunkEntity c : pieces) {
            System.arraycopy(c.getContent(), 0, out, at, c.getContent().length);
            at += c.getContent().length;
        }
        return out;
    }

    /** The text of several files (resource id -> text), from their pieces or the legacy column. */
    private Map<String, String> texts(List<String> resourceIds, Map<String, ResourceFileRepository.TextView> legacy) {
        Map<String, List<ResourceFileChunkEntity>> byFile = new HashMap<>();
        chunks.findByResourceIdInAndPartOrderByResourceIdAscSeqAsc(resourceIds, ResourceFileChunkEntity.Part.TEXT)
                .forEach(c -> byFile.computeIfAbsent(c.getResourceId(), k -> new ArrayList<>()).add(c));
        Map<String, String> out = new HashMap<>();
        for (String id : resourceIds) {
            List<ResourceFileChunkEntity> pieces = byFile.get(id);
            if (pieces != null) {
                out.put(id, new String(join(pieces), StandardCharsets.UTF_8));
            } else if (legacy.get(id) != null && legacy.get(id).getText() != null) {
                out.put(id, legacy.get(id).getText());
            }
        }
        return out;
    }

    /* ============================== FOR THE AI ============================== */

    /**
     * The teacher materials shared for a topic (uploaded PDFs and links), newest first, at most
     * maxMaterials. Each readable PDF carries the pages that best match `query` (the topic and
     * the student's missed questions), within maxChars for all of them together.
     */
    @Transactional(readOnly = true)
    public List<Material> materialsFor(String topicId, String query, int maxChars, int maxMaterials) {
        if (topicId == null || topicId.isBlank() || maxMaterials <= 0) {
            return List.of();
        }
        List<ObjectNode> shared = new ArrayList<>();
        List<ClassRecordEntity> all = records.findByKindOrderByCreatedAtAscRecordIdAsc(ClassRecordKind.RESOURCE);
        for (int i = all.size() - 1; i >= 0 && shared.size() < maxMaterials; i--) {
            JsonNode r = json.readTree(all.get(i).getPayload());
            if (r instanceof ObjectNode obj && topicId.equals(r.path("topicId").asString(""))) {
                shared.add(obj);
            }
        }
        if (shared.isEmpty()) {
            return List.of();
        }

        List<String> withFile = shared.stream().filter(r -> r.has("file")).map(r -> r.path("id").asString("")).toList();
        Map<String, ResourceFileRepository.TextView> info = new HashMap<>();
        Map<String, String> texts = Map.of();
        if (!withFile.isEmpty()) {
            files.findTextsByResourceIdIn(withFile).forEach(t -> info.put(t.getResourceId(), t));
            texts = texts(withFile, info);
        }
        long readable = texts.values().stream().filter(t -> !t.isBlank()).count();
        int perFile = readable == 0 ? 0 : (int) Math.max(800, maxChars / readable);
        Set<String> terms = terms(query);

        List<Material> out = new ArrayList<>();
        for (ObjectNode r : shared) {
            String id = r.path("id").asString("");
            String text = texts.get(id);
            String excerpt = text == null || text.isBlank() ? "" : excerpt(text, terms, perFile);
            ResourceFileRepository.TextView t = info.get(id);
            out.add(new Material(id, GeminiClient.text(r.path("title").asString(""), 200),
                    GeminiClient.text(r.path("type").asString(""), 20), GeminiClient.text(r.path("note").asString(""), 300),
                    t == null ? 0 : t.getPageCount(), excerpt));
        }
        return out;
    }

    /**
     * The pages that share the most words with the query, in page order, each starting with
     * "[Page N]", within maxChars. Without query words, the first pages.
     */
    static String excerpt(String text, Set<String> terms, int maxChars) {
        String[] pages = text.split("\f", -1);
        record Scored(int page, int score) {
        }
        List<Scored> scored = new ArrayList<>();
        for (int i = 0; i < pages.length; i++) {
            if (pages[i].isBlank()) {
                continue;
            }
            int score = 0;
            if (!terms.isEmpty()) {
                Set<String> words = new LinkedHashSet<>();
                WORD.matcher(pages[i].toLowerCase(Locale.ROOT)).results().forEach(m -> words.add(m.group()));
                for (String term : terms) {
                    if (words.contains(term)) {
                        score++;
                    }
                }
            }
            scored.add(new Scored(i, score));
        }
        // Best matches first; among equals, the earlier page (where a handout usually explains the idea).
        scored.sort(Comparator.comparingInt(Scored::score).reversed().thenComparingInt(Scored::page));
        // When some pages match, pages that match nothing would only crowd them out.
        if (!scored.isEmpty() && scored.get(0).score() > 0) {
            scored.removeIf(s -> s.score() == 0);
        }

        // Share the room out in order of relevance (the best page is never the one cut short),
        // then print the chosen pages in page order.
        record Part(int page, String text) {
        }
        List<Part> parts = new ArrayList<>();
        int room = maxChars;
        for (Scored s : scored) {
            String header = "[Page " + (s.page() + 1) + "]\n";
            int space = room - header.length() - 2;
            if (space < Math.min(200, maxChars / 2)) {
                break;
            }
            String body = pages[s.page()].strip();
            String kept = body.length() <= space ? body : body.substring(0, space - 1) + "…";
            parts.add(new Part(s.page(), header + kept));
            room -= header.length() + kept.length() + 2;
        }
        parts.sort(Comparator.comparingInt(Part::page));

        StringBuilder out = new StringBuilder();
        parts.forEach(p -> out.append(p.text()).append("\n\n"));
        return out.toString().strip();
    }

    /** The distinct meaningful words of a text, lower case. */
    static Set<String> terms(String query) {
        Set<String> out = new LinkedHashSet<>();
        if (query == null) {
            return out;
        }
        WORD.matcher(query.toLowerCase(Locale.ROOT)).results().map(m -> m.group())
                .filter(w -> w.length() >= 3 && !STOP_WORDS.contains(w))
                .forEach(out::add);
        return out;
    }

    /* ============================== HELPERS ============================== */

    /**
     * A safe display name: no folders, no control characters, and ending in an extension that
     * matches what the file really is (so a download opens in the right program).
     */
    static String fileName(String original, DocumentReader.Format format) {
        String name = original == null ? "" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"<>|*?:]", "").strip();
        if (name.isEmpty()) {
            name = "resource";
        }
        String ext = DocumentReader.extension(name);
        if (!format.extensions.contains(ext)) {
            name = name + format.extensions.get(0);
        }
        return name.length() <= 200 ? name : name.substring(name.length() - 200);
    }

    private static String randomSuffix() {
        String chars = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            s.append(chars.charAt(RANDOM.nextInt(chars.length())));
        }
        return s.toString();
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
