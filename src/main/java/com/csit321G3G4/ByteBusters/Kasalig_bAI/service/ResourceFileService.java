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
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.entity.ClassRecordEntity;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.entity.ClassRecordKind;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.entity.ResourceFileEntity;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.repository.ClassRecordRepository;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.repository.ResourceFileRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * PDFs teachers upload to the resource library.
 *
 * An upload becomes an ordinary RESOURCE record (title, topic, competency, note) plus the file and
 * the text read from it. Students with a gap in that topic see it in their learning path and
 * recommendations like any other resource, and Kasalig AI reads the most relevant pages of it:
 * the gap analysis recommends the material that fits the student's mistakes (and which pages to
 * read), and the study guide uses it as a source next to the GeeksforGeeks articles.
 *
 * A scanned PDF (pictures of pages, no text) is still accepted and shared; the AI just cannot
 * read it, which the record says ("readable": false) so the teacher page can tell the teacher.
 */
@Service
public class ResourceFileService {

    private static final Logger log = LoggerFactory.getLogger(ResourceFileService.class);

    /** Largest file accepted. Keep spring.servlet.multipart.max-file-size at or above this. */
    public static final long MAX_BYTES = 20L * 1024 * 1024;
    /** Text kept per file; a long textbook is cut here (the AI only ever reads a few pages). */
    private static final int MAX_TEXT_CHARS = 600_000;
    private static final int MAX_PAGES = 1000;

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
    private ClassRecordRepository records;

    @Autowired
    private LearningDataService learning;

    @Autowired
    private ObjectMapper json;

    /* ============================== UPLOAD ============================== */

    /**
     * Saves an uploaded PDF as a new resource for a topic and returns the resource record as the
     * frontend stores it (with a "file" object: name, size, pages, readable).
     */
    @Transactional
    public JsonNode upload(MultipartFile file, String title, String topicId, String competencyId, String note,
            String authorRole, int authorId) {
        if (file == null || file.isEmpty()) {
            throw bad("Choose a PDF file to upload.");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "That PDF is larger than 20 MB.");
        }
        String cleanTitle = GeminiClient.text(title, 200);
        if (cleanTitle.isEmpty()) {
            throw bad("Give the resource a title.");
        }
        if (topicId == null || !CLIENT_ID.matcher(topicId).matches()) {
            throw bad("Choose the topic this PDF is for.");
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
        if (!isPdf(bytes)) {
            throw bad("Only PDF files can be uploaded. Save the document as a PDF first.");
        }
        PdfText pdf = readPdf(bytes);

        String id = "res-" + Long.toString(System.currentTimeMillis(), 36) + "-" + randomSuffix();
        ResourceFileEntity entity = new ResourceFileEntity();
        entity.setResourceId(id);
        entity.setFileName(fileName(file.getOriginalFilename()));
        entity.setContentType("application/pdf");
        entity.setSizeBytes(bytes.length);
        entity.setPageCount(pdf.pages());
        entity.setReadable(!pdf.text().isBlank());
        entity.setData(bytes);
        entity.setText(pdf.text());
        entity.setUploadedByRole(authorRole);
        entity.setUploadedById(authorId);
        entity.setCreatedAt(LocalDateTime.now());
        files.saveAndFlush(entity);

        ObjectNode body = json.createObjectNode();
        body.put("title", cleanTitle);
        body.put("type", "PDF");
        body.put("topicId", topicId);
        body.put("competencyId", competency);
        body.put("note", GeminiClient.text(note, 300));
        body.put("addedAt", System.currentTimeMillis());
        // putRecord adds the "file" object from the row saved above.
        return learning.putRecord(ClassRecordKind.RESOURCE, id, null, body, authorRole, authorId);
    }

    /** The uploaded file of a resource, for viewing; 404 when the resource has none. */
    @Transactional(readOnly = true)
    public ResourceFileEntity file(String resourceId) {
        if (resourceId == null || !CLIENT_ID.matcher(resourceId).matches()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found.");
        }
        return files.findByResourceId(resourceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found."));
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
        Map<String, ResourceFileRepository.TextView> texts = new HashMap<>();
        if (!withFile.isEmpty()) {
            files.findTextsByResourceIdIn(withFile).forEach(t -> texts.put(t.getResourceId(), t));
        }
        long readable = texts.values().stream().filter(t -> t.getText() != null && !t.getText().isBlank()).count();
        int perFile = readable == 0 ? 0 : (int) Math.max(800, maxChars / readable);
        Set<String> terms = terms(query);

        List<Material> out = new ArrayList<>();
        for (ObjectNode r : shared) {
            String id = r.path("id").asString("");
            ResourceFileRepository.TextView t = texts.get(id);
            String excerpt = t == null || t.getText() == null ? "" : excerpt(t.getText(), terms, perFile);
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

    record PdfText(int pages, String text) {
    }

    /** Reads the text of each page, pages separated by \f, whitespace tidied. */
    static PdfText readPdf(byte[] bytes) {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            int pages = doc.getNumberOfPages();
            if (pages == 0) {
                throw bad("That PDF has no pages.");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            StringBuilder text = new StringBuilder();
            int last = Math.min(pages, MAX_PAGES);
            for (int p = 1; p <= last && text.length() < MAX_TEXT_CHARS; p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String page;
                try {
                    page = tidy(stripper.getText(doc));
                } catch (IOException | RuntimeException ex) {
                    page = ""; // one broken page does not stop the rest
                }
                if (p > 1) {
                    text.append('\f');
                }
                text.append(page);
            }
            String all = text.length() > MAX_TEXT_CHARS ? text.substring(0, MAX_TEXT_CHARS) : text.toString();
            return new PdfText(pages, all.replace("\f", "").isBlank() ? "" : all);
        } catch (InvalidPasswordException ex) {
            throw bad("That PDF is password-protected. Remove the password and upload it again.");
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            log.info("Could not read an uploaded PDF: {}", ex.toString());
            throw bad("That file could not be opened as a PDF. It may be damaged.");
        }
    }

    /** Collapses runs of spaces and blank lines, and drops characters that are not text. */
    private static String tidy(String s) {
        return s.replace("\f", "\n")
                .replaceAll("[\\x00-\\x08\\x0B\\x0E-\\x1F]", "")
                .replaceAll("[ \\t\\u00A0]+", " ")
                .replaceAll(" ?\\R ?", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
    }

    static boolean isPdf(byte[] bytes) {
        // "%PDF-" may follow a few junk bytes; readers look within the first kilobyte.
        int limit = Math.min(bytes.length, 1024);
        byte[] magic = "%PDF-".getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i + magic.length <= limit; i++) {
            if (Arrays.equals(bytes, i, i + magic.length, magic, 0, magic.length)) {
                return true;
            }
        }
        return false;
    }

    /** A safe display name: no folders, no control characters, ends in .pdf. */
    private static String fileName(String original) {
        String name = original == null ? "" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"<>|*?:]", "").strip();
        if (name.isEmpty()) {
            name = "resource.pdf";
        }
        if (!name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            name = name + ".pdf";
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
