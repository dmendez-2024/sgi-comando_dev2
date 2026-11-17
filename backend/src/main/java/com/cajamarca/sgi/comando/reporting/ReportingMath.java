package com.cajamarca.sgi.comando.reporting;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** The ten presentation cards are deliberately independent of these ten dimensions. */
public final class ReportingMath {
    private ReportingMath() {}
    public static final String VERSION = "NDO-v1.0";
    private static final double[] WEIGHTS = {20,12,8,10,8,10,10,8,7,7};
    private static final double[] THRESHOLDS = {.002,.02,.03,.03,.04,.03,.005,.05,.05,.03};
    public record Input(Double x, Double d, boolean formallyNotApplicable) {}
    public record Dimension(String id, Double x, Double d, Double rate, double threshold,
                            double weight, Double penalty, String status) {}
    public record Score(Double base, Double value, String classification, List<Dimension> dimensions,
                        int diversityCap, int incidentCap, int coverageCap) {}

    public static Score ndo(List<Input> inputs, Boolean criticalGapAtLeast15Minutes, boolean hasOperation) {
        if (inputs.size()!=10) throw new IllegalArgumentException("NDO requires M01…M10");
        List<Dimension> dimensions=new ArrayList<>();
        double penalty=0; int deviations=0; boolean complete=hasOperation && criticalGapAtLeast15Minutes!=null;
        for(int i=0;i<10;i++) {
            Input in=inputs.get(i);
            boolean invalid=in.x()==null||in.d()==null||!Double.isFinite(in.x())||!Double.isFinite(in.d())||in.x()<0||in.d()<0;
            boolean na=in.formallyNotApplicable()&&!invalid&&in.d()==0&&in.x()==0;
            Double rate=null,p=null;
            if(na)p=0d;
            else if(!invalid&&in.d()>0){rate=in.x()/in.d();p=WEIGHTS[i]*Math.min(1,Math.sqrt(rate/THRESHOLDS[i]));}
            if(p==null) complete=false; else penalty+=p;
            if(in.x()!=null&&in.x()>0) deviations++;
            dimensions.add(new Dimension("M%02d".formatted(i+1),in.x(),in.d(),rate,THRESHOLDS[i],WEIGHTS[i],p,na?"NO APLICA":p==null?"ND":"VALID"));
        }
        int diversity=deviations>=3?89:100;
        int incident=inputs.get(6).x()!=null&&inputs.get(6).x()>0?79:100;
        int coverage=Boolean.TRUE.equals(criticalGapAtLeast15Minutes)?69:100;
        Double base=complete?Math.max(0,100-penalty):null;
        Double score=base==null?null:round(Math.min(base,Math.min(diversity,Math.min(incident,coverage))));
        return new Score(base,score,score==null?"NO EVALUABLE":score>90?"Excepcional":score>=80?"Sólido":score>=70?"Aceptable":"Crítico",dimensions,diversity,incident,coverage);
    }
    public static Double percent(Double numerator, Double denominator) {
        if(numerator==null||denominator==null||denominator==0) return null;
        if(!Double.isFinite(numerator)||!Double.isFinite(denominator)||numerator<0||denominator<0)
            throw new IllegalArgumentException("Invalid counts");
        return 100*numerator/denominator;
    }
    public static double round(double n) {return BigDecimal.valueOf(n).setScale(1,RoundingMode.HALF_UP).doubleValue();}
    public static Double pm14(List<Double> previousComparableTurns) {
        if(previousComparableTurns.size()!=14||previousComparableTurns.stream().anyMatch(v->v==null||!Double.isFinite(v)))return null;
        return previousComparableTurns.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
    }
}
