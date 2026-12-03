package com.cajamarca.sgi.comando.communication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class PdfIdentificationStampTest {
    @Test void stampsLastPageWithoutAddingPagesOrChangingPageSize() throws Exception {
        byte[] source = document(false);
        byte[] result = PdfIdentificationStamp.apply(source, "JUAN CARLOS PÉREZ LÓPEZ",
            "0912345678", Instant.parse("2026-12-03T15:30:00Z"));
        try (PDDocument pdf = Loader.loadPDF(result)) {
            assertEquals(2, pdf.getNumberOfPages());
            assertEquals(PDRectangle.A4.getWidth(), pdf.getPage(1).getMediaBox().getWidth());
            assertEquals(PDRectangle.A4.getHeight(), pdf.getPage(1).getMediaBox().getHeight());
            String text = new PDFTextStripper().getText(pdf);
            assertTrue(text.contains("JUAN CARLOS"));
            assertTrue(text.contains("0912345678"));
            assertTrue(text.contains("03/12/2026 10:30"));
            assertTrue(!text.contains("SHA-256 del PDF original"));
        }
    }

    @Test void addsPageWhenLastPageContainsContent() throws Exception {
        byte[] result = PdfIdentificationStamp.apply(document(true),
            "JUAN PÉREZ", "0912345678", Instant.now());
        try (PDDocument pdf = Loader.loadPDF(result)) {
            assertEquals(3, pdf.getNumberOfPages());
            PDFTextStripper reader = new PDFTextStripper();
            reader.setStartPage(2);
            reader.setEndPage(2);
            assertTrue(reader.getText(pdf).contains("Contenido original"));
            reader.setStartPage(3);
            reader.setEndPage(3);
            assertTrue(reader.getText(pdf).contains("JUAN"));
        }
    }

    private byte[] document(boolean occupied) throws Exception {
        try (PDDocument pdf = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            pdf.addPage(new PDPage(PDRectangle.A4));
            PDPage last = new PDPage(PDRectangle.A4);
            pdf.addPage(last);
            if (occupied) try (PDPageContentStream stream = new PDPageContentStream(pdf, last)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                stream.newLineAtOffset(420, 55);
                stream.showText("Contenido original");
                stream.endText();
            }
            pdf.save(out);
            return out.toByteArray();
        }
    }
}
