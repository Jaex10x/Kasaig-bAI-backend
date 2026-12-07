package com.csit321G3G4.ByteBusters.Kasalig_bAI.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/** Reading teacher uploads (PDF, Word, PowerPoint, text) and picking pages for the AI (no database needed). */
class ResourceFileServiceTest {

    /** A PDF with one line of text per page. */
    private static byte[] pdf(List<String> pages) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (String text : pages) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream s = new PDPageContentStream(doc, page)) {
                    s.beginText();
                    s.setFont(font, 12);
                    s.newLineAtOffset(72, 700);
                    s.showText(text);
                    s.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    /** A ZIP holding the given entries, as a .docx/.pptx is. */
    private static byte[] zip(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static byte[] docx() throws Exception {
        String body = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
                + "<w:p><w:r><w:t>Loops &amp; arrays</w:t></w:r></w:p>"
                + "<w:p><w:r><w:t xml:space=\"preserve\">A for loop </w:t></w:r><w:r><w:t>repeats.</w:t></w:r></w:p>"
                + "<w:p><w:r><w:br w:type=\"page\"/><w:t>Recursion calls itself</w:t></w:r></w:p>"
                + "</w:body></w:document>";
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("[Content_Types].xml", "<Types/>");
        entries.put("word/document.xml", body);
        return zip(entries);
    }

    private static byte[] pptx() throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("[Content_Types].xml", "<Types/>");
        entries.put("ppt/presentation.xml", "<p:presentation/>");
        // Stored out of order on purpose: slide 10 must come after slide 2.
        entries.put("ppt/slides/slide10.xml", "<p:sld><a:p><a:r><a:t>Tenth slide</a:t></a:r></a:p></p:sld>");
        entries.put("ppt/slides/slide1.xml", "<p:sld><a:p><a:r><a:t>Intro to SQL</a:t></a:r></a:p></p:sld>");
        entries.put("ppt/slides/slide2.xml", "<p:sld><a:p><a:r><a:t>SELECT &lt;columns&gt;</a:t></a:r></a:p></p:sld>");
        return zip(entries);
    }

    @Test
    void readsEveryPdfPageSeparately() throws Exception {
        byte[] bytes = pdf(List.of("Introduction to the course",
                "Factoring trinomials: find two numbers whose product is c and sum is b",
                "Quadratic formula and the discriminant"));
        assertTrue(DocumentReader.isPdf(bytes));

        DocumentReader.Document doc = DocumentReader.read(bytes, "handout.pdf");
        assertEquals(DocumentReader.Format.PDF, doc.format());
        assertEquals(3, doc.pages());
        String[] pages = doc.text().split("\f", -1);
        assertEquals(3, pages.length);
        assertTrue(pages[1].contains("Factoring trinomials"));
    }

    @Test
    void picksThePagesThatMatchTheMistakes() throws Exception {
        String text = DocumentReader.readPdf(pdf(List.of("Introduction to the course",
                "Factoring trinomials: find two numbers whose product is c and sum is b",
                "Quadratic formula and the discriminant"))).text();

        String excerpt = ResourceFileService.excerpt(text,
                ResourceFileService.terms("Factor the trinomial x^2 + 5x + 6. Which two numbers have product 6 and sum 5?"
                        + " factoring trinomials"),
                120);

        assertTrue(excerpt.startsWith("[Page 2]"), excerpt);
        assertTrue(excerpt.contains("product"));
        assertFalse(excerpt.contains("Introduction"));
    }

    @Test
    void withoutQueryWordsStartsAtTheFirstPage() throws Exception {
        String text = DocumentReader.readPdf(pdf(List.of("Page one text", "Page two text"))).text();
        assertTrue(ResourceFileService.excerpt(text, ResourceFileService.terms(""), 5000).startsWith("[Page 1]"));
    }

    @Test
    void readsWordDocumentsPageByPage() throws Exception {
        DocumentReader.Document doc = DocumentReader.read(docx(), "Week 3 notes.docx");
        assertEquals(DocumentReader.Format.DOCX, doc.format());
        String[] pages = doc.text().split("\f", -1);
        assertEquals(2, pages.length, doc.text());
        assertEquals("Loops & arrays\nA for loop repeats.", pages[0]);
        assertEquals("Recursion calls itself", pages[1]);
    }

    @Test
    void readsPowerPointSlidesInOrder() throws Exception {
        DocumentReader.Document doc = DocumentReader.read(pptx(), "lecture.pptx");
        assertEquals(DocumentReader.Format.PPTX, doc.format());
        assertEquals(3, doc.pages());
        assertEquals(List.of("Intro to SQL", "SELECT <columns>", "Tenth slide"), List.of(doc.text().split("\f", -1)));
    }

    @Test
    void readsTextFilesAndSplitsLongOnesIntoPages() {
        String line = "Binary search halves the range each step.\n";
        byte[] bytes = line.repeat(200).getBytes(StandardCharsets.UTF_8);
        DocumentReader.Document doc = DocumentReader.read(bytes, "notes.txt");
        assertEquals(DocumentReader.Format.TEXT, doc.format());
        assertTrue(doc.pages() > 1, "a long text file is split into pages");
        assertTrue(doc.text().startsWith("Binary search"));
    }

    @Test
    void acceptsOldOfficeFilesWithoutReadingThem() {
        byte[] ole = { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1, 0, 0 };
        DocumentReader.Document doc = DocumentReader.read(ole, "old handout.doc");
        assertEquals(DocumentReader.Format.DOC, doc.format());
        assertEquals("", doc.text());
        assertEquals(DocumentReader.Format.PPT, DocumentReader.read(ole, "slides.ppt").format());
        // Office saves a password-protected .docx in the same container.
        assertThrows(ResponseStatusException.class, () -> DocumentReader.read(ole, "locked.docx"));
    }

    @Test
    void rejectsFilesThatAreNotDocuments() throws Exception {
        byte[] html = "<html>hello</html>".getBytes(StandardCharsets.UTF_8);
        assertFalse(DocumentReader.isPdf(html));
        assertThrows(ResponseStatusException.class, () -> DocumentReader.read(html, "page.html"));
        // Renaming does not help: the bytes decide.
        assertThrows(ResponseStatusException.class, () -> DocumentReader.read(html, "page.pdf"));
        byte[] exe = { 'M', 'Z', 0, 0, 0 };
        assertThrows(ResponseStatusException.class, () -> DocumentReader.read(exe, "notes.txt"));
        byte[] otherZip = zip(Map.of("readme.txt", "hi"));
        assertThrows(ResponseStatusException.class, () -> DocumentReader.read(otherZip, "notes.docx"));
        byte[] broken = "%PDF-1.7 this is not really a pdf".getBytes(StandardCharsets.UTF_8);
        assertThrows(ResponseStatusException.class, () -> DocumentReader.read(broken, "broken.pdf"));
    }

    @Test
    void fileNamesEndInTheRealExtension() {
        assertEquals("Notes.docx", ResourceFileService.fileName("C:\\Users\\t\\Notes.docx", DocumentReader.Format.DOCX));
        assertEquals("Notes.pdf.docx", ResourceFileService.fileName("Notes.pdf", DocumentReader.Format.DOCX));
        assertEquals("readme.md", ResourceFileService.fileName("readme.md", DocumentReader.Format.TEXT));
        assertEquals("resource.pdf", ResourceFileService.fileName("", DocumentReader.Format.PDF));
    }

    @Test
    void piecesStayWellUnderOneMegabyte() {
        // Escaped by the MySQL client, a piece is at most twice its size: still under a 1 MB packet.
        assertTrue(2L * ResourceFileService.CHUNK_BYTES < 1024 * 1024);
    }
}
