// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** 逐站测量实心弦长、前后缘、平均气动弦和各分支后掠；不把显示网格做压力积分。 */
public record WingSections(List<Station> stations,List<Branch> branches,double meanAerodynamicChord) {
    public record Station(double signedSpan,double chord,double leading,double trailing){}
    public record Branch(double rootChord,double tipChord,double sweepRadians){}
    public WingSections{stations=List.copyOf(stations);branches=List.copyOf(branches);}
    private static Station station(WingPlanform p,double signed,double offset){
        double[][] intervals=p.chordIntervals(signed-offset);double chord=0;
        for(var i:intervals)chord+=i[1]-i[0];
        return new Station(signed,chord,intervals.length==0?0:intervals[intervals.length-1][1],intervals.length==0?0:intervals[0][0]);
    }
    public static WingSections measure(WingPlanform p,double offset,WingMeasurements m){
        var stations=new ArrayList<Station>();int count=32;
        for(int i=0;i<count;i++)stations.add(station(p,m.signedMin()+m.span()*(i+.5)/count,offset));
        double c2=0;for(int i=0;i<256;i++){double c=station(p,m.signedMin()+m.span()*(i+.5)/256,offset).chord;c2+=c*c;}
        var branches=new ArrayList<Branch>();for(var b:m.branches()){
            double epsilon=Math.min(.001,b.length()*.001),direction=Math.signum(b.tip()-b.root());
            double root=station(p,b.root()+direction*epsilon,offset).chord,tip=station(p,b.tip()-direction*epsilon,offset).chord;
            double n=0,u=0,x=0,u2=0,ux=0;
            for(int i=0;i<32;i++){double s=b.length()*(i+.5)/32;var v=station(p,b.root()+direction*s,offset);if(v.chord<=1e-8)continue;
                double weight=v.chord;n+=weight;u+=weight*s;x+=weight*v.leading;u2+=weight*s*s;ux+=weight*s*v.leading;}
            double denominator=n*u2-u*u,slope=Math.abs(denominator)>1e-12?(n*ux-u*x)/denominator:0;
            branches.add(new Branch(root,tip,Math.atan(-slope)));
        }
        return new WingSections(stations,branches,c2*m.span()/256/m.area());
    }
}
