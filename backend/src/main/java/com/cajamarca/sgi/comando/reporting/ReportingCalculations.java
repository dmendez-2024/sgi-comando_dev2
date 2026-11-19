package com.cajamarca.sgi.comando.reporting;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;

/** Business arithmetic shared by all adapters. Unknown counts propagate; zero denominators mean N/A. */
public final class ReportingCalculations {
    private ReportingCalculations() {}
    public static void funnel(ObjectNode c) {
        rate(c,"No ejecutadas (%)","Consignas no ejecutadas","Consignas proyectadas");
        rate(c,"Ejecutadas (%)","Consignas ejecutadas","Consignas proyectadas");
        rate(c,"Evaluadas VISINT (%)","Evaluadas por VISINT","Consignas ejecutadas");
        rate(c,"Rechazadas VISINT (%)","Rechazadas por VISINT","Evaluadas por VISINT");
        rate(c,"Evaluadas COMANDO (%)","Evaluadas por COMANDO","Rechazadas por VISINT");
        rate(c,"Rechazadas COMANDO (%)","Rechazadas por COMANDO","Evaluadas por COMANDO");
        rate(c,"Sanciones SGI (%)","Sanciones SGI","Rechazadas por COMANDO");
    }
    public static boolean consistentFunnel(JsonNode c) {
        String[] order={"Rechazadas por COMANDO","Evaluadas por COMANDO","Rechazadas por VISINT","Evaluadas por VISINT","Consignas ejecutadas","Consignas proyectadas"};
        double previous=0;
        for(String key:order){if(!c.path(key).isNumber()||c.path(key).asDouble()<previous)return false;previous=c.path(key).asDouble();}
        return c.path("Consignas no ejecutadas").isNumber()&&c.path("Sanciones SGI").isNumber()&&c.path("Sanciones SGI").asDouble()>=0
            &&c.path("Consignas no ejecutadas").asDouble()==c.path("Consignas proyectadas").asDouble()-c.path("Consignas ejecutadas").asDouble();
    }
    public static void coverage(ObjectNode c) {
        rate(c,"Faltos (%)","Faltos","scheduledAssignments");
        rate(c,"Puestos sin cobertura (%)","Puestos sin cobertura","requiredDistinctPosts");
        rate(c,"Puestos con faltos relevados (%)","Puestos con faltos relevados","requiredDistinctPosts");
        if(c.path("completedReliefEvents").isNumber()) {
            if(c.path("completedReliefEvents").asDouble()==0) {
                c.put("Tiempo promedio de relevo de faltos","- / Sin casos").put("Tiempo máximo","- / Sin casos").put("Tiempo mínimo","- / Sin casos");
            }else if(c.path("totalReliefMinutes").isNumber())c.put("Tiempo promedio de relevo de faltos",c.path("totalReliefMinutes").asDouble()/c.path("completedReliefEvents").asDouble());
        }
    }
    private static void rate(ObjectNode c,String target,String numerator,String denominator) {
        if(!c.path(numerator).isNumber()||!c.path(denominator).isNumber()){c.putNull(target);return;}
        Double rate=ReportingMath.percent(c.path(numerator).asDouble(),c.path(denominator).asDouble());
        if(rate==null)c.put(target,"N/A");else c.put(target,rate);
    }
    public static ReportingMath.Score score(JsonNode company) {
        List<ReportingMath.Input> inputs=new ArrayList<>();
        for(int i=1;i<=10;i++) {
            JsonNode n=company.path("ndoInputs").path("M%02d".formatted(i));
            inputs.add(new ReportingMath.Input(number(n.path("x")),number(n.path("d")),n.path("formallyNotApplicable").asBoolean(false)));
        }
        Boolean cap=company.path("criticalGapAtLeast15Minutes").isBoolean()?company.path("criticalGapAtLeast15Minutes").asBoolean():null;
        return ReportingMath.ndo(inputs,cap,!"SIN OPERACIÓN".equals(company.path("operationStatus").asText()));
    }
    public static ObjectNode total(ObjectMapper mapper,JsonNode companies,String key,String[] labels) {
        ObjectNode total=mapper.createObjectNode();
        List<String> sum=new ArrayList<>(Arrays.asList(labels));
        if(key.equals("coverage"))sum.addAll(List.of("scheduledAssignments","requiredDistinctPosts","completedReliefEvents","totalReliefMinutes"));
        for(String label:sum) {
            if(label.contains("%")||label.startsWith("Tiempo"))continue;
            double value=0;boolean known=companies.size()>0;
            for(JsonNode c:companies){JsonNode n=c.path(key).path(label);known&=n.isNumber();value+=n.asDouble();}
            if(known)total.put(label,value);else total.putNull(label);
        }
        if(key.equals("consignments"))funnel(total);
        else {
            for(String label:List.of("Tiempo mínimo","Tiempo máximo")) {
                Double result=null;boolean known=companies.size()>0;
                for(JsonNode c:companies){JsonNode n=c.path(key).path(label);if(!n.isNumber()){if(c.path(key).path("completedReliefEvents").asInt(-1)!=0)known=false;continue;}
                    double v=n.asDouble();result=result==null?v:label.equals("Tiempo mínimo")?Math.min(result,v):Math.max(result,v);}
                if(known&&result!=null)total.put(label,result);else total.putNull(label);
            }
            coverage(total);
        }
        return total;
    }
    private static Double number(JsonNode v){return v.isNumber()?v.doubleValue():null;}
}
