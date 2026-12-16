// SPDX-License-Identifier: MPL-2.0

package aerocore;

import java.util.*;

/** Editable planform specification. The measured footprint always remains the source. */
public record WingFit(int mode,double rootChord,double tipChord,double leadingSweep,double span,double blend) {
    public static final WingFit CUSTOM=new WingFit(0,0,0,0,0,.8);
    public static final String[] LABELS={"自定义 / 自由拟合","梯形","三角形","椭圆形","近椭圆"};
    public WingFit {
        if(mode<0||mode>4)throw new IllegalArgumentException("未知拟合方式");
        for(double v:new double[]{rootChord,tipChord,leadingSweep,span,blend})if(!Double.isFinite(v))throw new IllegalArgumentException("拟合参数必须为有限数");
        if(rootChord<0||rootChord>1024||tipChord<0||tipChord>1024||Math.abs(leadingSweep)>85||span<0||span>4096||blend<0||blend>1)throw new IllegalArgumentException("拟合参数超出范围");
        if(mode>0&&rootChord<.05)throw new IllegalArgumentException("最大/根弦不能小于0.05格");
        if(mode==2&&tipChord!=0)throw new IllegalArgumentException("三角翼梢弦必须为0");
    }
    public record Piece(UUID id,WingPlanform measured,WingPlanform shape,WingPartition.Parameters parameters){}
    public static WingPlanform clipped(WingPlanform measured,WingPartition.Cell cell){
        var patches=new ArrayList<double[]>();
        for(var r:cell.regions())for(var p:measured.patches()){var q=WingPartition.clip(p,r);if(WingPartition.area(q)>1e-9)patches.add(q);}
        return polygons(patches);
    }
    /** Cancels shared patch edges, including subdivided collinear edges. */
    public static WingPlanform polygons(List<double[]> patches){
        var lines=new TreeMap<String,List<double[]>>();
        for(var p:patches)for(int i=0;i<p.length;i+=2){int j=(i+2)%p.length;double ax=p[i],ay=p[i+1],bx=p[j],by=p[j+1],len=Math.hypot(bx-ax,by-ay);if(len<1e-9)continue;
            double dx=(bx-ax)/len,dy=(by-ay)/len;if(dx< -1e-8||Math.abs(dx)<1e-8&&dy<0){dx=-dx;dy=-dy;}double offset=-dy*ax+dx*ay;
            String key=Math.round(dx*1e7)+":"+Math.round(dy*1e7)+":"+Math.round(offset*1e7);
            lines.computeIfAbsent(key,k->new ArrayList<>()).add(new double[]{dx*ax+dy*ay,dx*bx+dy*by,dx,dy,offset});
        }
        var edges=new ArrayList<double[]>();
        for(var list:lines.values()){
            var points=new TreeSet<Double>();for(var e:list){points.add(Math.min(e[0],e[1]));points.add(Math.max(e[0],e[1]));}var ts=new ArrayList<>(points);var basis=list.getFirst();
            for(int i=0;i+1<ts.size();i++){double a=ts.get(i),b=ts.get(i+1);if(b-a<1e-8)continue;double mid=(a+b)*.5;int count=0;for(var e:list)if(mid>Math.min(e[0],e[1])-1e-9&&mid<Math.max(e[0],e[1])+1e-9)count++;
                if(count%2!=0){double dx=basis[2],dy=basis[3],off=basis[4];edges.add(new double[]{snap(dx*a-dy*off),snap(dy*a+dx*off),snap(dx*b-dy*off),snap(dy*b+dx*off)});}
            }
        }
        return new WingPlanform(patches.toArray(double[][]::new),edges.toArray(double[][]::new));
    }
    private static double snap(double value){return Math.rint(value*1e9)/1e9;}
    public static List<Piece> pieces(WingSurface surface,WingPartition partition,double centerOffset,boolean reverse){
        var out=new ArrayList<Piece>();for(var cell:partition.cells()){
            var measured=clipped(surface.planform(),cell);if(measured.area()<1e-9)continue;
            int mode=cell.parameters().fit().mode();
            // Shape parameters still follow each cell's actual blocks. Curved distributions
            // use the parent's root/tip coordinate, so an internal cut never becomes a tip.
            var fitted=mode==0?measured:mode==1?initial(mode,measured,centerOffset,false).apply(measured,centerOffset,false):
                    contextual(mode,measured,surface.planform(),centerOffset,false);
            var shape=mode==0?measured:clipped(fitted,cell);
            out.add(new Piece(cell.id(),measured,shape,cell.parameters()));
        }return joinPieces(out,partition.cuts(surface.planform()));
    }
    private record Join(double station,double front,double back,double frontSlope,double backSlope,double width){}
    /** Different families share both endpoints and tangent at a real internal cut. */
    private static List<Piece> joinPieces(List<Piece> pieces,List<WingPartition.Cut> cuts){
        var corrections=new HashMap<UUID,List<Join>>();
        var seen=new HashSet<String>();
        for(var cut:cuts){
            if(Math.abs(cut.by()-cut.ay())>1e-6)continue;
            String key=cut.first().compareTo(cut.second())<0?cut.first()+":"+cut.second():cut.second()+":"+cut.first();
            if(!seen.add(key+":"+Math.round(cut.ay()*1e7)))continue;
            var a=pieces.stream().filter(p->p.id.equals(cut.first())).findFirst().orElse(null);var b=pieces.stream().filter(p->p.id.equals(cut.second())).findFirst().orElse(null);
            if(a==null||b==null||a.parameters.fit().mode()==0&&b.parameters.fit().mode()==0)continue;
            double station=cut.ay(),wa=a.shape.bounds()[3]-a.shape.bounds()[1],wb=b.shape.bounds()[3]-b.shape.bounds()[1];
            var aa=edgeAt(a.shape,station);var bb=edgeAt(b.shape,station);if(aa==null||bb==null)continue;
            double[] target=a.parameters.fit().mode()==0?aa:b.parameters.fit().mode()==0?bb:new double[]{(aa[0]+bb[0])*.5,(aa[1]+bb[1])*.5,(aa[2]+bb[2])*.5,(aa[3]+bb[3])*.5};
            for(var p:List.of(a,b))if(p.parameters.fit().mode()!=0)corrections.computeIfAbsent(p.id,k->new ArrayList<>()).add(new Join(station,target[0],target[1],target[2],target[3],Math.max(.001,Math.min(wa,wb)*.25)));
        }
        var out=new ArrayList<Piece>();for(var p:pieces){var joins=corrections.get(p.id);if(joins==null){out.add(p);continue;}
            var patches=new ArrayList<double[]>();var bounds=p.shape.bounds();double step=(bounds[3]-bounds[1])/64;
            for(var patch:p.shape.patches())for(int band=0;band<64;band++){
                double lo=bounds[1]+step*band,hi=lo+step;
                var poly=WingPartition.clip(patch,new WingPartition.Region(List.of(new WingPartition.Plane(0,-1,-lo),new WingPartition.Plane(0,1,hi))));
                if(WingPartition.area(poly)<1e-10)continue;
                for(int k=0;k<poly.length;k+=2){double s=poly[k+1];var edge=edgeAt(p.shape,s);if(edge==null||edge[0]-edge[1]<1e-9)continue;
                    double f=edge[0],r=edge[1];
                    for(var join:joins){double distance=s-join.station,t=Math.abs(distance)/join.width;if(t>=1)continue;var start=edgeAt(p.shape,join.station);if(start==null)continue;
                        double sign=distance==0?(bounds[1]>=join.station-1e-6?1:-1):Math.signum(distance),h00=2*t*t*t-3*t*t+1,h10=t*t*t-2*t*t+t;
                        f+=(join.front-start[0])*h00+(join.frontSlope-start[2])*sign*join.width*h10;
                        r+=(join.back-start[1])*h00+(join.backSlope-start[3])*sign*join.width*h10;
                    }
                    double fraction=(poly[k]-edge[1])/(edge[0]-edge[1]);poly[k]=r+fraction*Math.max(.00001,f-r);
                }patches.add(poly);
            }out.add(new Piece(p.id,p.measured,polygons(patches),p.parameters));
        }return List.copyOf(out);
    }
    private static WingPlanform contextual(int mode,WingPlanform local,WingPlanform parent,double offset,boolean reverse){
        var whole=WingMeasurements.measure(parent,offset,reverse);var bounds=local.bounds();var patches=new ArrayList<double[]>();
        for(var branch:whole.branches()){
            double root=branch.root()-offset,tip=branch.tip()-offset,sign=Math.signum(tip-root),length=branch.length();
            double low=Math.max(bounds[1],Math.min(root,tip)),high=Math.min(bounds[3],Math.max(root,tip));if(high-low<1e-7)continue;
            int count=64;double[] ts=new double[count],cs=new double[count],qs=new double[count];double total=0,tSum=0,t2=0,qSum=0,tq=0;
            for(int i=0;i<count;i++){
                double s=low+(high-low)*(i+.5)/count,t=(s-root)*sign/length;var intervals=local.chordIntervals(s);double c=0,front=-1e30;
                for(var interval:intervals){c+=interval[1]-interval[0];front=Math.max(front,interval[1]);}
                ts[i]=t;cs[i]=c;qs[i]=front-.25*c;if(c<=1e-9)continue;
                total++;tSum+=t;t2+=t*t;qSum+=qs[i];tq+=t*qs[i];
            }
            if(total==0)continue;double den=total*t2-tSum*tSum,qSlope=Math.abs(den)>1e-12?(total*tq-tSum*qSum)/den:0,qRoot=(qSum-qSlope*tSum)/total;
            double best=Double.POSITIVE_INFINITY,fitRoot=.05,fitTip=0,fitMix=mode==3?1:0;
            for(int step=mode==4?0:mode==3?100:0;step<=(mode==4?100:mode==3?100:0);step++){
                double mix=step/100.0,aa=0,ab=0,bb=0,ac=0,bc=0;
                for(int i=0;i<count;i++)if(cs[i]>1e-9){double t=ts[i],a=mix*Math.sqrt(Math.max(0,1-t*t))+(1-mix)*(1-t),b=mode==2||mode==3?0:(1-mix)*t;aa+=a*a;ab+=a*b;bb+=b*b;ac+=a*cs[i];bc+=b*cs[i];}
                double determinant=aa*bb-ab*ab,r=determinant<1e-10?ac/Math.max(1e-9,aa):(ac*bb-bc*ab)/determinant,k=determinant<1e-10?0:(bc*aa-ac*ab)/determinant;
                if(r<.05||k<0){k=0;r=Math.max(.05,ac/Math.max(1e-9,aa));}double error=0;
                for(int i=0;i<count;i++)if(cs[i]>1e-9){double t=ts[i],c=r*(mix*Math.sqrt(Math.max(0,1-t*t))+(1-mix)*(1-t))+k*(1-mix)*t;error+=(c-cs[i])*(c-cs[i]);}
                if(error<best){best=error;fitRoot=r;fitTip=k;fitMix=mix;}
            }
            for(int i=0;i<64;i++){
                double s0=low+(high-low)*i/64,s1=low+(high-low)*(i+1)/64,t0=Math.clamp((s0-root)*sign/length,0,1),t1=Math.clamp((s1-root)*sign/length,0,1);
                double c0=fitRoot*(fitMix*Math.sqrt(Math.max(0,1-t0*t0))+(1-fitMix)*(1-t0))+fitTip*(1-fitMix)*t0;
                double c1=fitRoot*(fitMix*Math.sqrt(Math.max(0,1-t1*t1))+(1-fitMix)*(1-t1))+fitTip*(1-fitMix)*t1;
                double f0=qRoot+qSlope*t0+.25*c0,f1=qRoot+qSlope*t1+.25*c1;
                var polygon=new double[]{f0-c0,s0,f0,s0,f1,s1,f1-c1,s1};if(WingPartition.area(polygon)>1e-10)patches.add(polygon);
            }
        }return polygons(patches);
    }
    private static double[] edgeAt(WingPlanform shape,double station){
        var b=shape.bounds();double eps=Math.max(1e-7,(b[3]-b[1])*1e-5),s=Math.clamp(station,b[1]+eps,b[3]-eps);
        var intervals=shape.chordIntervals(s);if(intervals.length==0)return null;double front=intervals[intervals.length-1][1],back=intervals[0][0];
        double lo=Math.max(b[1]+eps,s-eps),hi=Math.min(b[3]-eps,s+eps);var a=shape.chordIntervals(lo);var z=shape.chordIntervals(hi);
        double fs=0,bs=0;if(a.length>0&&z.length>0&&hi>lo){fs=(z[z.length-1][1]-a[a.length-1][1])/(hi-lo);bs=(z[0][0]-a[0][0])/(hi-lo);}
        return new double[]{front+fs*(station-s),back+bs*(station-s),fs,bs};
    }
    public static WingPlanform combined(List<Piece> pieces){var p=new ArrayList<double[]>();for(var piece:pieces)p.addAll(Arrays.asList(piece.shape.patches()));return polygons(p);}
    public static WingFit initial(int mode,WingPlanform measured,double offset,boolean reverse){
        if(mode==0)return CUSTOM;var m=WingMeasurements.measure(measured,offset,reverse);
        return measured(mode,measured,offset,m.branches().getFirst());
    }
    private static WingFit measured(int mode,WingPlanform shape,double offset,WingMeasurements.Branch branch){
        int n=64;double[] chord=new double[n],front=new double[n];double cSum=0,ct=0,fSum=0,ft=0,tSum=0,t2=0;
        for(int i=0;i<n;i++){
            double t=(i+.5)/n,s=branch.root()-offset+(branch.tip()-branch.root())*t;var intervals=shape.chordIntervals(s);double c=0,f=-Double.MAX_VALUE;
            for(var interval:intervals){c+=interval[1]-interval[0];f=Math.max(f,interval[1]);}
            chord[i]=c;front[i]=f== -Double.MAX_VALUE?0:f;cSum+=c;ct+=c*t;fSum+=front[i];ft+=front[i]*t;tSum+=t;t2+=t*t;
        }
        double den=n*t2-tSum*tSum,slope=(n*ct-cSum*tSum)/den,root=Math.max(.05,(cSum-slope*tSum)/n),tip=Math.max(0,root+slope);
        if(mode==2){double num=0,div=0;for(int i=0;i<n;i++){double t=(i+.5)/n;num+=chord[i]*(1-t);div+=(1-t)*(1-t);}root=Math.max(.05,num/div);tip=0;}
        double blend=mode==3?1:.8;
        if(mode>=3){
            double best=Double.POSITIVE_INFINITY,bestRoot=root,bestTip=tip;
            for(int step=mode==3?100:0;step<=100;step++){
                double mix=step/100.0,aa=0,ab=0,bb=0,ac=0,bc=0;
                for(int i=0;i<n;i++){double t=(i+.5)/n,a=mix*Math.sqrt(1-t*t)+(1-mix)*(1-t),b=(1-mix)*t;aa+=a*a;ab+=a*b;bb+=b*b;ac+=a*chord[i];bc+=b*chord[i];}
                double determinant=aa*bb-ab*ab;double r=determinant<1e-10?ac/aa:(ac*bb-bc*ab)/determinant,k=determinant<1e-10?0:(bc*aa-ac*ab)/determinant;
                if(r<.05||k<0){k=0;r=Math.max(.05,ac/aa);}double error=0;
                for(int i=0;i<n;i++){double t=(i+.5)/n,c=r*(mix*Math.sqrt(1-t*t)+(1-mix)*(1-t))+k*(1-mix)*t;error+=(c-chord[i])*(c-chord[i]);}
                if(error<best){best=error;blend=mix;bestRoot=r;bestTip=k;}
            }root=bestRoot;tip=bestTip;
        }
        // Quarter-chord is a straight reference for ellipse families; leading
        // edge itself curves with c(d), and remains separately measurable.
        double slopeFront=(n*ft-fSum*tSum)/den;
        if(mode>=3){double sum=0,sumT=0;for(int i=0;i<n;i++){double t=(i+.5)/n,q=front[i]-.25*chord[i];sum+=q;sumT+=q*t;}slopeFront=(n*sumT-sum*tSum)/den;}
        return new WingFit(mode,root,tip,Math.clamp(Math.toDegrees(Math.atan(-slopeFront/branch.length())),-85,85),0,blend);
    }
    public double trailingSweep(double branchLength){return Math.toDegrees(Math.atan(Math.tan(Math.toRadians(leadingSweep))+(tipChord-rootChord)/Math.max(.001,branchLength)));}
    public WingPlanform apply(WingPlanform measured,double offset,boolean reverse){
        if(mode==0)return measured;
        var m=WingMeasurements.measure(measured,offset,reverse);var patches=new ArrayList<double[]>();
        for(var branch:m.branches()){
            var fitted=measured(mode,measured,offset,branch);
            double rootChord=fitted.rootChord,tipChord=fitted.tipChord,leadingSweep=fitted.leadingSweep;
            double original=branch.length();double length=span>0?span/(m.branches().size()==2?2:1):original;
            if(length>original+1e-6)throw new IllegalArgumentException("拟合展长不能越过所属分片的实测展向范围");
            double root=branch.root()-offset,sign=Math.signum(branch.tip()-branch.root()),eps=Math.min(.001,original*.001);
            var intervals=measured.chordIntervals(root+sign*eps);double leading=Arrays.stream(intervals).mapToDouble(a->a[1]).max().orElse(measured.bounds()[2]);
            int steps=mode<=2?1:64;
            for(int i=0;i<steps;i++){
                double t0=(double)i/steps,t1=(double)(i+1)/steps;
                double l0=leading-Math.tan(Math.toRadians(leadingSweep))*length*t0,l1=leading-Math.tan(Math.toRadians(leadingSweep))*length*t1;
                double c0=fitted.chord(t0),c1=fitted.chord(t1),s0=root+sign*length*t0,s1=root+sign*length*t1;
                if(mode>=3){ // Elliptical chord is centred on its swept quarter-chord reference.
                    l0+=(c0-rootChord)*.25;l1+=(c1-rootChord)*.25;
                }
                var p=new double[]{l0-c0,s0,l0,s0,l1,s1,l1-c1,s1};if(WingPartition.area(p)>1e-10)patches.add(p);
            }
        }
        return polygons(patches);
    }
    private double chord(double t){double linear=rootChord+(tipChord-rootChord)*t;if(mode<=2)return linear;double ellipse=rootChord*Math.sqrt(Math.max(0,1-t*t));return mode==3?ellipse:ellipse*blend+linear*(1-blend);}
    /** Lifting-line estimate from measured c(s), not a hard-coded shape label. */
    public static double efficiency(WingPlanform shape){return efficiency(shape,0,false);}

    /** Evaluate a reflected semispan by sampling its source, without building a second polygon mesh. */
    static double efficiencyForWing(WingPlanform shape,double offset) {
        return efficiency(shape,offset,true);
    }

    private static final class LiftingLine {
        private static final int COUNT=31;
        private static final double[] BEARING=new double[COUNT];
        private static final double[][] HARMONICS=new double[COUNT][COUNT];
        private static final double[][] MODE_SLOPES=new double[COUNT][COUNT];

        static {
            for(int i=0;i<COUNT;i++){
                double theta=Math.PI*(i+1)/(COUNT+1),sine=Math.sin(theta);
                BEARING[i]=Math.cos(theta);
                for(int j=0;j<COUNT;j++){
                    HARMONICS[i][j]=Math.sin((j+1)*theta);
                    MODE_SLOPES[i][j]=(j+1)/sine;
                }
            }
        }
    }

    private static double efficiency(WingPlanform shape,double offset,boolean reflectSemispan){
        int n=LiftingLine.COUNT;
        double low=shape.spanMin(),high=shape.spanMax(),span=high-low;
        if(span<1e-6)return 1;
        boolean mirror=reflectSemispan&&!(low+offset< -1e-9&&high+offset>1e-9);
        boolean negative=high+offset<=1e-9;
        double root=negative?high:low;
        double b=span*(mirror?2:1);
        double[][] a=new double[n][n+1];
        for(int i=0;i<n;i++){
            double bearing=LiftingLine.BEARING[i];
            double station=(low+high)*.5-span*.5*bearing;
            if(mirror){
                station=root+Math.copySign(span*Math.abs(bearing),negative?-1:1);
                if(station==root)station=Math.nextAfter(root,negative?low:high);
            }
            double c=0;
            for(var interval:shape.chordIntervals(station))c+=interval[1]-interval[0];c=Math.max(b*.00001,c);
            double chordFactor=2*b/(Math.PI*c);
            for(int j=0;j<n;j++)a[i][j]=LiftingLine.HARMONICS[i][j]*(LiftingLine.MODE_SLOPES[i][j]+chordFactor);
            a[i][n]=1;
        }
        for(int j=0;j<n;j++){
            int pivot=j;for(int i=j+1;i<n;i++)if(Math.abs(a[i][j])>Math.abs(a[pivot][j]))pivot=i;var swap=a[j];a[j]=a[pivot];a[pivot]=swap;
            if(Math.abs(a[j][j])<1e-12)return .5;double v=a[j][j];for(int k=j;k<=n;k++)a[j][k]/=v;
            for(int i=0;i<n;i++)if(i!=j){v=a[i][j];for(int k=j;k<=n;k++)a[i][k]-=v*a[j][k];}
        }
        double denominator=0;for(int i=0;i<n;i++)denominator+=(i+1)*a[i][n]*a[i][n];
        return Math.clamp(a[0][n]*a[0][n]/Math.max(1e-20,denominator),.05,1);
    }
    /** A lone semispan is mirrored for the standard isolated-wing e estimate. */
    public static WingPlanform forEfficiency(WingPlanform shape,double offset,boolean reverse){
        var m=WingMeasurements.measure(shape,offset,false);if(m.branches().size()>1)return shape;
        double root=m.branches().getFirst().root()-offset;
        var p=new ArrayList<double[]>(Arrays.asList(shape.patches()));
        for(var patch:shape.patches()){var q=patch.clone();for(int i=1;i<q.length;i+=2)q[i]=2*root-q[i];p.add(q);}
        return polygons(p);
    }
    public static double[][] quarterChord(WingPlanform shape){
        var lines=new ArrayList<double[]>();var b=shape.bounds();double previousS=0,previousX=0;boolean valid=false;
        for(int i=0;i<=64;i++){double s=b[1]+(b[3]-b[1])*(.00001+.99998*i/64),sum=0,x=0;for(var interval:shape.chordIntervals(s)){double c=interval[1]-interval[0];sum+=c;x+=c*(interval[1]-.25*c);}if(sum<=1e-9){valid=false;continue;}x/=sum;if(valid)lines.add(new double[]{previousX,previousS,x,s});previousS=s;previousX=x;valid=true;}
        return lines.toArray(double[][]::new);
    }
    /** Area-weighted mean location on each solid interval's quarter-chord. */
    public static double[] meanQuarterChord(WingPlanform shape){
        var b=shape.bounds();double area=0,c=0,s=0;
        for(int i=0;i<256;i++){double station=b[1]+(b[3]-b[1])*(i+.5)/256;for(var interval:shape.chordIntervals(station)){double width=interval[1]-interval[0];area+=width;c+=width*(interval[1]-.25*width);s+=width*station;}}
        return area>0?new double[]{c/area,s/area}:new double[2];
    }
}
