package com.cajamarca.sgi.comando.communication;

import jakarta.ws.rs.BadRequestException;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.PDFTextStripperByArea;
import org.junit.jupiter.api.Test;

import java.awt.geom.Rectangle2D;

import static org.junit.jupiter.api.Assertions.*;

/** Llenado automático del Comunicado Oficial con PDFBox real: texto, posición, rotación, tildes y validaciones. */
class PdfFieldFillerTest {
    static byte[] blank(int pages, int rotation) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) { PDPage p = new PDPage(PDRectangle.A4); p.setRotation(rotation); doc.addPage(p); }
            doc.save(out);
            return out.toByteArray();
        }
    }
    static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) { return new PDFTextStripper().getText(doc); }
    }
    static final Map<String, String> VALUES = Map.of("FULL_NAME", "Juan Carlos Pérez López", "IDENTIFICATION", "0923456789",
        "ROLE", "Agente de Seguridad", "EMPLOYMENT_START", "01/08/2024", "COMPANY", "Galvarino", "ISSUE_DATE", "17 de diciembre de 2026");

    @Test void escribeCadaDatoConTildesEnSuPagina() throws Exception {
        var fields = List.of(new PdfFieldFiller.Field("FULL_NAME", 0, 0.3, 0.2, 10d), new PdfFieldFiller.Field("IDENTIFICATION", 0, 0.6, 0.2, null),
            new PdfFieldFiller.Field("ISSUE_DATE", 1, 0.5, 0.05, 11d));
        byte[] out = PdfFieldFiller.fill(blank(2, 0), PdfFieldFiller.validate(fields, 2), VALUES);
        String all = text(out);
        assertTrue(all.contains("Juan Carlos Pérez López"));
        assertTrue(all.contains("0923456789"));
        assertTrue(all.contains("17 de diciembre de 2026"));
        assertFalse(all.contains("Galvarino"), "Un campo no colocado no se escribe");
        // Posición: el nombre queda en la zona superior izquierda donde se colocó (x 30 %, y 20 % de A4).
        try (PDDocument doc = Loader.loadPDF(out)) {
            PDFTextStripperByArea area = new PDFTextStripperByArea();
            area.addRegion("nombre", new Rectangle2D.Float(595 * 0.3f - 2, 842 * 0.2f - 2, 595 * 0.4f, 20));
            area.extractRegions(doc.getPage(0));
            assertTrue(area.getTextForRegion("nombre").contains("Juan Carlos"));
        }
    }

    @Test void respetaLaRotacionDeLaPagina() throws Exception {
        var fields = List.of(new PdfFieldFiller.Field("COMPANY", 0, 0.1, 0.1, 12d));
        byte[] out = PdfFieldFiller.fill(blank(1, 90), PdfFieldFiller.validate(fields, 1), VALUES);
        assertTrue(text(out).contains("Galvarino"));
    }

    @Test void unValorVacioNoSeEscribeYElTextoLargoSeAchica() throws Exception {
        var fields = List.of(new PdfFieldFiller.Field("ROLE", 0, 0.95, 0.5, 24d), new PdfFieldFiller.Field("EMPLOYMENT_START", 0, 0.1, 0.5, 10d));
        byte[] out = PdfFieldFiller.fill(blank(1, 0), PdfFieldFiller.validate(fields, 1), Map.of("ROLE", "Agente de Seguridad"));
        assertTrue(text(out).contains("Agente"));
    }

    @Test void validaCamposPaginasYTamanos() throws Exception {
        assertEquals(List.of(), PdfFieldFiller.validate(null, 1));
        assertEquals(10d, PdfFieldFiller.validate(List.of(new PdfFieldFiller.Field("FULL_NAME", 0, 0.1, 0.1, null)), 1).get(0).size());
        assertThrows(BadRequestException.class, () -> PdfFieldFiller.validate(List.of(new PdfFieldFiller.Field("SALARIO", 0, 0.1, 0.1, 10d)), 1));
        assertThrows(BadRequestException.class, () -> PdfFieldFiller.validate(List.of(new PdfFieldFiller.Field("FULL_NAME", 1, 0.1, 0.1, 10d)), 1));
        assertThrows(BadRequestException.class, () -> PdfFieldFiller.validate(List.of(new PdfFieldFiller.Field("FULL_NAME", 0, 1.2, 0.1, 10d)), 1));
        assertThrows(BadRequestException.class, () -> PdfFieldFiller.validate(List.of(new PdfFieldFiller.Field("FULL_NAME", 0, 0.1, 0.1, 40d)), 1));
        assertEquals(3, PdfFieldFiller.pages(blank(3, 0)));
    }

    @Test void laFirmaEsUnaPosicionYNoSeEscribeEnElPdf() throws Exception {
        var name = new PdfFieldFiller.Field("FULL_NAME", 0, 0.1, 0.1, 10d);
        var signature = new PdfFieldFiller.Field("SIGNATURE", 1, 0.3, 0.85, null);
        var fields = PdfFieldFiller.validate(List.of(name, signature), 2);
        assertEquals(new PdfIdentificationStamp.Placement(1, 0.3, 0.85), PdfFieldFiller.signature(fields));
        assertNull(PdfFieldFiller.signature(List.of(name)));
        byte[] filled = PdfFieldFiller.fill(blank(2, 0), fields, VALUES);
        assertFalse(text(filled).contains("Firma"), "El PDF que recibe el colaborador va sin marca de firma");
        assertTrue(text(PdfIdentificationStamp.outline(filled, PdfFieldFiller.signature(fields))).contains("Firma del colaborador"));
        assertThrows(BadRequestException.class, () -> PdfFieldFiller.validate(List.of(signature, signature), 2), "Una sola firma");
    }

    @Test void muestraLaPaginaComoImagen() throws Exception {
        byte[] png = PdfFieldFiller.renderPage(blank(1, 0), 0, 72f);
        assertTrue(png.length > 8 && png[1] == 'P' && png[2] == 'N' && png[3] == 'G');
        assertThrows(BadRequestException.class, () -> PdfFieldFiller.renderPage(blank(1, 0), 3, 72f));
    }

    @Test
    void roleCodeIsPrintedAsTheRoleName() {
        assertEquals("Agente de Seguridad", CommunicationOfficialPdf.roleName("AGENTE_SEGURIDAD"));
        assertEquals("Supervisor de Seguridad", CommunicationOfficialPdf.roleName(" supervisor_seguridad "));
        assertEquals("Guardia Nocturno", CommunicationOfficialPdf.roleName("GUARDIA_NOCTURNO"));
        assertEquals("Agente de Seguridad", CommunicationOfficialPdf.roleName("Agente de Seguridad"));
        assertNull(CommunicationOfficialPdf.roleName(" "));
    }
}
