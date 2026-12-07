package com.csit321G3G4.ByteBusters.Kasalig_bAI.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Recognises the documents teachers may upload to the resource library (PDF, Word, PowerPoint,
 * plain text) and reads their text, pages separated by a form feed (\f) so a page number can be
 * worked out again.
 *
 * The type is decided from the file's bytes, never from the name or the browser's content type
 * alone, so a renamed file cannot pass for something it is not. Word and PowerPoint files are
 * read without Apache POI: a .docx/.pptx is a ZIP of XML, and only its text runs are needed.
 * The older binary .doc/.ppt files are accepted and shared, but their text is not read.
 */
final class DocumentReader {

    private static final Logger log = LoggerFactory.getLogger(DocumentReader.class);

    /** Text kept per file; a long textbook is cut here (the AI only ever reads a few pages). */
    static final int MAX_TEXT_CHARS = 600_000;
    static final int MAX_PAGES = 1000;
    /** Size of a "page" when a text file has no page breaks of its own. */
    private static final int TEXT_PAGE_CHARS = 3000;
    /** Most a single XML part of a .docx/.pptx may unpack to (guards against ZIP bombs). */
    private static final long MAX_XML_BYTES = 40L * 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 5000;

    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ZIP_MAGIC = { 'P', 'K', 3, 4 };
    private static final byte[] OLE_MAGIC = { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A,
            (byte) 0xE1 };

    /** Every kind of file the library accepts. */
    enum Format {
        PDF("PDF", "application/pdf", true, ".pdf"),
        DOCX("Word", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", false, ".docx"),
        DOC("Word", "application/msword", false, ".doc"),
        PPTX("PowerPoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation", false, ".pptx"),
        PPT("PowerPoint", "application/vnd.ms-powerpoint", false, ".ppt"),
        TEXT("Text", "text/plain;charset=UTF-8", true, ".txt", ".md");

        /** What the teacher and student pages call it. */
        final String label;
        final String contentType;
        /** Whether a browser shows it in a tab (otherwise it is downloaded). */
        final boolean viewable;
        /** Accepted name endings; the first is added to a name that has none of them. */
        final List<String> extensions;

        Format(String label, String contentType, boolean viewable, String... extensions) {
            this.label = label;
            this.contentType = contentType;
            this.viewable = viewable;
            this.extensions = List.of(extensions);
        }

        /** The format stored under a content type; PDF for anything unknown (every older upload is one). */
        static Format ofContentType(String contentType) {
            if (contentType != null) {
                for (Format f : values()) {
                    if (f.contentType.equalsIgnoreCase(contentType)) {
                        return f;
                    }
                }
            }
            return PDF;
        }
    }

    /** What was read: the format, how many pages it has (0 when unknown) and its text. */
    record Document(Format format, int pages, String text) {
    }

    private DocumentReader() {
    }

    /* ============================== DETECTING ============================== */

    static final String UNSUPPORTED = "Upload a PDF, Word (.docx, .doc), PowerPoint (.pptx, .ppt) or text (.txt) file.";

    /** The format of an uploaded file, from its bytes (and its name, where the bytes cannot tell). */
    static Format detect(byte[] bytes, String fileName) {
        String ext = extension(fileName);
        if (isPdf(bytes)) {
            return Format.PDF;
        }
        if (startsWith(bytes, ZIP_MAGIC)) {
            Set<String> names = zipEntryNames(bytes);
            if (names.contains("word/document.xml")) {
                return Format.DOCX;
            }
            if (names.contains("ppt/presentation.xml")) {
                return Format.PPTX;
            }
            throw bad(UNSUPPORTED);
        }
        if (startsWith(bytes, OLE_MAGIC)) {
            // An old binary Office file; the name says which (the container is the same).
            switch (ext) {
                case ".doc", ".dot":
                    return Format.DOC;
                case ".ppt", ".pps", ".pot":
                    return Format.PPT;
                case ".docx", ".pptx":
                    // Office wraps a password-protected .docx/.pptx in this container.
                    throw bad("That document is password-protected. Remove the password and upload it again.");
                default:
                    throw bad(UNSUPPORTED);
            }
        }
        if ((ext.equals(".txt") || ext.equals(".md")) && looksLikeText(bytes)) {
            return Format.TEXT;
        }
        throw bad(UNSUPPORTED);
    }

    static boolean isPdf(byte[] bytes) {
        // "%PDF-" may follow a few junk bytes; readers look within the first kilobyte.
        int limit = Math.min(bytes.length, 1024);
        for (int i = 0; i + PDF_MAGIC.length <= limit; i++) {
            if (Arrays.equals(bytes, i, i + PDF_MAGIC.length, PDF_MAGIC, 0, PDF_MAGIC.length)) {
                return true;
            }
        }
        return false;
    }

    /* ============================== READING ============================== */

    /** Detects the format and reads the text. Throws a 400 with a message for the teacher when it cannot. */
    static Document read(byte[] bytes, String fileName) {
        Format format = detect(bytes, fileName);
        return switch (format) {
            case PDF -> readPdf(bytes);
            case DOCX -> readDocx(bytes);
            case PPTX -> readPptx(bytes);
            case TEXT -> readText(bytes);
            // The older binary formats are shared as they are; the AI cannot read them.
            case DOC, PPT -> new Document(format, 0, "");
        };
    }

    /** Reads the text of each page, pages separated by \f, whitespace tidied. */
    static Document readPdf(byte[] bytes) {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            int pages = doc.getNumberOfPages();
            if (pages == 0) {
                throw bad("That PDF has no pages.");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            List<String> out = new ArrayList<>();
            int chars = 0;
            int last = Math.min(pages, MAX_PAGES);
            for (int p = 1; p <= last && chars < MAX_TEXT_CHARS; p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String page;
                try {
                    page = stripper.getText(doc);
                } catch (IOException | RuntimeException ex) {
                    page = ""; // one broken page does not stop the rest
                }
                out.add(page);
                chars += page.length();
            }
            return new Document(Format.PDF, pages, join(out));
        } catch (InvalidPasswordException ex) {
            throw bad("That PDF is password-protected. Remove the password and upload it again.");
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            log.info("Could not read an uploaded PDF: {}", ex.toString());
            throw bad("That file could not be opened as a PDF. It may be damaged.");
        }
    }

    private static final Pattern XML_TOKEN = Pattern.compile("<(/?)([A-Za-z][\\w:.-]*)([^>]*?)(/?)>|([^<]+)");
    private static final Pattern APP_PAGES = Pattern.compile("<(?:\\w+:)?Pages>(\\d+)</(?:\\w+:)?Pages>");
    private static final Pattern SLIDE = Pattern.compile("ppt/slides/slide(\\d+)\\.xml");

    /**
     * A Word document's text. Pages follow the page breaks Word saved the last time it laid the
     * document out (or, without those, the manual page breaks), so excerpts can name a page.
     */
    static Document readDocx(byte[] bytes) {
        TreeMap<String, String> parts = zipParts(bytes, name -> name.equals("word/document.xml") || name.equals("docProps/app.xml"));
        String xml = parts.get("word/document.xml");
        if (xml == null) {
            throw bad("That Word document could not be opened. It may be damaged.");
        }
        boolean rendered = xml.contains("lastRenderedPageBreak");
        List<String> pages = new ArrayList<>();
        StringBuilder page = new StringBuilder();
        boolean inText = false;
        Matcher m = XML_TOKEN.matcher(xml);
        while (m.find()) {
            if (m.group(5) != null) {
                if (inText) {
                    page.append(unescape(m.group(5)));
                }
                continue;
            }
            boolean closing = !m.group(1).isEmpty();
            boolean selfClosing = !m.group(4).isEmpty();
            switch (m.group(2)) {
                case "w:t" -> inText = !closing && !selfClosing;
                case "w:p" -> {
                    if (closing) {
                        page.append('\n');
                    }
                }
                case "w:tab" -> page.append(' ');
                case "w:br", "w:cr" -> {
                    if (!rendered && m.group(3).contains("w:type=\"page\"")) {
                        pages.add(page.toString());
                        page.setLength(0);
                    } else {
                        page.append('\n');
                    }
                }
                case "w:lastRenderedPageBreak" -> {
                    if (rendered && !page.toString().isBlank()) {
                        pages.add(page.toString());
                        page.setLength(0);
                    }
                }
                default -> {
                }
            }
        }
        pages.add(page.toString());

        int pageCount = pages.size();
        String app = parts.get("docProps/app.xml");
        if (app != null) {
            Matcher p = APP_PAGES.matcher(app);
            if (p.find()) {
                pageCount = Math.max(1, Integer.parseInt(p.group(1)));
            }
        }
        return new Document(Format.DOCX, pageCount, join(pages));
    }

    /** A PowerPoint deck's text, one page per slide. */
    static Document readPptx(byte[] bytes) {
        TreeMap<String, String> parts = zipParts(bytes, name -> SLIDE.matcher(name).matches());
        // slide2.xml before slide10.xml.
        TreeMap<Integer, String> slides = new TreeMap<>();
        parts.forEach((name, xml) -> {
            Matcher n = SLIDE.matcher(name);
            if (n.matches()) {
                slides.put(Integer.parseInt(n.group(1)), xml);
            }
        });
        if (slides.isEmpty()) {
            throw bad("That presentation has no slides.");
        }
        List<String> pages = new ArrayList<>();
        for (String xml : slides.values()) {
            StringBuilder page = new StringBuilder();
            boolean inText = false;
            Matcher m = XML_TOKEN.matcher(xml);
            while (m.find()) {
                if (m.group(5) != null) {
                    if (inText) {
                        page.append(unescape(m.group(5)));
                    }
                    continue;
                }
                boolean closing = !m.group(1).isEmpty();
                switch (m.group(2)) {
                    case "a:t" -> inText = !closing && m.group(4).isEmpty();
                    case "a:p" -> {
                        if (closing) {
                            page.append('\n');
                        }
                    }
                    case "a:br" -> page.append('\n');
                    default -> {
                    }
                }
            }
            pages.add(page.toString());
        }
        return new Document(Format.PPTX, slides.size(), join(pages));
    }

    /** A text file: its own page breaks, or a page every few thousand characters (at a line end). */
    static Document readText(byte[] bytes) {
        String text = decodeUtf8(bytes);
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        if (text.length() > MAX_TEXT_CHARS) {
            text = text.substring(0, MAX_TEXT_CHARS);
        }
        List<String> pages = new ArrayList<>();
        for (String part : text.split("\f", -1)) {
            int start = 0;
            while (part.length() - start > TEXT_PAGE_CHARS) {
                int cut = part.lastIndexOf('\n', start + TEXT_PAGE_CHARS);
                if (cut <= start) {
                    cut = start + TEXT_PAGE_CHARS;
                }
                pages.add(part.substring(start, cut));
                start = cut;
            }
            pages.add(part.substring(start));
        }
        return new Document(Format.TEXT, pages.size(), join(pages));
    }

    /* ============================== HELPERS ============================== */

    /** Tidies each page and joins them with \f, within the page and text limits; "" when there is no text at all. */
    private static String join(List<String> pages) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < pages.size() && i < MAX_PAGES && text.length() < MAX_TEXT_CHARS; i++) {
            if (i > 0) {
                text.append('\f');
            }
            text.append(tidy(pages.get(i)));
        }
        String all = text.length() > MAX_TEXT_CHARS ? text.substring(0, MAX_TEXT_CHARS) : text.toString();
        return all.replace("\f", "").isBlank() ? "" : all;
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

    /** The XML entities Office writes, and numeric character references. */
    private static String unescape(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            int semi = c == '&' ? s.indexOf(';', i) : -1;
            if (semi < 0 || semi - i > 10) {
                out.append(c);
                i++;
                continue;
            }
            String entity = s.substring(i + 1, semi);
            String value = switch (entity) {
                case "amp" -> "&";
                case "lt" -> "<";
                case "gt" -> ">";
                case "quot" -> "\"";
                case "apos" -> "'";
                default -> numericEntity(entity);
            };
            if (value == null) {
                out.append(c);
                i++;
            } else {
                out.append(value);
                i = semi + 1;
            }
        }
        return out.toString();
    }

    private static String numericEntity(String entity) {
        try {
            if (entity.startsWith("#x") || entity.startsWith("#X")) {
                return new String(Character.toChars(Integer.parseInt(entity.substring(2), 16)));
            }
            if (entity.startsWith("#")) {
                return new String(Character.toChars(Integer.parseInt(entity.substring(1))));
            }
        } catch (IllegalArgumentException ex) {
            // not a valid code point: keep the text as written
        }
        return null;
    }

    /** The names of the entries in a ZIP file; a 400 when it is not a readable ZIP. */
    private static Set<String> zipEntryNames(byte[] bytes) {
        Set<String> names = new java.util.HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null && names.size() < MAX_ZIP_ENTRIES) {
                names.add(e.getName());
            }
        } catch (IOException | RuntimeException ex) {
            throw bad("That file could not be opened. It may be damaged.");
        }
        return names;
    }

    /** The XML parts of a .docx/.pptx whose names match, as text. */
    private static TreeMap<String, String> zipParts(byte[] bytes, java.util.function.Predicate<String> wanted) {
        TreeMap<String, String> parts = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry e;
            int seen = 0;
            while ((e = zip.getNextEntry()) != null && seen++ < MAX_ZIP_ENTRIES) {
                if (!e.isDirectory() && wanted.test(e.getName())) {
                    parts.put(e.getName(), new String(readLimited(zip, MAX_XML_BYTES), StandardCharsets.UTF_8));
                }
            }
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            log.info("Could not read an uploaded Office file: {}", ex.toString());
            throw bad("That file could not be opened. It may be damaged.");
        }
        return parts;
    }

    private static byte[] readLimited(InputStream in, long limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > limit) {
                throw bad("That document has too much content to read. Split it into smaller files.");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /** No NUL bytes in the first 8 KB: a text file, not a renamed binary. */
    private static boolean looksLikeText(byte[] bytes) {
        int limit = Math.min(bytes.length, 8192);
        for (int i = 0; i < limit; i++) {
            if (bytes[i] == 0) {
                return false;
            }
        }
        return true;
    }

    /** UTF-8, with anything that is not valid UTF-8 replaced instead of failing. */
    private static String decodeUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (java.nio.charset.CharacterCodingException ex) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        return bytes.length >= prefix.length && Arrays.equals(bytes, 0, prefix.length, prefix, 0, prefix.length);
    }

    /** ".docx" for "Notes.DOCX"; "" without one. */
    static String extension(String fileName) {
        if (fileName == null) {
            return "";
        }
        String name = fileName.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot).toLowerCase(Locale.ROOT);
    }

    static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
