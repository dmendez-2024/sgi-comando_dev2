package com.cajamarca.sgi.comando.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import java.awt.Color;
import java.io.*;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

/** Reportería Ad-Hoc PDF. Content is always read from its immutable report snapshot. */
public final class OperationalReportPdf {
    private static final float W=PDRectangle.A4.getWidth(),H=PDRectangle.A4.getHeight(),M=28,CW=W-2*M;
    private static final Color INK=new Color(0x153C48),IVORY=new Color(0xFAF8F1),GOLD=new Color(0xB29B6D),CYAN=new Color(0x39B8C7),RED=new Color(0xAD303A),GRAY=new Color(0x52636A);
    private final PDDocument doc=new PDDocument();
    private final PDFont regular=new PDType1Font(Standard14Fonts.FontName.HELVETICA),bold=new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private final JsonNode snapshot;
    private final List<PDPage> pages=new ArrayList<>();
    private PDPageContentStream cs;
    private final byte[] corporateLogo;
    private OperationalReportPdf(JsonNode snapshot,byte[] corporateLogo){this.snapshot=snapshot;this.corporateLogo=corporateLogo;}
    public static byte[] render(JsonNode snapshot,byte[] corporateLogo) {
        OperationalReportPdf pdf=new OperationalReportPdf(snapshot,corporateLogo);
        try(pdf.doc;ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            pdf.cover();pdf.contents();pdf.summary();pdf.coverage();pdf.consignments();pdf.footers();pdf.doc.save(out);return out.toByteArray();
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    private void cover()throws IOException {
        PDPage p=new PDPage(PDRectangle.A4);doc.addPage(p);pages.add(p);cs=new PDPageContentStream(doc,p);
        rect(0,0,W,H,INK);rect(0,0,14,H,CYAN);rect(M,H-242,CW,3,GOLD);
        if(corporateLogo!=null)image(corporateLogo,W-145,H-118,105,70);
        text("SGI COMANDO",M,H-88,14,true,Color.WHITE);
        text("Reportería operacional",M,H-164,30,true,Color.WHITE);
        text(reportTitle(),M,H-198,15,false,CYAN);
        text(snapshot.path("scopeLabel").asText("NACIONAL"),M,H-274,18,true,Color.WHITE);
        text("Período operativo: "+snapshot.path("periodStart").asText("ND")+" a "+snapshot.path("periodEnd").asText("ND"),M,H-306,10,false,Color.WHITE);
        text("Corte local: "+snapshot.path("dataCutoffAt").asText("ND"),M,H-325,10,false,Color.WHITE);
        text("Estado: "+snapshot.path("status").asText("INCOMPLETE")+"  |  Versión "+snapshot.path("reportVersion").asInt(1),M,H-344,10,true,Color.WHITE);
        if(snapshot.path("simulated").asBoolean(false))text("DATOS SIMULADOS",M,H-388,13,true,RED);
        text("Documento privado",M,42,8,false,Color.WHITE);cs.close();
    }
    private void contents()throws IOException {
        page("Contenido");
        text("INDICE",M,H-160,12,true,INK);
        indexRow("Resumen ejecutivo",3,H-195);
        indexRow("Cobertura del servicio",4,H-226);
        indexRow("Ejecución, evaluación y sanciones",5,H-257);
        indexRow("Integridad y trazabilidad",4,H-288);
        wrap("El contenido se calcula únicamente desde el snapshot inmutable del informe. Los valores ND, N/A y Sin casos conservan su significado operativo.",M,H-340,CW,10,15,false,GRAY);
        cs.close();
    }
    private void page(String title)throws IOException {
        PDPage p=new PDPage(PDRectangle.A4);doc.addPage(p);pages.add(p);cs=new PDPageContentStream(doc,p);
        rect(0,0,W,H,IVORY);rect(0,H-104,W,104,INK);
        text("CAJAMARCA PROTECTIVE SERVICES",M,H-27,11,true,Color.WHITE);
        text(title,M,H-49,17,true,Color.WHITE);
        text(snapshot.path("scopeLabel").asText("NACIONAL")+" | "+snapshot.path("countryCode").asText("ND"),M,H-68,10,false,Color.WHITE);
        text(snapshot.path("operationalDate").asText()+" | "+snapshot.path("shiftType").asText()+" | v"+snapshot.path("reportVersion").asInt(1),M,H-86,9,false,Color.WHITE);
        if(corporateLogo!=null)image(corporateLogo,W-115,H-80,85,58);
        if(snapshot.path("reportCode").asText().equals("REP-T-CIA")) {
            JsonNode c=snapshot.path("companies").path(0);
            String url=c.path("logoDataUrl").asText("");
            if(url.startsWith("data:image/png;base64,")||url.startsWith("data:image/jpeg;base64,")) {
                try{image(Base64.getDecoder().decode(url.substring(url.indexOf(',')+1)),W-175,H-79,45,52);}catch(IllegalArgumentException ignored){/* LOGO_PENDIENTE in snapshot */}
            }
        }
        text("Corte: "+snapshot.path("dataCutoffAt").asText(),M,H-121,8,false,GRAY);
        if(snapshot.path("reportCode").asText().equals("REP-T-CIA")&&!"AVAILABLE".equals(snapshot.path("companies").path(0).path("logoStatus").asText()))
            text("Marca de compañía: LOGO_PENDIENTE",W-207,H-121,7,false,GRAY);
        text("Período: "+snapshot.path("periodStart").asText("ND")+" a "+snapshot.path("periodEnd").asText("ND"),M,H-133,7,false,GRAY);
        if(snapshot.path("simulated").asBoolean(false))text("DATOS SIMULADOS",M+180,57,12,true,RED);
    }
    private void summary()throws IOException {
        page("Resumen ejecutivo");
        text("NOTA DE DESEMPEÑO OPERACIONAL",M,H-146,9,true,GRAY);
        text(value(snapshot.path("ndo").path("value")),M,H-183,32,true,INK);
        text(snapshot.path("ndo").path("classification").asText("NO EVALUABLE"),M+100,H-174,12,true,INK);
        boolean week="WEEK".equals(snapshot.path("shiftType").asText());
        float labelWidth=238,colWidth=(CW-labelWidth)/(week?2:1);
        float top=H-207;
        rect(M,top-25,CW,25,INK);
        text("MÉTRICAS OFICIALES SGI",M+7,top-16,8,true,Color.WHITE);
        List<String> types=week?List.of("DAY","NIGHT"):List.of(snapshot.path("shiftType").asText());
        for(int t=0;t<types.size();t++)text(types.get(t).equals("DAY")?"DIURNO":"NOCTURNO",M+labelWidth+t*colWidth+5,top-16,8,true,Color.WHITE);
        JsonNode metrics=snapshot.path("metrics");
        for(int i=0;i<10;i++) {
            float y=top-25-i*30; if(i%2==0)rect(M,y-30,CW,30,Color.WHITE);
            wrap("D%02d ".formatted(i+1)+ReportingSource.LABELS[i],M+5,y-10,labelWidth-10,8,10,true,INK);
            for(int t=0;t<types.size();t++) {
                JsonNode metric=metrics.path(types.get(t)).path(i);
                float x=M+labelWidth+t*colWidth+5;
                String unit=metric.path("unit").asText("");
                boolean noDenominator=metric.path("denominator").isNumber()&&metric.path("denominator").asDouble()==0;
                String val=i==8?"FHT "+value(metric.path("components").path("FHT"))+" · Disp. "+value(metric.path("components").path("Disponible"))+" · Exc. "+value(metric.path("components").path("Exceso")):
                    noDenominator?"N/A":value(metric.path("value"))+(unit.equals("%")&&metric.path("value").isNumber()?" %":"");
                text(val,x,y-11,i==8?7:9,true,INK);
                text("Media "+value(metric.path("meanPerShift"))+" | PM14 "+(metric.path("pm14").isNumber()?value(metric.path("pm14")):"ND ("+metric.path("pm14Valid").asInt()+"/14)"),x,y-23,7,false,GRAY);
            }
        }
        float y=top-342;
        text("PM14: 14 turnos anteriores comparables, excluido el período actual.",M,y,7,false,GRAY);
        text("Ventana: "+snapshot.path("pm14From").asText()+" a "+snapshot.path("pm14To").asText()+". Stocks: último corte; índices: base ponderada.",M,y-12,7,false,GRAY);
        if(!snapshot.path("reportCode").asText().equals("REP-T-CIA")) {
            text("RANKING DE COMPAÑÍAS",M,y-32,10,true,INK);
            float row=y-49;
            for(JsonNode c:snapshot.path("companies")) {
                text(c.path("position").isNumber()?c.path("position").asText():"-",M+4,row,9,false,GRAY);
                text(c.path("name").asText(),M+28,row,9,true,INK);
                text(value(c.path("ndo").path("value"))+" / 100",M+260,row,9,true,INK);
                text(c.path("operationStatus").asText().equals("SIN OPERACIÓN")?"SIN OPERACIÓN":c.path("ndo").path("classification").asText("NO EVALUABLE"),M+350,row,8,false,GRAY);
                row-=17;
            }
        }else wrap(snapshot.path("companies").path(0).path("coverageReason").asText(),M,y-33,CW,9,13,false,GRAY);
        cs.close();
    }
    private void coverage()throws IOException {
        page("Cobertura del servicio");
        text("Puestos y Puntos son unidades diferentes. Tiempos expresados en minutos.",M,H-148,9,false,GRAY);
        List<String> headers=new ArrayList<>();headers.add("Compañía operativa");headers.addAll(Arrays.asList(ReportingSource.COVERAGE));
        table(headers,"coverage",H-170,95,83,30);
        wrap("Las ausencias deben estar confirmadas. Un relevo administrativo no acredita llegada efectiva ni cobertura continua. Sin relevos completados: - / Sin casos.",M,290,CW,10,15,false,GRAY);
        reasons(236);cs.close();
    }
    private void consignments()throws IOException {
        page("Ejecución, evaluación y sanciones");
        text("EJECUCIÓN DE CONSIGNAS",M,H-151,11,true,INK);
        List<String> first=new ArrayList<>();first.add("Compañía operativa");first.addAll(Arrays.asList(ReportingSource.CONSIGNMENTS).subList(0,5));
        table(first,"consignments",H-167,100,55,24);
        text("EVALUACIÓN DE CONSIGNAS Y SANCIONES SGI",M,400,11,true,INK);
        List<String> second=new ArrayList<>();second.add("Compañía operativa");second.addAll(Arrays.asList(ReportingSource.CONSIGNMENTS).subList(5,15));
        table(second,"consignments",382,65,67,24);
        wrap("VISINT / ejecutadas · COMANDO / rechazadas VISINT · Sanciones / rechazadas COMANDO. Rechazos sobre evaluadas de su nivel. Denominador cero: N/A. Varias sanciones por rechazo pueden superar 100 %.",M,115,CW,8,11,false,GRAY);
        cs.close();
    }
    private void table(List<String> headers,String key,float top,float first,float headerHeight,float rowHeight)throws IOException {
        float col=(CW-first)/(headers.size()-1);rect(M,top-headerHeight,CW,headerHeight,INK);
        float x=M;
        for(int i=0;i<headers.size();i++){float width=i==0?first:col;wrap(headers.get(i),x+2,top-12,width-4,7.5f,9,true,Color.WHITE);x+=width;}
        float y=top-headerHeight;
        int index=0;
        for(JsonNode c:snapshot.path("companies")) {
            if(index++%2==0)rect(M,y-rowHeight,CW,rowHeight,Color.WHITE);
            wrap(c.path("name").asText(),M+4,y-11,first-8,8,9,true,INK);
            for(int i=1;i<headers.size();i++)text(value(c.path(key).path(headers.get(i))),M+first+(i-1)*col+5,y-15,9,false,INK);
            y-=rowHeight;
        }
        if(!snapshot.path("reportCode").asText().equals("REP-T-CIA")) {
            rect(M,y-rowHeight,CW,rowHeight,new Color(0xEAE6D9));wrap("TOTAL NACIONAL",M+4,y-10,first-8,8,9,true,INK);
            for(int i=1;i<headers.size();i++)text(value(snapshot.path("totals").path(key).path(headers.get(i))),M+first+(i-1)*col+5,y-15,9,true,INK);
        }
    }
    private void reasons(float top)throws IOException {
        text("INTEGRIDAD Y TRAZABILIDAD",M,top,10,true,INK);float y=top-18;
        for(JsonNode reason:snapshot.path("reasons")){y=wrap(reason.asText(),M,y,CW,8,11,false,GRAY)-9;if(y<75)break;}
        if(y>=75) for(JsonNode company:snapshot.path("companies")){
            String label=company.path("code").asText(company.path("name").asText());
            for(JsonNode reason:company.path("integrityReasons")){
                y=wrap(label+": "+reason.asText(),M,y,CW,8,11,false,GRAY)-9;
                if(y<75)break;
            }
            if(y<75)break;
        }
    }
    private void indexRow(String label,int page,float y)throws IOException {
        text(label,M,y,10,true,INK);rect(M,y-9,CW-36,0.6f,GOLD);text(String.valueOf(page),W-M-8,y,10,true,INK);
    }
    private String reportTitle() {
        return switch(snapshot.path("reportCode").asText()) {
            case "REP-T-CIA" -> "Informe operativo por turno · Compañía";
            case "REP-S-NAC" -> "Consolidado semanal · Directorio";
            default -> "Informe operativo por turno · Nacional";
        };
    }
    private void footers()throws IOException {
        int total=pages.size();
        for(int i=0;i<total;i++) {
            try(PDPageContentStream footer=new PDPageContentStream(doc,pages.get(i),PDPageContentStream.AppendMode.APPEND,true,true)) {
                cs=footer;
                text(snapshot.path("status").asText("INCOMPLETE")+" | "+snapshot.path("templateVersion").asText(),M,40,8,true,RED);
                text("Documento privado | "+(i+1)+" / "+total,W-157,40,8,false,GRAY);
                text("ND: falta información | N/A: sin denominador | -: sin casos",M,26,7,false,GRAY);
            }
        }
    }
    private void image(byte[] bytes,float x,float y,float w,float h)throws IOException {
        PDImageXObject image=PDImageXObject.createFromByteArray(doc,bytes,"marca");
        float scale=Math.min(w/image.getWidth(),h/image.getHeight());
        cs.drawImage(image,x+(w-image.getWidth()*scale)/2,y,image.getWidth()*scale,image.getHeight()*scale);
    }
    private void rect(float x,float y,float w,float h,Color color)throws IOException{cs.setNonStrokingColor(color);cs.addRect(x,y,w,h);cs.fill();}
    private void text(String value,float x,float y,float size,boolean strong,Color color)throws IOException {
        PDFont font=strong?bold:regular;cs.beginText();cs.setFont(font,size);cs.setNonStrokingColor(color);cs.newLineAtOffset(x,y);cs.showText(safe(value,font));cs.endText();
    }
    private float wrap(String value,float x,float y,float width,float size,float leading,boolean strong,Color color)throws IOException {
        PDFont font=strong?bold:regular;String line="";
        for(String word:safe(value,font).split("\\s+")) {
            String candidate=line.isEmpty()?word:line+" "+word;
            if(font.getStringWidth(candidate)/1000*size>width&&!line.isEmpty()){text(line,x,y,size,strong,color);y-=leading;line=word;}else line=candidate;
        }
        if(!line.isEmpty())text(line,x,y,size,strong,color);return y-leading;
    }
    static String safe(String text,PDFont font) {
        StringBuilder out=new StringBuilder();for(int cp:Objects.toString(text,"").codePoints().toArray()) {
            String s=new String(Character.toChars(cp));try{font.encode(s);out.append(s);}catch(IllegalArgumentException|IOException e){out.append('-');}
        }return out.toString();
    }
    static String value(JsonNode v){return v.isMissingNode()||v.isNull()?"ND":v.isNumber()?String.format(Locale.forLanguageTag("es-EC"),"%.1f",v.asDouble()):v.asText();}
}
