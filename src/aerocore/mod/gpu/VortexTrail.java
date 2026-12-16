// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import aerocore.CompressionZones.Point;
import java.util.*;

/** A bounded history of parcels shed at the wingtip, kept in world coordinates. */
public final class VortexTrail {
    private static final int MAX_ACTIVE=12,MAX_TRACKS=24,MAX_NODES=54;
    private static final double LIFE=aerocore.Condensation.TRAIL_LIFETIME;
    public record Source(int id,Point anchor,Point world,Point side,double radius,double strength,double speed,double circulation,Point advection){
        public Source(int id,Point anchor,Point world,Point side,double radius,double strength,double speed,double circulation){
            this(id,anchor,world,side,radius,strength,speed,circulation,null);
        }
        public Source(int id,Point anchor,Point world,Point side,double radius,double strength,double speed){
            this(id,anchor,world,side,radius,strength,speed,1);
        }
    }
    public record Segment(Point a,Point b,float ra,float rb,float coverageA,float coverageB,float phaseA,float phaseB){}
    private record Node(Point world,Point side,double radius,double strength,double time,double travel,double spin,Point advection){}
    private static final class Track {
        final int id;
        final double phase;
        final Deque<Node> nodes=new ArrayDeque<>();
        Point anchor;
        Track(int id,double phase){this.id=id;this.phase=phase;}
    }

    private final List<Track> tracks=new ArrayList<>();
    private final double seed;
    private double lastTime=Double.NaN;
    public VortexTrail(UUID ship){seed=(ship.hashCode()&0xffff)*.017;}

    public void update(double now,List<Source> sources){
        if(now<lastTime-.25||now-lastTime>LIFE+.25)tracks.clear();
        lastTime=now;
        tracks.removeIf(track->{
            while(!track.nodes.isEmpty()&&now-track.nodes.getFirst().time>LIFE+.10)track.nodes.removeFirst();
            return track.nodes.isEmpty();
        });
        var input=sources.size()>MAX_ACTIVE?sources.stream().sorted(Comparator.comparingDouble(Source::strength).reversed()).limit(MAX_ACTIVE).toList():sources;
        for(var s:input){
            if(s.strength<.002||s.speed<8)continue;
            Track track=null;
            double best=2.1;
            for(var t:tracks){
                if(t.id!=s.id||t.anchor==null||now-t.nodes.getLast().time>.18)continue;
                double separation=t.anchor.minus(s.anchor).length();
                double reach=s.advection==null?best:Math.max(2.1,s.speed*Math.max(.05,now-t.nodes.getLast().time)*1.25);
                if(separation<reach){best=separation;track=t;}
            }
            Node prior=track==null?null:track.nodes.getLast();
            double dt=prior==null?0:now-prior.time;
            double distance=prior==null?0:s.world.minus(prior.world).length();
            if(prior!=null&&(dt<.042||dt<.082&&distance<.32
                    ||s.advection!=null&&s.anchor.minus(track.anchor).length()<.005))continue;
            if(prior==null||distance>Math.max(34,s.speed*Math.max(.028,dt)*2.5+8)){
                if(tracks.size()>=MAX_TRACKS)tracks.removeFirst();
                track=new Track(s.id,seed+s.id*1.733+now*.61);
                tracks.add(track);prior=null;distance=0;
            }
            track.anchor=s.anchor;
            double radius=Math.clamp(s.radius*1.13,.17,.96);
            double coverage=Math.clamp(Math.pow(s.strength/.58,.30),.15,1);
            track.nodes.addLast(new Node(s.world,s.side,radius,coverage,now,prior==null?0:prior.travel+distance,Math.copySign(1,s.circulation),s.advection));
            if(track.nodes.size()>MAX_NODES)track.nodes.removeFirst();
        }
    }

    public boolean empty(){return tracks.isEmpty();}

    public void collect(double now,Point eye,List<Segment> out,int max){
        for(int ti=tracks.size()-1;ti>=0&&out.size()<max;ti--){
            var track=tracks.get(ti);
            var it=track.nodes.descendingIterator();
            if(!it.hasNext())continue;
            Node b=it.next();
            while(it.hasNext()&&out.size()<max){
                Node a=it.next();
                double ageA=Math.max(0,now-a.time),ageB=Math.max(0,now-b.time);
                double fadeA=coverage(a,ageA),fadeB=coverage(b,ageB);
                Point p=drift(a,ageA,track.phase),q=drift(b,ageB,track.phase);
                double range=Math.min(p.minus(eye).length(),q.minus(eye).length());
                if(range<188&&Math.max(fadeA,fadeB)>.012&&p.minus(q).length()>.08){
                    float far=(float)(1-smooth(142,188,range));
                    out.add(new Segment(p,q,(float)(a.radius*(1+.24*ageA)),(float)(b.radius*(1+.24*ageB)),
                            (float)fadeA*far,(float)fadeB*far,(float)(a.travel*.40*a.spin+track.phase+ageA*.6*a.spin),(float)(b.travel*.40*b.spin+track.phase+ageB*.6*b.spin)));
                }
                b=a;
            }
        }
    }

    private static double coverage(Node n,double age){
        return n.strength*smooth(.004,.125,age)*(1-smooth(.69,LIFE,age));
    }

    private static Point drift(Node n,double age,double phase){
        if(n.advection!=null)return n.world.plus(n.advection.times(age));
        double angle=n.travel*.125+n.spin*age*1.25+phase;
        double drift=Math.min(1.4,age)*n.radius;
        double vertical=Math.sin(n.travel*.092+phase*.69)*.39;
        return n.world.plus(n.side.times(Math.cos(angle)*drift*.58))
                .plus(new Point(0,Math.sin(angle)*drift*.66+age*(-.28+vertical),0));
    }

    private static double smooth(double low,double high,double value){
        double t=Math.clamp((value-low)/(high-low),0,1);
        return t*t*(3-2*t);
    }
}
