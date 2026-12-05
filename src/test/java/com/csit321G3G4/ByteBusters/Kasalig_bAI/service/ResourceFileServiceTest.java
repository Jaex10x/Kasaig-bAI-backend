package com.csit321G3G4.ByteBusters.Kasalig_bAI.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/** The PDF reading and page picking behind teacher uploads (no database needed). */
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

    @Test
    void readsEveryPageSeparately() throws Exception {
        byte[] bytes = pdf(List.of("Introduction to the course",
                "Factoring trinomials: find two numbers whose product is c and sum is b",
                "Quadratic formula and the discriminant"));
        assertTrue(ResourceFileService.isPdf(bytes));

        ResourceFileService.PdfText text = ResourceFileService.readPdf(bytes);
        assertEquals(3, text.pages());
        String[] pages = text.text().split("\f", -1);
        assertEquals(3, pages.length);
        assertTrue(pages[1].contains("Factoring trinomials"));
    }

    @Test
    void picksThePagesThatMatchTheMistakes() throws Exception {
        String text = ResourceFileService.readPdf(pdf(List.of("Introduction to the course",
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
        String text = ResourceFileService.readPdf(pdf(List.of("Page one text", "Page two text"))).text();
        assertTrue(ResourceFileService.excerpt(text, ResourceFileService.terms(""), 5000).startsWith("[Page 1]"));
    }

    @Test
    void rejectsFilesThatAreNotPdfs() {
        byte[] notPdf = "<html>hello</html>".getBytes(StandardCharsets.UTF_8);
        assertFalse(ResourceFileService.isPdf(notPdf));
        byte[] broken = "%PDF-1.7 this is not really a pdf".getBytes(StandardCharsets.UTF_8);
        assertThrows(ResponseStatusException.class, () -> ResourceFileService.readPdf(broken));
    }
}
