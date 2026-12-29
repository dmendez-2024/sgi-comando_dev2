package com.cajamarca.sgi.comando.communication;

import jakarta.ws.rs.BadRequestException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.util.Matrix;

/** Constancia visible de identidad; no representa una firma digital con certificado. */
final class PdfIdentificationStamp {
    private static final float PT_PER_MM = 72f / 25.4f;
    private static final float WIDTH = 65 * PT_PER_MM;
    private static final float HEIGHT = 15 * PT_PER_MM;
    private static final float MARGIN = 10 * PT_PER_MM;
    private static final Charset WIN_ANSI = Charset.forName("windows-1252");
    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private PdfIdentificationStamp() {}

    /**
     * Lugar elegido por quien firma: página desde 0; x, y = centro de la constancia como fracción (0..1) de la página
     * tal como se ve, desde la esquina superior izquierda (misma convención que PdfFieldFiller).
     */
    public record Placement(int page, double x, double y) {}

    static byte[] apply(byte[] original, String fullName, String identification, Instant at) {
        return apply(original, fullName, identification, at, null);
    }

    static byte[] apply(byte[] original, String fullName, String identification, Instant at, Placement placement) {
        try (PDDocument doc = Loader.loadPDF(original); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (doc.isEncrypted() || doc.getNumberOfPages() == 0)
                throw new BadRequestException("El PDF no admite la constancia de identificación");
            if (placement != null) return placed(doc, output, fullName, identification, at, placement);
            PDPage page = doc.getPage(doc.getNumberOfPages() - 1);
            int rotation = Math.floorMod(page.getRotation(), 360);
            if (rotation % 90 != 0) throw new BadRequestException("Rotación del PDF no compatible con la constancia");
            float pageWidth = rotation % 180 == 0 ? page.getCropBox().getWidth() : page.getCropBox().getHeight();
            float pageHeight = rotation % 180 == 0 ? page.getCropBox().getHeight() : page.getCropBox().getWidth();
            boolean fits = pageWidth >= WIDTH + 2 * MARGIN && pageHeight >= HEIGHT + 2 * MARGIN;
            boolean clear = false;
            if (fits) {
                BufferedImage rendered = new PDFRenderer(doc).renderImageWithDPI(doc.getNumberOfPages() - 1, 72);
                clear = isClear(rendered, pageWidth, pageHeight, pageWidth - MARGIN - WIDTH, MARGIN);
            }
            if (!clear) {
                // No se toca la última página original: la constancia va en una hoja nueva y limpia.
                PDRectangle size = page.getMediaBox();
                page = new PDPage(fits ? new PDRectangle(size.getWidth(), size.getHeight()) : PDRectangle.A4);
                rotation = fits ? rotation : 0;
                page.setRotation(rotation);
                doc.addPage(page);
                pageWidth = rotation % 180 == 0 ? page.getCropBox().getWidth() : page.getCropBox().getHeight();
            }
            float left = pageWidth - MARGIN - WIDTH;
            float bottom = MARGIN;

            String name = printable(fullName).trim().replaceAll("\\s+", " ");
            String ci = printable(identification).trim();
            if (name.isEmpty() || ci.isEmpty()) throw new BadRequestException("Faltan los datos de identificación");
            List<String> nameLines = nameLines(name);
            String date = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm 'GMT-5'")
                .withZone(ZoneId.of("America/Guayaquil")).format(at);
            float right = left + WIDTH;
            try (PDPageContentStream stream = new PDPageContentStream(doc, page,
                    PDPageContentStream.AppendMode.APPEND, true, true)) {
                stream.saveGraphicsState();
                stream.transform(rotationMatrix(rotation, page.getCropBox().getWidth(), page.getCropBox().getHeight(),
                    page.getCropBox().getLowerLeftX(), page.getCropBox().getLowerLeftY()));
                float y = bottom + HEIGHT - 7;
                text(stream, REGULAR, 7, right, y, "Firmado por:");
                for (String line : nameLines) { y -= 8; text(stream, BOLD, 8, right, y, line); }
                y -= 8;
                text(stream, REGULAR, 7, right, y, "C.I.: " + ci);
                y -= 8;
                text(stream, REGULAR, 7, right, y, date);
                stream.restoreGraphicsState();
            }
            doc.save(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new BadRequestException("No se pudo generar la constancia del PDF");
        }
    }

    /** Constancia centrada donde tocó quien firma, sin salirse de la hoja; el texto va centrado. */
    private static byte[] placed(PDDocument doc, ByteArrayOutputStream output, String fullName, String identification,
                                 Instant at, Placement placement) throws IOException {
        if (placement.page() < 0 || placement.page() >= doc.getNumberOfPages())
            throw new BadRequestException("La página de la firma no existe en el PDF");
        if (!(placement.x() >= 0 && placement.x() <= 1 && placement.y() >= 0 && placement.y() <= 1))
            throw new BadRequestException("La posición de la firma está fuera de la página");
        PDPage page = doc.getPage(placement.page());
        int rotation = Math.floorMod(page.getRotation(), 360);
        if (rotation % 90 != 0) throw new BadRequestException("Rotación del PDF no compatible con la constancia");
        float pageWidth = rotation % 180 == 0 ? page.getCropBox().getWidth() : page.getCropBox().getHeight();
        float pageHeight = rotation % 180 == 0 ? page.getCropBox().getHeight() : page.getCropBox().getWidth();
        if (pageWidth < WIDTH || pageHeight < HEIGHT) throw new BadRequestException("La hoja es demasiado pequeña para la constancia");
        float left = clamp((float) (placement.x() * pageWidth) - WIDTH / 2, 0, pageWidth - WIDTH);
        float bottom = clamp(pageHeight - (float) (placement.y() * pageHeight) - HEIGHT / 2, 0, pageHeight - HEIGHT);

        String name = printable(fullName).trim().replaceAll("\\s+", " ");
        String ci = printable(identification).trim();
        if (name.isEmpty() || ci.isEmpty()) throw new BadRequestException("Faltan los datos de identificación");
        List<String> lines = new ArrayList<>();
        lines.add("Firmado por:");
        lines.addAll(nameLines(name));
        lines.add("C.I.: " + ci);
        lines.add(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm 'GMT-5'").withZone(ZoneId.of("America/Guayaquil")).format(at));
        float center = left + WIDTH / 2;
        try (PDPageContentStream stream = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            stream.saveGraphicsState();
            stream.transform(rotationMatrix(rotation, page.getCropBox().getWidth(), page.getCropBox().getHeight(),
                page.getCropBox().getLowerLeftX(), page.getCropBox().getLowerLeftY()));
            // Bloque de texto centrado en vertical dentro de la caja de la constancia.
            float y = bottom + HEIGHT / 2 + (lines.size() * 8f) / 2 - 7;
            for (int i = 0; i < lines.size(); i++) {
                boolean isName = i > 0 && i < lines.size() - 2;
                PDType1Font font = isName ? BOLD : REGULAR;
                int size = isName ? 8 : 7;
                String value = lines.get(i);
                if (width(font, size, value) > WIDTH) throw new BadRequestException("Los datos no caben en la constancia");
                stream.beginText();
                stream.setFont(font, size);
                stream.newLineAtOffset(center - width(font, size, value) / 2, y);
                stream.showText(value);
                stream.endText();
                y -= 8;
            }
            stream.restoreGraphicsState();
        }
        doc.save(output);
        return output.toByteArray();
    }

    /** Vista previa: recuadro vacío donde quedará la constancia (misma caja que {@link #placed}). */
    static byte[] outline(byte[] pdf, Placement placement) {
        try (PDDocument doc = Loader.loadPDF(pdf); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDPage page = doc.getPage(placement.page());
            int rotation = Math.floorMod(page.getRotation(), 360);
            if (rotation % 90 != 0) throw new BadRequestException("Rotación del PDF no compatible con la constancia");
            float pageWidth = rotation % 180 == 0 ? page.getCropBox().getWidth() : page.getCropBox().getHeight();
            float pageHeight = rotation % 180 == 0 ? page.getCropBox().getHeight() : page.getCropBox().getWidth();
            if (pageWidth < WIDTH || pageHeight < HEIGHT) throw new BadRequestException("La hoja es demasiado pequeña para la constancia");
            float left = clamp((float) (placement.x() * pageWidth) - WIDTH / 2, 0, pageWidth - WIDTH);
            float bottom = clamp(pageHeight - (float) (placement.y() * pageHeight) - HEIGHT / 2, 0, pageHeight - HEIGHT);
            String label = "Firma del colaborador";
            try (PDPageContentStream stream = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                stream.saveGraphicsState();
                stream.transform(rotationMatrix(rotation, page.getCropBox().getWidth(), page.getCropBox().getHeight(),
                    page.getCropBox().getLowerLeftX(), page.getCropBox().getLowerLeftY()));
                stream.setLineWidth(0.75f);
                stream.setLineDashPattern(new float[] {3, 2}, 0);
                stream.addRect(left, bottom, WIDTH, HEIGHT);
                stream.stroke();
                stream.beginText();
                stream.setFont(REGULAR, 8);
                stream.newLineAtOffset(left + (WIDTH - width(REGULAR, 8, label)) / 2, bottom + HEIGHT / 2 - 3);
                stream.showText(label);
                stream.endText();
                stream.restoreGraphicsState();
            }
            doc.save(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new BadRequestException("No se pudo mostrar la posición de la firma");
        }
    }

    private static float clamp(float value, float min, float max) { return Math.max(min, Math.min(max, value)); }

    private static List<String> nameLines(String name) throws IOException {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : name.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (BOLD.getStringWidth(next) * 8 / 1000f <= WIDTH) line = new StringBuilder(next);
            else {
                if (line.isEmpty()) throw new BadRequestException("El nombre no cabe en la constancia");
                lines.add(line.toString());
                line = new StringBuilder(word);
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        if (lines.size() > 2 || lines.stream().anyMatch(s -> width(BOLD, 8, s) > WIDTH))
            throw new BadRequestException("El nombre no cabe en la constancia");
        return lines;
    }

    private static void text(PDPageContentStream stream, PDType1Font font, int size,
                             float right, float y, String value) throws IOException {
        if (width(font, size, value) > WIDTH) throw new BadRequestException("Los datos no caben en la constancia");
        stream.beginText();
        stream.setFont(font, size);
        stream.newLineAtOffset(right - width(font, size, value), y);
        stream.showText(value);
        stream.endText();
    }

    private static float width(PDType1Font font, int size, String value) {
        try { return font.getStringWidth(value) * size / 1000f; }
        catch (IOException e) { throw new BadRequestException("Los datos no pueden imprimirse en la constancia"); }
    }

    private static String printable(String value) {
        if (value == null) return "";
        return new String(value.replace('\n', ' ').replace('\r', ' ').getBytes(WIN_ANSI), WIN_ANSI);
    }

    private static boolean isClear(BufferedImage image, float pageWidth, float pageHeight,
                                   float left, float bottom) {
        int x0 = Math.max(0, (int) Math.floor(left * image.getWidth() / pageWidth));
        int x1 = Math.min(image.getWidth(), (int) Math.ceil((left + WIDTH) * image.getWidth() / pageWidth));
        int y0 = Math.max(0, (int) Math.floor((pageHeight - bottom - HEIGHT) * image.getHeight() / pageHeight));
        int y1 = Math.min(image.getHeight(), (int) Math.ceil((pageHeight - bottom) * image.getHeight() / pageHeight));
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            int rgb = image.getRGB(x, y);
            if (((rgb >> 16) & 255) < 248 || ((rgb >> 8) & 255) < 248 || (rgb & 255) < 248) return false;
        }
        return true;
    }

    /** Lleva el dibujo a la página tal como se ve (también la usa PdfFieldFiller). */
    static Matrix rotationMatrix(int degrees, float w, float h, float x, float y) {
        return switch (degrees) {
            case 90 -> new Matrix(0, 1, -1, 0, x + w, y);
            case 180 -> new Matrix(-1, 0, 0, -1, x + w, y + h);
            case 270 -> new Matrix(0, -1, 1, 0, x, y + h);
            default -> new Matrix(1, 0, 0, 1, x, y);
        };
    }
}
