package com.cajamarca.sgi.comando.reporting;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static org.junit.jupiter.api.Assertions.*;

class OperationalReportPdfTest {
    static ObjectNode example(boolean company,boolean week) {
        ObjectMapper m=new ObjectMapper();ObjectNode s=m.createObjectNode();
        s.put("reportCode",company?"REP-T-CIA":week?"REP-S-NAC":"REP-T-NAC").put("scopeLabel",company?"Rumiñahui":"NACIONAL")
            .put("operationalDate","2026-11-09").put("shiftType",week?"WEEK":"NIGHT").put("status","INCOMPLETE").put("reportVersion",1)
            .put("dataCutoffAt","2026-11-16T07:50:00-05:00").put("countryCode","EC").put("templateVersion","SGI-REP-001-v2.1")
            .put("pm14From","2026-10-26").put("pm14To","2026-11-08").put("simulated",true);
        s.putObject("ndo").putNull("value").put("classification","NO EVALUABLE");
        s.putArray("reasons").add("Fuente de cobertura efectiva pendiente de validación; se conservan los datos conocidos sin completar valores ausentes.");
        ObjectNode metrics=s.putObject("metrics");
        for(String type:week?List.of("DAY","NIGHT"):List.of("NIGHT")) {
            ArrayNode cards=metrics.putArray(type);
            for(int i=0;i<10;i++)cards.addObject().putNull("value").putNull("meanPerShift").putNull("pm14").put("pm14Valid",6);
            ((ObjectNode)cards.get(1)).put("denominator",0);
        }
        ArrayNode companies=s.putArray("companies");
        for(String name:company?List.of("Rumiñahui"):List.of("Rumiñahui","Lautaro","Galvarino","Yupanqui","Urraca","Huayna Cápac","Guaicapuro")) {
            ObjectNode c=companies.addObject().put("name",name).put("operationStatus","SIN OPERACIÓN");
            c.putObject("ndo").putNull("value").put("classification","NO EVALUABLE");c.putObject("coverage");c.putObject("consignments");
        }
        return s;
    }
    @Test void layoutsHaveCoverContentsAndReportingSectionsWithoutCrossCompanyDisclosure()throws Exception {
        for(boolean company:List.of(false,true))for(boolean week:List.of(false,true)) {
            if(company&&week)continue;
            byte[] bytes=OperationalReportPdf.render(example(company,week),null);
            try(var document=Loader.loadPDF(bytes)) {
                assertEquals(5,document.getNumberOfPages());
                String text=new PDFTextStripper().getText(document).replaceAll("\\s+"," ");
                for(String expected:List.of("SGI COMANDO","INDICE","D01","D10","DATOS SIMULADOS","Cobertura del servicio","Sanciones SGI","Tiempo promedio"))assertTrue(text.contains(expected),expected);
                assertTrue(text.contains("N/A Media"),"zero exposure must render N/A in the metric row");
                assertFalse(text.contains("NDO_base"));
                if(company){assertFalse(text.contains("Lautaro"));assertFalse(text.contains("RANKING"));}
                else assertTrue(text.contains("Guaicapuro"));
                if(week){Path dir=Path.of("target/reporting-preview");Files.createDirectories(dir);Files.write(dir.resolve("report.pdf"),bytes);
                    var renderer=new PDFRenderer(document);for(int i=0;i<5;i++)ImageIO.write(renderer.renderImageWithDPI(i,110),"png",dir.resolve("page-"+(i+1)+".png").toFile());}
            }
        }
    }
}
