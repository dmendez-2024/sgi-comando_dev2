package com.cajamarca.sgi.comando.communication;

import jakarta.ws.rs.BadRequestException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.*;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * Llenado automático del Comunicado Oficial: escribe los datos del colaborador en las posiciones que el usuario eligió
 * sobre el PDF. Las posiciones son fracciones (0 a 1) de la página tal como se ve (con su rotación), medidas desde la
 * esquina superior izquierda; así sirven igual para la imagen del visor y para el PDF.
 */
public final class PdfFieldFiller {
    private PdfFieldFiller() {}

    /** Campos disponibles en Comando (los nombres y apellidos por separado esperan a SIC: DHO). */
    static final List<String> FIELDS = List.of("FULL_NAME", "IDENTIFICATION", "ROLE", "EMPLOYMENT_START", "COMPANY", "ISSUE_DATE", "SIGNATURE");
    /**
     * Lugar de la firma: no es un dato que se escriba en el PDF. Viaja a SGI Operador (signaturePosition) y ahí se estampa
     * la constancia al firmar. A diferencia de los demás campos, x, y son el centro de la caja (PdfIdentificationStamp).
     */
    static final String SIGNATURE = "SIGNATURE";
    static final int MAX_FIELDS = 40, MAX_PAGES = 50;
    static final double MIN_SIZE = 6, MAX_SIZE = 24, DEFAULT_SIZE = 10;
    private static final Charset WIN_ANSI = Charset.forName("windows-1252");
    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    /** Un dato sobre el PDF. page: desde 0; x, y: esquina superior izquierda del texto; size: tamaño de letra en puntos. */
    public record Field(String field, int page, double x, double y, Double size) {}

    /** Revisa los campos contra el PDF y los devuelve normalizados (tamaño por defecto, coordenadas dentro de la página). */
    static List<Field> validate(List<Field> fields, int pages) {
        if (fields == null || fields.isEmpty()) return List.of();
        if (fields.size() > MAX_FIELDS) throw new BadRequestException("Se admiten hasta " + MAX_FIELDS + " campos en el documento.");
        List<Field> out = new ArrayList<>();
        for (Field f : fields) {
            if (f == null || f.field() == null || !FIELDS.contains(f.field())) throw new BadRequestException("Campo del documento no válido.");
            if (f.page() < 0 || f.page() >= pages) throw new BadRequestException("Un campo está en una página que el PDF no tiene.");
            if (!(f.x() >= 0 && f.x() <= 1 && f.y() >= 0 && f.y() <= 1)) throw new BadRequestException("Un campo está fuera de la página.");
            double size = f.size() == null ? DEFAULT_SIZE : f.size();
            if (!(size >= MIN_SIZE && size <= MAX_SIZE)) throw new BadRequestException("El tamaño de letra debe estar entre 6 y 24.");
            out.add(new Field(f.field(), f.page(), f.x(), f.y(), size));
        }
        if (out.stream().filter(f -> SIGNATURE.equals(f.field())).count() > 1)
            throw new BadRequestException("El documento admite una sola posición de firma.");
        return out;
    }

    /** Posición de la firma entre los campos; null si no se colocó. */
    static PdfIdentificationStamp.Placement signature(List<Field> fields) {
        return fields.stream().filter(f -> SIGNATURE.equals(f.field())).findFirst()
            .map(f -> new PdfIdentificationStamp.Placement(f.page(), f.x(), f.y())).orElse(null);
    }

    static int pages(byte[] pdf) {
        try (PDDocument doc = load(pdf)) { return doc.getNumberOfPages(); }
        catch (IOException e) { throw new BadRequestException("No se pudo leer el PDF."); }
    }

    /** Página como imagen PNG para el visor (con su rotación, como se ve). */
    static byte[] renderPage(byte[] pdf, int page, float dpi) {
        try (PDDocument doc = load(pdf); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (page < 0 || page >= doc.getNumberOfPages()) throw new BadRequestException("Página no válida.");
            BufferedImage image = new PDFRenderer(doc).renderImageWithDPI(page, dpi);
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BadRequestException("No se pudo mostrar la página del PDF.");
        }
    }

    /** Escribe cada valor en su posición. Un valor vacío no se escribe; el texto que no cabe se achica hasta 6 pt. */
    static byte[] fill(byte[] pdf, List<Field> fields, Map<String, String> values) {
        try (PDDocument doc = load(pdf); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (Field f : fields) {
                if (SIGNATURE.equals(f.field())) continue;
                String value = printable(values.get(f.field()));
                if (value.isBlank() || f.page() >= doc.getNumberOfPages()) continue;
                PDPage page = doc.getPage(f.page());
                int rotation = Math.floorMod(page.getRotation(), 360);
                if (rotation % 90 != 0) throw new BadRequestException("Rotación del PDF no compatible con el llenado automático.");
                float w = rotation % 180 == 0 ? page.getCropBox().getWidth() : page.getCropBox().getHeight();
                float h = rotation % 180 == 0 ? page.getCropBox().getHeight() : page.getCropBox().getWidth();
                float x = (float) (f.x() * w);
                float size = (float) (f.size() == null ? DEFAULT_SIZE : f.size().doubleValue());
                float available = Math.max(1, w - x - 4);
                while (size > MIN_SIZE && width(value, size) > available) size -= 0.5f;
                // y es el borde superior del texto: la línea base queda un tamaño de letra más abajo.
                float baseline = h - (float) (f.y() * h) - size;
                try (PDPageContentStream stream = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                    stream.saveGraphicsState();
                    stream.transform(PdfIdentificationStamp.rotationMatrix(rotation, page.getCropBox().getWidth(), page.getCropBox().getHeight(),
                        page.getCropBox().getLowerLeftX(), page.getCropBox().getLowerLeftY()));
                    stream.beginText();
                    stream.setFont(FONT, size);
                    stream.newLineAtOffset(x, baseline);
                    stream.showText(value);
                    stream.endText();
                    stream.restoreGraphicsState();
                }
            }
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BadRequestException("No se pudo generar el PDF del colaborador.");
        }
    }

    private static PDDocument load(byte[] pdf) throws IOException {
        PDDocument doc = Loader.loadPDF(pdf);
        if (doc.isEncrypted()) { doc.close(); throw new BadRequestException("El PDF está protegido y no admite el llenado automático."); }
        if (doc.getNumberOfPages() == 0 || doc.getNumberOfPages() > MAX_PAGES) {
            doc.close();
            throw new BadRequestException("El PDF debe tener entre 1 y " + MAX_PAGES + " páginas para el llenado automático.");
        }
        return doc;
    }

    private static float width(String value, float size) {
        try { return FONT.getStringWidth(value) * size / 1000f; }
        catch (IOException e) { return Float.MAX_VALUE; }
    }

    /** Solo caracteres que la fuente estándar puede escribir (tildes y ñ incluidas); el resto se reemplaza. */
    static String printable(String value) {
        if (value == null) return "";
        return new String(value.replace('\n', ' ').replace('\r', ' ').getBytes(WIN_ANSI), WIN_ANSI).trim();
    }
}
