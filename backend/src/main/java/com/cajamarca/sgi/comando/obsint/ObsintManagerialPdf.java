package com.cajamarca.sgi.comando.obsint;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

/**
 * PDF del consolidado OBSINT con la línea gráfica de Reportería Ad-Hoc
 * (portada oscura, encabezado navy, tarjetas, tablas y pie de página).
 */
final class ObsintManagerialPdf {
    private static final float W = PDRectangle.A4.getWidth(), H = PDRectangle.A4.getHeight(), M = 32, CW = W - 2 * M;
    private static final float HEADER = 86, FOOTER = 48;
    private static final Color NAVY = new Color(0x081823), CARD = new Color(0x0F2633), TEAL = new Color(0x1F5766), TEAL_DEEP = new Color(0x163844);
    private static final Color CYAN = new Color(0x08C8E0), CYAN_INK = new Color(0x0E7C8C), WHITE = Color.WHITE, INK = new Color(0x081823);
    private static final Color MUTED = new Color(0x5C6E78), ON_DARK = new Color(0x9BB0BA), LINE = new Color(0xD5DEE4);
    private static final Color ROW = new Color(0xEFF4F8), TOTAL = new Color(0xE4EEF2), SOFT = new Color(0xF4F8FA);
    private static final float[] BARS = {0.38f, 0.50f, 0.44f, 0.66f, 0.52f, 0.74f, 0.58f, 0.86f, 0.70f, 0.95f, 0.80f};

    private final PDDocument doc = new PDDocument();
    private final PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private final PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private final ObsintManagerialMath.Report report;
    private final Instant generatedAt;
    private final int version;
    private final DateTimeFormatter clock;
    private final List<PDPage> pages = new ArrayList<>();
    private final PDImageXObject shield;
    private PDPageContentStream cs;
    private PDPage contents;
    private float y;
    private int pageResumen = 3, pageDetalle = 3, pageFailures = 3, pageIntegrity = 3;

    private ObsintManagerialPdf(ObsintManagerialMath.Report report, Instant generatedAt, int version) throws IOException {
        this.report = report;
        this.generatedAt = generatedAt;
        this.version = version;
        this.clock = DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm", Locale.forLanguageTag("es-EC")).withZone(zone());
        this.shield = shield();
    }

    static byte[] render(ObsintManagerialMath.Report report, Instant generatedAt, int version) {
        try {
            ObsintManagerialPdf pdf = new ObsintManagerialPdf(report, generatedAt, version);
            try (pdf.doc) { return pdf.draw(); }
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private byte[] draw() throws IOException {
        PDDocumentInformation info = doc.getDocumentInformation();
        info.setTitle("SGI Comando | Reportería OBSINT | " + title());
        info.setAuthor("SGI Comando");
        cover();
        contents = blank();
        executive();
        points();
        failures();
        integrity();
        if (cs != null) cs.close();
        paintContents();
        footers();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.save(out);
        return out.toByteArray();
    }

    private void cover() throws IOException {
        PDPage page = blank();
        cs = new PDPageContentStream(doc, page);
        rect(0, 0, W, H, NAVY);
        if (shield != null) cs.drawImage(shield, M, H - 74, 34, 40);
        text("CAJAMARCA  |  SGI COMANDO", bold, 11, M + 46, H - 46, WHITE);
        text("Reportería OBSINT", regular, 9, M + 46, H - 62, ON_DARK);
        pill(weekly() ? "SEMANAL" : "MENSUAL", W - M - 108, H - 62, 108, 22);
        bars();
        rect(M, 392, 36, 3, CYAN);
        text("INFORME GERENCIAL OBSINT", bold, 9, M, 372, CYAN);
        text(title(), bold, 26, M, 338, WHITE);
        text(report.scope().label(), bold, 18, M, 310, WHITE);
        text("Verificaciones, cumplimiento e incumplimientos", regular, 11, M, 286, ON_DARK);
        round(M, 188, CW, 78, 8, CARD);
        float col = CW / 3f;
        meta(M + 16, 242, "PERÍODO OPERATIVO", range());
        meta(M + col + 8, 242, "CORTE", cut());
        meta(M + 2 * col, 242, "TIPO / VERSIÓN", code() + "  ·  v" + version);
        text(place(), regular, 10, M, 156, ON_DARK);
        text("Cada tarea respondida cuenta una vez, según su fecha de respuesta.", regular, 9, M, 140, ON_DARK);
        cs.close();
        cs = null;
    }

    private void executive() throws IOException {
        contentPage();
        pageResumen = pages.size();
        heading("Resumen ejecutivo", rangeLong() + "  ·  " + report.scope().label());
        hero();
        cards();
        y -= 8;
        text(report.focus(), regular, 10, M, y, INK);
        y -= 16;
        if (report.averageSeconds() != null) {
            int seconds = report.averageSeconds();
            text("Tiempo promedio de revisión  " + (seconds / 60) + ":" + String.format(Locale.ROOT, "%02d", seconds % 60) + " min", regular, 9, M, y, MUTED);
            y -= 16;
        }
    }

    private void points() throws IOException {
        ensure(88);
        pageDetalle = pages.size();
        section("02", "Desempeño por cliente y punto");
        text("Una fila por punto. Sin verificaciones: el punto está en el ámbito y no tuvo respuestas en el corte.", regular, 8, M, y, MUTED);
        y -= 16;
        String[] heads = {"Cliente", "Punto", "Ejecutadas", "Cumplidas", "Incumplidas", "Inciertas", "Cumplimiento"};
        float[] cols = {108, 112, 58, 54, 62, 54, CW - 448};
        tableHead(heads, cols);
        ObsintManagerialMath.Totals totals = report.totals();
        List<ObsintManagerialMath.PointLine> lines = report.points();
        if (lines.isEmpty()) {
            band(M, y - 24, CW, 24, WHITE);
            text("Sin puntos en el ámbito.", regular, 8, M + 8, y - 16, MUTED);
            y -= 24;
        }
        for (int i = 0; i < lines.size(); i++) {
            if (ensure(24)) tableHead(heads, cols);
            ObsintManagerialMath.PointLine line = lines.get(i);
            if (i % 2 == 1) band(M, y - 24, CW, 24, ROW);
            cell(line.client(), M + 6, y - 16, cols[0] - 10, bold, 8, INK);
            cell(line.point(), M + cols[0] + 4, y - 16, cols[1] - 8, regular, 8, INK);
            number(String.valueOf(line.executed()), M + cols[0] + cols[1], cols[2], y - 16);
            number(String.valueOf(line.yes()), M + cols[0] + cols[1] + cols[2], cols[3], y - 16);
            number(String.valueOf(line.no()), M + cols[0] + cols[1] + cols[2] + cols[3], cols[4], y - 16);
            number(String.valueOf(line.uncertain()), M + cols[0] + cols[1] + cols[2] + cols[3] + cols[4], cols[5], y - 16);
            number(ObsintManagerialMath.percentLabel(line.compliance()), M + CW - cols[6], cols[6], y - 16);
            y -= 24;
        }
        if (ensure(26)) tableHead(heads, cols);
        band(M, y - 26, CW, 26, TOTAL);
        text("Total", bold, 8, M + 6, y - 17, INK);
        numberBold(String.valueOf(totals.executed()), M + cols[0] + cols[1], cols[2], y - 17);
        numberBold(String.valueOf(totals.yes()), M + cols[0] + cols[1] + cols[2], cols[3], y - 17);
        numberBold(String.valueOf(totals.no()), M + cols[0] + cols[1] + cols[2] + cols[3], cols[4], y - 17);
        numberBold(String.valueOf(totals.uncertain()), M + cols[0] + cols[1] + cols[2] + cols[3] + cols[4], cols[5], y - 17);
        numberBold(ObsintManagerialMath.percentLabel(totals.compliance()), M + CW - cols[6], cols[6], y - 17);
        y -= 40;
    }

    private void failures() throws IOException {
        ensure(78);
        pageFailures = pages.size();
        section("03", "Incumplimientos");
        text("Decisiones No, de la más reciente a la más antigua. Una tarea con varias evidencias cuenta una sola vez.", regular, 8, M, y, MUTED);
        y -= 16;
        String[] heads = {"Fecha", "Punto", "Consigna", "Evidencia"};
        float[] cols = {92, 120, 175, CW - 387};
        tableHead(heads, cols);
        List<ObsintManagerialMath.FailureLine> lines = report.failures();
        if (lines.isEmpty()) {
            band(M, y - 24, CW, 24, WHITE);
            text("No hay incumplimientos en el período.", regular, 8, M + 8, y - 16, MUTED);
            y -= 36;
            return;
        }
        int shown = Math.min(lines.size(), 80);
        for (int i = 0; i < shown; i++) {
            if (ensure(32)) tableHead(heads, cols);
            ObsintManagerialMath.FailureLine line = lines.get(i);
            if (i % 2 == 1) band(M, y - 32, CW, 32, ROW);
            cell(when(line.answeredAt()), M + 6, y - 14, cols[0] - 8, regular, 7, INK);
            cell(line.point(), M + cols[0] + 4, y - 13, cols[1] - 8, bold, 7.5f, INK);
            cell(line.client(), M + cols[0] + 4, y - 24, cols[1] - 8, regular, 7, MUTED);
            cell(line.code() + "  " + line.title(), M + cols[0] + cols[1] + 4, y - 13, cols[2] - 8, bold, 7.5f, INK);
            cell(line.observation(), M + cols[0] + cols[1] + 4, y - 24, cols[2] - 8, regular, 7, MUTED);
            cell(line.evidence(), M + cols[0] + cols[1] + cols[2] + 4, y - 18, cols[3] - 8, regular, 7, INK);
            y -= 32;
        }
        y -= 12;
        if (lines.size() > shown) {
            text("Se listan " + shown + " de " + lines.size() + " incumplimientos. El total del resumen incluye todos.", regular, 8, M, y, MUTED);
            y -= 16;
        }
    }

    private void integrity() throws IOException {
        ensure(120);
        pageIntegrity = pages.size();
        section("04", "Integridad y método");
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add("Fuente: respuestas OBSINT del " + rangeLong() + ", ámbito " + report.scope().label() + ". Corte de publicación " + cut() + ".");
        paragraphs.add("Cumplimiento = cumplidas / (cumplidas + incumplidas). Verificabilidad = (cumplidas + incumplidas) / ejecutadas. Incierto cuenta como ejecutada y no entra al cumplimiento.");
        paragraphs.add("N/A: denominador cero. Sin verificaciones: el ámbito no tuvo respuestas en el corte. El informe diario por punto sigue en Consola, OBSINT, Reportes.");
        paragraphs.addAll(report.notes());
        paragraphs.add("El título de la consigna es el vigente; el código es el que quedó guardado en la tarea respondida.");
        for (String paragraph : paragraphs) {
            List<String> lines = wrap(paragraph, regular, 8.5f, CW);
            if (ensure(lines.size() * 12f + 8)) pageIntegrity = Math.min(pageIntegrity, pages.size());
            for (String line : lines) { text(line, regular, 8.5f, M, y, MUTED); y -= 12; }
            y -= 6;
        }
    }

    private void paintContents() throws IOException {
        cs = new PDPageContentStream(doc, contents);
        contentHeader();
        y = H - HEADER - 36;
        text("Contenido", bold, 22, M, y, INK);
        y -= 16;
        text(title() + "  ·  " + report.scope().label(), regular, 10, M, y, MUTED);
        y = H - 168;
        index("01", "Resumen ejecutivo", "Cumplimiento, verificabilidad y foco de revisión", pageResumen);
        index("02", "Desempeño por cliente y punto", "Verificaciones del período y puntos sin respuesta", pageDetalle);
        index("03", "Incumplimientos", "Hallazgos con decisión No y su evidencia", pageFailures);
        index("04", "Integridad y método", "Corte, fórmulas y trazabilidad", pageIntegrity);
        float cardY = 78;
        round(M, cardY, CW, 108, 8, SOFT);
        text("FICHA DEL DOCUMENTO", bold, 8, M + 16, cardY + 86, CYAN_INK);
        ficha(M + 16, cardY + 62, "ÁMBITO", report.scope().label());
        ficha(M + CW / 2, cardY + 62, "PERÍODO", rangeLong());
        ficha(M + 16, cardY + 28, "TIPO", code() + "  ·  " + (weekly() ? "semanal" : "mensual"));
        ficha(M + CW / 2, cardY + 28, "CORTE", cut());
        cs.close();
        cs = null;
    }

    private void hero() throws IOException {
        round(M, y - 78, CW, 78, 8, CARD);
        text("NOTA DE CUMPLIMIENTO", bold, 8, M + 16, y - 18, CYAN);
        String value = ObsintManagerialMath.percentLabel(report.totals().compliance());
        text(value, bold, 26, M + 16, y - 50, WHITE);
        text(report.totals().yes() + " cumplidas  ·  " + report.totals().no() + " incumplidas", regular, 8, M + 16, y - 66, ON_DARK);
        String side = ObsintManagerialMath.percentLabel(report.totals().verifiability());
        float sideW = width(side, bold, 16);
        text("VERIFICABILIDAD", bold, 8, W - M - 16 - width("VERIFICABILIDAD", bold, 8), y - 22, CYAN);
        text(side, bold, 16, W - M - 16 - sideW, y - 44, WHITE);
        String sub = report.totals().executed() + " verificaciones";
        text(sub, regular, 8, W - M - 16 - width(sub, regular, 8), y - 60, ON_DARK);
        y -= 96;
    }

    private void cards() throws IOException {
        ObsintManagerialMath.Totals totals = report.totals();
        String[] values = {String.valueOf(totals.executed()), String.valueOf(totals.yes()), String.valueOf(totals.no()), String.valueOf(totals.uncertain())};
        String[] labels = {"Verificaciones", "Cumplidas", "Incumplidas", "Inciertas"};
        float gap = 10, box = (CW - 3 * gap) / 4f;
        for (int i = 0; i < 4; i++) {
            float x = M + i * (box + gap);
            round(x, y - 62, box, 62, 8, SOFT);
            text(values[i], bold, 16, x + 10, y - 28, INK);
            text(labels[i], regular, 8, x + 10, y - 46, MUTED);
        }
        y -= 78;
    }

    private void contentPage() throws IOException {
        if (cs != null) cs.close();
        PDPage page = blank();
        cs = new PDPageContentStream(doc, page);
        contentHeader();
        y = H - HEADER - 34;
    }

    private void contentHeader() throws IOException {
        rect(0, H - HEADER, W, HEADER, NAVY);
        if (shield != null) cs.drawImage(shield, M, H - 68, 28, 34);
        text("CAJAMARCA  |  SGI COMANDO", bold, 10, M + 40, H - 40, WHITE);
        text("Reportería OBSINT", regular, 8, M + 40, H - 54, ON_DARK);
        String right = code() + "  /  " + country();
        text(right, regular, 8, W - M - width(right, regular, 8), H - 46, ON_DARK);
    }

    private void heading(String title, String subtitle) throws IOException {
        text(title, bold, 22, M, y, INK);
        y -= 16;
        text(subtitle, regular, 10, M, y, MUTED);
        y -= 22;
    }

    private void section(String number, String title) throws IOException {
        text(number, bold, 11, M, y, CYAN_INK);
        text(title, bold, 13, M + 28, y, INK);
        y -= 8;
        line(M, y, W - M, y, LINE);
        y -= 16;
    }

    private void index(String number, String title, String subtitle, int page) throws IOException {
        text(number, bold, 12, M, y, CYAN_INK);
        text(title, bold, 12, M + 36, y, INK);
        String n = String.valueOf(page);
        text(n, regular, 12, W - M - width(n, regular, 12), y, INK);
        text(subtitle, regular, 8, M + 36, y - 14, MUTED);
        y -= 22;
        line(M, y, W - M, y, LINE);
        y -= 26;
    }

    private void ficha(float x, float yb, String label, String value) throws IOException {
        text(label, regular, 7, x, yb, MUTED);
        cell(value, x, yb - 14, CW / 2f - 28, bold, 9, INK);
    }

    private void tableHead(String[] heads, float[] cols) throws IOException {
        band(M, y - 28, CW, 28, CARD);
        float x = M;
        for (int i = 0; i < heads.length; i++) {
            boolean numeric = heads.length == 7 && i >= 2;
            if (numeric) center(heads[i], bold, 7, x, cols[i], y - 17, WHITE);
            else text(heads[i], bold, 7, x + (i == 0 ? 6 : 4), y - 17, WHITE);
            x += cols[i];
        }
        y -= 28;
    }

    private void footers() throws IOException {
        int total = pages.size();
        for (int i = 0; i < total; i++) {
            try (PDPageContentStream footer = new PDPageContentStream(doc, pages.get(i), PDPageContentStream.AppendMode.APPEND, true)) {
                cs = footer;
                Color ink = i == 0 ? ON_DARK : MUTED;
                Color rule = i == 0 ? new Color(0x1C3A48) : LINE;
                line(M, 40, W - M, 40, rule);
                text("SGI COMANDO  /  " + code() + "  /  v" + version, regular, 8, M, 24, ink);
                String page = (i + 1) + " / " + total;
                text(page, regular, 8, W - M - width(page, regular, 8), 24, ink);
            }
        }
        cs = null;
    }

    private void bars() throws IOException {
        float barW = 16, gap = 12, n = BARS.length, total = n * barW + (n - 1) * gap;
        float x = (W - total) / 2f, base = 430, max = 150;
        for (int i = 0; i < BARS.length; i++) {
            float h = max * BARS[i];
            round(x, base, barW, h, 3, i % 2 == 0 ? TEAL : TEAL_DEEP);
            x += barW + gap;
        }
    }

    private void pill(String label, float x, float yb, float w, float h) throws IOException {
        round(x, yb, w, h, h / 2f, TEAL);
        float tw = width(label, bold, 8);
        text(label, bold, 8, x + (w - tw) / 2f, yb + 7, WHITE);
    }

    private void meta(float x, float yb, String label, String value) throws IOException {
        text(label, bold, 7, x, yb, CYAN);
        cell(value, x, yb - 16, CW / 3f - 20, bold, 9, WHITE);
    }

    private boolean ensure(float needed) throws IOException {
        if (y - needed >= FOOTER + 8) return false;
        contentPage();
        return true;
    }

    private PDPage blank() {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        pages.add(page);
        return page;
    }

    private void band(float x, float yb, float w, float h, Color color) throws IOException { rect(x, yb, w, h, color); }

    private void number(String value, float x, float w, float yb) throws IOException { center(value, regular, 8, x, w, yb, INK); }
    private void numberBold(String value, float x, float w, float yb) throws IOException { center(value, bold, 8, x, w, yb, INK); }

    private void center(String value, PDType1Font font, float size, float x, float w, float yb, Color color) throws IOException {
        String shown = fit(value, font, size, w - 6);
        text(shown, font, size, x + (w - width(shown, font, size)) / 2f, yb, color);
    }

    private void cell(String value, float x, float yb, float w, PDType1Font font, float size, Color color) throws IOException {
        text(fit(value, font, size, w), font, size, x, yb, color);
    }

    private String fit(String value, PDType1Font font, float size, float max) throws IOException {
        String safe = ObsintReportPdf.safe(value, font);
        if (width(safe, font, size) <= max) return safe;
        String ellipsis = "...";
        while (!safe.isEmpty() && width(safe + ellipsis, font, size) > max) safe = safe.substring(0, safe.length() - 1);
        return safe.stripTrailing() + ellipsis;
    }

    private List<String> wrap(String value, PDType1Font font, float size, float max) throws IOException {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : ObsintReportPdf.safe(value, font).trim().split("\\s+")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (width(candidate, font, size) <= max) { line.setLength(0); line.append(candidate); continue; }
            if (!line.isEmpty()) { out.add(line.toString()); line.setLength(0); }
            line.append(word);
        }
        if (!line.isEmpty() || out.isEmpty()) out.add(line.toString());
        return out;
    }

    private void text(String value, PDType1Font font, float size, float x, float yb, Color color) throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.setNonStrokingColor(color);
        cs.newLineAtOffset(x, yb);
        cs.showText(ObsintReportPdf.safe(value, font));
        cs.endText();
    }

    private float width(String value, PDType1Font font, float size) throws IOException {
        return font.getStringWidth(ObsintReportPdf.safe(value, font)) / 1000f * size;
    }

    private void rect(float x, float yb, float w, float h, Color color) throws IOException {
        cs.setNonStrokingColor(color);
        cs.addRect(x, yb, w, h);
        cs.fill();
    }

    private void round(float x, float yb, float w, float h, float r, Color color) throws IOException {
        cs.setNonStrokingColor(color);
        float k = 0.5523f * r;
        cs.moveTo(x + r, yb);
        cs.lineTo(x + w - r, yb); cs.curveTo(x + w - r + k, yb, x + w, yb + r - k, x + w, yb + r);
        cs.lineTo(x + w, yb + h - r); cs.curveTo(x + w, yb + h - r + k, x + w - r + k, yb + h, x + w - r, yb + h);
        cs.lineTo(x + r, yb + h); cs.curveTo(x + r - k, yb + h, x, yb + h - r + k, x, yb + h - r);
        cs.lineTo(x, yb + r); cs.curveTo(x, yb + r - k, x + r - k, yb, x + r, yb);
        cs.closePath();
        cs.fill();
    }

    private void line(float x1, float y1, float x2, float y2, Color color) throws IOException {
        cs.setStrokingColor(color);
        cs.setLineWidth(0.6f);
        cs.moveTo(x1, y1);
        cs.lineTo(x2, y2);
        cs.stroke();
    }

    private PDImageXObject shield() throws IOException {
        try (InputStream in = ObsintManagerialPdf.class.getResourceAsStream("/obsint/sgi-comando-logo.png")) {
            if (in == null) return null;
            BufferedImage full = ImageIO.read(in);
            if (full == null) return null;
            int x = Math.min(151, full.getWidth() - 1), y = Math.min(60, full.getHeight() - 1);
            int w = Math.min(234, full.getWidth() - x), h = Math.min(284, full.getHeight() - y);
            BufferedImage crop = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics graphics = crop.getGraphics();
            graphics.drawImage(full, 0, 0, w, h, x, y, x + w, y + h, null);
            graphics.dispose();
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(crop, "png", png);
            return PDImageXObject.createFromByteArray(doc, png.toByteArray(), "shield");
        }
    }

    private boolean weekly() { return "WEEK".equals(report.period().periodicity()); }
    private String title() { return weekly() ? "Consolidado semanal" : "Consolidado mensual"; }
    private String code() { return weekly() ? "OBS-S" : "OBS-M"; }
    private ZoneId zone() { return report.zone() == null ? ObsintPlatform.DEFAULT_ZONE : report.zone(); }
    private LocalDate endInclusive() { return report.period().endExclusive().minusDays(1); }
    private String range() { return ObsintManagerialMath.rangeLabel(report.period().start(), endInclusive()); }
    private String rangeLong() { return ObsintManagerialMath.rangeLong(report.period().start(), endInclusive()); }
    private String cut() { return clock.format(generatedAt).replace(".", ""); }
    private String when(Instant at) { return clock.format(at).replace(".", ""); }
    private String country() { return "America/Guayaquil".equals(zone().getId()) ? "ECUADOR" : zone().getId(); }
    private String place() { return "America/Guayaquil".equals(zone().getId()) ? "Ecuador  /  America/Guayaquil" : zone().getId(); }
}
