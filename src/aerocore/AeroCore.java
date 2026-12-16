// SPDX-License-Identifier: MPL-2.0

package aerocore;

public final class AeroCore {
   private static final double OSWALD = 0.85;
   // Numeric overflow guard. Gameplay forces are bounded by ImpulseBudget.
   public static final double MAX_ANGULAR_SPEED=4096.0;

   private AeroCore() {
   }

   public static AeroCore.Result solve(AeroCore.Geometry g, AeroCore.Flow flow) {
      return solve(g, flow, true);
   }

   public static AeroCore.Result solve(AeroCore.Geometry g, AeroCore.Flow flow, boolean includeInduced) {
      AeroCore.Result force = solveForces(g, flow, includeInduced);
      AerodynamicCenter.Point focus = AerodynamicCenter.calculate(g, flow, 1.0, 0.0, f -> solveForces(g, f, includeInduced));
      return AerodynamicCenter.withCenter(g, force, focus, 1.0, 0.0);
   }

   public static AeroCore.Result solveForces(AeroCore.Geometry g, AeroCore.Flow flow, boolean includeInduced) {
      return solveForces(g, flow, includeInduced, 0.0, 0.0, 0.0, includeInduced ? PhysicsSettings.DEFAULT : PhysicsSettings.PRESSURE_ONLY);
   }

   public static AeroCore.Geometry atCenter(AeroCore.Geometry g, double x, double y, double z) {
      AeroCore.Geometry copy = new AeroCore.Geometry(0);
      copy.nx = g.nx;
      copy.ny = g.ny;
      copy.nz = g.nz;
      copy.area = g.area;
      copy.cx = g.cx;
      copy.cy = g.cy;
      copy.cz = g.cz;
      copy.count = g.count;
      copy.quadrature = g.quadrature;
      copy.quad = g.quad;
      copy.exposure = g.exposure;copy.seamDrag=g.seamDrag;copy.seamSuction=g.seamSuction;copy.seamLeak=g.seamLeak;
      copy.compression = g.compression;
      copy.areaRule = g.areaRule;
      copy.pressureFrame = g.pressureFrame;
      copy.panelCorners = g.panelCorners;copy.mirrorPartners=g.mirrorPartners;
      copy.sRef = g.sRef;
      copy.span = g.span;
      copy.chord = g.chord;
      copy.hullPressureModel = g.hullPressureModel;
      copy.hullShapeAssist = g.hullShapeAssist;
      copy.hullFormDragScale = g.hullFormDragScale;
      copy.planformArea=g.planformArea;
      copy.sourceSharpness=g.sourceSharpness;copy.creaseX=g.creaseX;copy.creaseY=g.creaseY;copy.creaseZ=g.creaseZ;
      copy.originX = g.originX;
      copy.originY = g.originY;
      copy.originZ = g.originZ;
      copy.cgX = x;
      copy.cgY = y;
      copy.cgZ = z;
      return copy;
   }

   public static AeroCore.Result solveForces(
      AeroCore.Geometry g, AeroCore.Flow flow, boolean induced, double wx, double wy, double wz, PhysicsSettings settings
   ) {
      if (settings.simple()) return SimpleAerodynamics.hull(g,flow,wx,wy,wz,settings);
      var compression=settings.simulation()?g.compression.evaluateSimulation(g,flow):g.compression.evaluate(g,flow);
      return solveForces(g, flow, induced, wx, wy, wz, settings, compression);
   }

   static AeroCore.Result solveForces(
      AeroCore.Geometry g, AeroCore.Flow flow, boolean induced, double wx, double wy, double wz, PhysicsSettings settings, CompressionZones.State compression
   ) {
      double omega = Math.hypot(Math.hypot(wx,wy),wz);
      if (omega > MAX_ANGULAR_SPEED) {
         double k = MAX_ANGULAR_SPEED / omega;
         wx *= k;
         wy *= k;
         wz *= k;
         omega = MAX_ANGULAR_SPEED;
      }

      double speed = Math.sqrt(flow.vx() * flow.vx() + flow.vy() * flow.vy() + flow.vz() * flow.vz());
      double mach = speed / Math.max(1.0E-6, flow.soundSpeed());
      double alpha = Math.toDegrees(Math.atan2(-flow.vy(), Math.hypot(flow.vx(), flow.vz())));
      double vx = speed > 1.0E-9 ? flow.vx() / speed : 1.0;
      double vy = speed > 1.0E-9 ? flow.vy() / speed : 0.0;
      double vz = speed > 1.0E-9 ? flow.vz() / speed : 0.0;
      double q = 0.5 * Math.max(0.0, flow.density()) * speed * speed;
      boolean rotating = omega > 1.0E-12;
      boolean zoned = compression.layout().count() > 0;
      double baseSlope = 0.5 * AeroModel.liftSlope(mach);
      double baseHyp = AeroModel.smoothstep(6.0, 11.0, mach);
      double baseCf=settings.simulation()?AirViscosity.cf(speed,g.chord,mach,settings.airDensity(),settings.temperature())*settings.friction()/.003:settings.friction();
      double radius=0;if(settings.simulation()&&rotating)for(int i=0;i<g.count;i++)radius=Math.max(radius,Math.sqrt(Math.pow(g.cx[i]-g.cgX,2)+Math.pow(g.cy[i]-g.cgY,2)+Math.pow(g.cz[i]-g.cgZ,2)));
      AirViscosity.Table viscosity=settings.simulation()&&rotating?new AirViscosity.Table(speed+omega*(radius+g.chord),g.chord,flow.soundSpeed(),settings.airDensity(),settings.temperature()):null;
      double fx = 0.0;
      double fy = 0.0;
      double fz = 0.0;
      double tx = 0.0;
      double ty = 0.0;
      double tz = 0.0;
      double frx = 0.0;
      double fry = 0.0;
      double frz = 0.0;
      double liftArea = 0.0;
      double frontalArea = 0.0;
      double wettedArea = 0.0;
      double formArea=0.0,formX=0.0,formY=0.0,formZ=0.0;
      double pressureDrag=0.0;
      boolean formModel=settings.simulation()&&g.hullPressureModel&&g.hullShapeAssist>0&&mach<1.3;
      double foremost=Double.POSITIVE_INFINITY, aftmost=Double.NEGATIVE_INFINITY, taperProjection=0;
      double lx=-vy*vx, ly=1-vy*vy, lz=-vy*vz;
      double ll=Math.sqrt(lx*lx+ly*ly+lz*lz);
      if(ll>1e-9){lx/=ll;ly/=ll;lz/=ll;}
      else {lx=0;ly=0;lz=0;}
      double liftMx=0,liftMy=0,liftMz=0;
      double inducedWeight=0,inducedMx=0,inducedMy=0,inducedMz=0;

      for (int i = 0; i < g.count; i++) {
         int pressureIndex=zoned?compression.pressureIndex(i):-1;
         double regionCp=compression.coefficientAt(pressureIndex);
         double crossflow=Double.isNaN(regionCp)?1:compression.crossflowAt(pressureIndex);
         double attachment=Double.isNaN(regionCp)?0:compression.attachmentAt(pressureIndex);
         int samples = rotating && g.quad[i] ? 4 : 1;

         for (int sample = 0; sample < samples; sample++) {
            double rx = (double)g.cx[i] - g.cgX;
            double ry = (double)g.cy[i] - g.cgY;
            double rz = (double)g.cz[i] - g.cgZ;
            if (samples == 4) {
               double u = (sample & 1) == 0 ? -1.0 : 1.0;
               double v = (sample & 2) == 0 ? -1.0 : 1.0;
               double uv = u * v;
               rx += u * (double)g.quadrature[0][i] + v * (double)g.quadrature[3][i] + uv * (double)g.quadrature[6][i];
               ry += u * (double)g.quadrature[1][i] + v * (double)g.quadrature[4][i] + uv * (double)g.quadrature[7][i];
               rz += u * (double)g.quadrature[2][i] + v * (double)g.quadrature[5][i] + uv * (double)g.quadrature[8][i];
            }

            double ux = flow.vx() + wy * rz - wz * ry;
            double uy = flow.vy() + wz * rx - wx * rz;
            double uz = flow.vz() + wx * ry - wy * rx;
            double localSpeed = rotating ? Math.sqrt(ux * ux + uy * uy + uz * uz) : speed;
            double area = (double)(g.area[i] / (float)samples);
            wettedArea += area;
            liftArea += area * (double)Math.abs(g.ny[i]);
            frontalArea += area * Math.max(0.0, (double)g.nx[i] * vx + (double)g.ny[i] * vy + (double)g.nz[i] * vz);
            double normalAlong=(double)g.nx[i]*vx+(double)g.ny[i]*vy+(double)g.nz[i]*vz;
            if(formModel&&normalAlong<0&&sample==0){
               double projected=-normalAlong*g.area[i]*(g.exposure==null?1:Math.clamp(g.exposure[i],0,1));
               if(projected>0){
                  double along=g.cx[i]*vx+g.cy[i]*vy+g.cz[i]*vz;
                  formArea+=projected;formX+=projected*g.cx[i];formY+=projected*g.cy[i];formZ+=projected*g.cz[i];
                  foremost=Math.min(foremost,along);aftmost=Math.max(aftmost,along);
                  if(normalAlong<-.08&&normalAlong>-.92)taperProjection+=projected*(1+normalAlong);
               }
            }
            if (!(localSpeed < 1.0E-9)) {
               double dot = ux * (double)g.nx[i] + uy * (double)g.ny[i] + uz * (double)g.nz[i];
               double sn = dot / localSpeed;
               double localMach = localSpeed / Math.max(1.0E-6, flow.soundSpeed());
               double kLin = rotating ? 0.5 * AeroModel.liftSlope(localMach) : baseSlope;
               double hyp = rotating ? AeroModel.smoothstep(6.0, 11.0, localMach) : baseHyp;
               double regionWeight=attachment==0?0:attachment*compressionWeight(localMach);
               double cp = regionWeight==1?regionCp:sn > 0.0 ? (1.0 - hyp) * kLin * sn + hyp * 2.0 * sn * sn : (1.0 - hyp) * Math.max(-settings.suction(), kLin * sn);
               if (regionWeight<1&&sn > 0.0 && localMach > 1.0) {
                  double fallback=(1.0-AeroModel.smoothstep(1,2,localMach))*kLin*sn
                      +AeroModel.smoothstep(1,2,localMach)*2*sn*sn;
                  cp=settings.simulation()?fallback:Shock.compressionCp(localMach,Math.asin(Math.min(1,sn)),kLin*sn);
               }
               if(regionWeight>0&&regionWeight<1)cp+=(regionCp-cp)*regionWeight;
               cp+=vortexCp(g,i,ux,uy,uz,sn,settings);

               double exposure = g.exposure == null ? 1.0 : g.exposure[i];
               if(g.seamLeak!=null)cp*=1-Math.clamp(g.seamLeak[i],0,1)*.65;
               if(g.seamSuction!=null)cp-=g.seamSuction[i]*(1-sn*sn);
               double pressure = -cp * exposure * 0.5 * Math.max(0.0, flow.density()) * localSpeed * localSpeed * area;
               double px = pressure * (double)g.nx[i];
               double py = pressure * (double)g.ny[i];
               double pz = pressure * (double)g.nz[i];
               if(crossflow<1&&regionWeight>0){
                  double along=(px*ux+py*uy+pz*uz)/(localSpeed*localSpeed);
                  double loss=(1-crossflow)*regionWeight;
                  px-=loss*(px-along*ux);py-=loss*(py-along*uy);pz-=loss*(pz-along*uz);
               }
               if(g.hullPressureModel){
                  // First-order pressure recovery correction, not a global force scale: lift is unchanged.
                  // Fade to the unscaled shock solution above Mach 1.3. Friction/seams keep separate laws.
                  // Pressure-derived cross-stream force remains intact. The subsonic axial
                  // pressure coefficient is replaced by the calibrated geometry term below.
                  double blend=AeroModel.smoothstep(.8,1.3,localMach);
                  double recovery=(1-blend)*(g.hullShapeAssist<=0?settings.hullFormDragScale():0)+blend;
                  if(g.hullShapeAssist<=0&&settings.simulation()&&sn<0){
                     double aft=AeroModel.smoothstep(0,.65,-(g.cx[i]*ux+g.cy[i]*uy+g.cz[i]*uz)/(localSpeed*Math.max(.5,g.chord)));
                     recovery*=1-.18*aft*(1-blend);
                  }
                  double stream=(px*ux+py*uy+pz*uz)/(localSpeed*localSpeed);
                  px+=(recovery-1)*stream*ux;py+=(recovery-1)*stream*uy;pz+=(recovery-1)*stream*uz;
               }
               if(formModel)pressureDrag-=px*vx+py*vy+pz*vz;
               if(g.seamDrag!=null) {
                  double drag=-g.seamDrag[i]*exposure*.5*Math.max(0,flow.density())*localSpeed*area;
                  px+=drag*ux;py+=drag*uy;pz+=drag*uz;
               }
               // Stall scales each panel's signed lift contribution. Induction is apportioned
               // by local lift loading squared per unit area and acts along the reference stream.
               double panelLift=px*lx+py*ly+pz*lz;
               liftMx+=panelLift*(ry*lz-rz*ly);
               liftMy+=panelLift*(rz*lx-rx*lz);
               liftMz+=panelLift*(rx*ly-ry*lx);
               if(induced && area>0){
                  double loading=panelLift*panelLift/area;
                  inducedWeight+=loading;
                  inducedMx+=loading*(rz*vy-ry*vz);
                  inducedMy+=loading*(rx*vz-rz*vx);
                  inducedMz+=loading*(ry*vx-rx*vy);
               }
               fx += px;
               fy += py;
               fz += pz;
               tx += ry * pz - rz * py;
               ty += rz * px - rx * pz;
               tz += rx * py - ry * px;
               double sx = ux - dot * (double)g.nx[i];
               double sy = uy - dot * (double)g.ny[i];
               double sz = uz - dot * (double)g.nz[i];
               double tangent = Math.sqrt(sx * sx + sy * sy + sz * sz);
               double cf=viscosity==null?baseCf:viscosity.at(localSpeed)*settings.friction()/.003;
               double friction = -exposure * cf * 0.5 * Math.max(0.0, flow.density()) * tangent * area;
               frx += friction * sx;
               fry += friction * sy;
               frz += friction * sz;
               tx += friction * (ry * sz - rz * sy);
               ty += friction * (rz * sx - rx * sz);
               tz += friction * (rx * sy - ry * sx);
            }
         }
      }

      double formDrag=0;
      if(formModel&&formArea>0){
         double tipArea=0,tipTolerance=Math.max(1e-4,Math.min(.02,(aftmost-foremost)*.005));
         for(int i=0;i<g.count;i++){
            double axial=-(g.nx[i]*vx+g.ny[i]*vy+g.nz[i]*vz);
            if(axial>.90&&g.cx[i]*vx+g.cy[i]*vy+g.cz[i]*vz<=foremost+tipTolerance)
               tipArea+=axial*g.area[i]*(g.exposure==null?1:Math.clamp(g.exposure[i],0,1))/(rotating&&g.quad[i]?4:1);
         }
         double bluntness=Math.clamp(tipArea/Math.max(1e-9,formArea),0,1);
         double taperQuality=Math.clamp(taperProjection/Math.max(1e-9,formArea),0,1);
         double cdForm=(.1+.9*bluntness)*(1-.10*taperQuality);
         double subsonicBlend=1-AeroModel.smoothstep(.8,1.3,mach);
         double legacyScale=Math.clamp(g.hullFormDragScale/.35,0,5);
         double targetFormDrag=q*formArea*cdForm*Math.clamp(g.hullShapeAssist,0,2)*legacyScale*subsonicBlend;
         double existingDrag=pressureDrag-frx*vx-fry*vy-frz*vz;
         formDrag=Math.max(0,targetFormDrag-existingDrag);
         double cx=formX/formArea-g.cgX,cy=formY/formArea-g.cgY,cz=formZ/formArea-g.cgZ;
         fx-=formDrag*vx;fy-=formDrag*vy;fz-=formDrag*vz;
         tx+=cy*(-formDrag*vz)-cz*(-formDrag*vy);
         ty+=cz*(-formDrag*vx)-cx*(-formDrag*vz);
         tz+=cx*(-formDrag*vy)-cy*(-formDrag*vx);
      }

      double lift=fx*lx+fy*ly+fz*lz;
      double denominator = q * Math.max(0.001, g.sRef);
      double raw = denominator > 1.0E-9 ? lift / denominator : 0.0;
      double maximum = settings.liftLimit(1.35, mach, 0.0);
      boolean pressureHull=settings.simulation()&&g.hullPressureModel;
      boolean stalled = !pressureHull&&Math.abs(raw) > maximum;
      // A bluff body's frontal reference area cannot impose a wing CLmax on pressure-integrated body lift.
      double cl = pressureHull?raw:StallEnvelope.limit(raw, maximum, AeroModel.liftSlope(mach), settings.stallRetention());
      double delta = (cl - raw) * denominator;

      double cdi = induced && speed > 1.0E-6 ? AeroModel.inducedDrag(cl, g.aspectRatio(), settings.oswald()) : 0.0;
      double extra = cdi * denominator;
      double correctionX=delta*lx-extra*vx, correctionY=delta*ly-extra*vy, correctionZ=delta*lz-extra*vz;
      fx += frx + correctionX;
      fy += fry + correctionY;
      fz += frz + correctionZ;
      if(Math.abs(lift)>1e-12){
         double retention=delta/lift;
         tx+=retention*liftMx;
         ty+=retention*liftMy;
         tz+=retention*liftMz;
      }
      if(inducedWeight>0){
         double distributed=extra/inducedWeight;
         tx+=distributed*inducedMx;
         ty+=distributed*inducedMy;
         tz+=distributed*inducedMz;
      }
      double wave=settings.simulation()?q*settings.waveDragScale()*g.simulationWaveDragArea(vx,vy,vz,mach):0;
      fx-=wave*vx;fy-=wave*vy;fz-=wave*vz;
      double drag = -(fx * vx + fy * vy + fz * vz);
      double cd = denominator > 1.0E-9 ? drag / denominator : 0.0;
      return new AeroCore.Result(
         fx,
         fy,
         fz,
         tx,
         ty,
         tz,
         cl,
         cd,
         g.cgX,
         0.0,
         mach,
         alpha,
         stalled,
         liftArea,
         frontalArea,
         wettedArea,
         q > 1.0E-9 ? drag / q : 0.0,
         frontalArea / Math.max(0.001, g.sRef)
      );
   }

   /** Region solutions first exist at M=1.3. Match both pressure and wing downstream states continuously. */
   public static double compressionWeight(double mach){return AeroModel.smoothstep(1.3,1.5,mach);}
   public static double vortexCp(Geometry g,int i,double ux,double uy,double uz,double sn,PhysicsSettings settings){
      if(!settings.simulation()||g.sourceSharpness==null||sn>=0)return 0;
      double speed=Math.sqrt(ux*ux+uy*uy+uz*uz);if(speed<1e-7)return 0;
      double upstream=(g.cx[i]*ux+g.cy[i]*uy+g.cz[i]*uz)/(speed*Math.max(.5,g.chord));
      double leading=AeroModel.smoothstep(-.15,.25,upstream),alongEdge=(ux*g.creaseX[i]+uy*g.creaseY[i]+uz*g.creaseZ[i])/speed;
      return -.85*g.sourceSharpness[i]*leading*Math.sqrt(Math.max(0,1-alongEdge*alongEdge))*sn*sn*(1-AeroModel.smoothstep(.65,.95,-sn));
   }

   public static record Flow(double vx, double vy, double vz, double density, double soundSpeed) {
   }

   public static final class Geometry {
      public float[] nx;
      public float[] sourceSharpness,creaseX,creaseY,creaseZ;
      public double planformArea;
      public float[] ny;
      public float[] nz;
      public float[] area;
      public float[] cx;
      public float[] cy;
      public float[] cz;
      public int[] mirrorPartners;
      public float[][] quadrature;
      public boolean[] quad;
      public double[] exposure;
      public double[] seamDrag,seamSuction,seamLeak;
      public CompressionZones compression = CompressionZones.EMPTY;
      public AreaRule areaRule = AreaRule.EMPTY;
      public FlowFrame pressureFrame = FlowFrame.IDENTITY;
      double waveDragArea(double x,double y,double z,double mach) {
         if(pressureFrame==FlowFrame.IDENTITY)return areaRule.dragArea(x,y,z,mach);
         var local=pressureFrame.localDirection(new CompressionZones.Point(x,y,z));
         return areaRule.dragArea(local.x(),local.y(),local.z(),mach);
      }
      double simulationWaveDragArea(double x,double y,double z,double mach) {
         if(pressureFrame==FlowFrame.IDENTITY)return areaRule.simulationDragArea(x,y,z,mach);
         var local=pressureFrame.localDirection(new CompressionZones.Point(x,y,z));
         return areaRule.simulationDragArea(local.x(),local.y(),local.z(),mach);
      }
      public CompressionZones.Point[][] panelCorners;
      public int count;
      public double sRef = 1.0;
      public double span = 1.0;
      public double chord = 1.0;
      public double cgX;
      public double cgY;
      public double cgZ;
      /** Exposed fitted hulls use the form-drag calibration; standalone analytical plates retain their law. */
      public boolean hullPressureModel;
      /** User controlled fitted-hull form-drag multiplier; defaults to neutral. */
      public double hullShapeAssist = 1.0;
      public double hullFormDragScale = .35;
      public double originX;
      public double originY;
      public double originZ;

      public Geometry(int capacity) {
         this.nx = new float[capacity];
         this.ny = new float[capacity];
         this.nz = new float[capacity];
         this.area = new float[capacity];
         this.cx = new float[capacity];
         this.cy = new float[capacity];
         this.cz = new float[capacity];
         this.quadrature = new float[9][capacity];
         this.quad = new boolean[capacity];
      }

      public AeroCore.Geometry add(double nx, double ny, double nz, double area, double cx, double cy, double cz) {
         double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
         if (len < 1.0E-9) {
            return this;
         } else {
            int i = this.count;
            this.nx[i] = (float)(nx / len);
            this.ny[i] = (float)(ny / len);
            this.nz[i] = (float)(nz / len);
            this.area[i] = (float)area;
            this.cx[i] = (float)cx;
            this.cy[i] = (float)cy;
            this.cz[i] = (float)cz;
            this.count++;
            return this;
         }
      }

      public double aspectRatio() {
         return this.span * this.span / this.sRef;
      }

      public void quadOffsets(int panel, double[][] p) {
         for (int axis = 0; axis < 3; axis++) {
            this.quadrature[axis][panel] = (float)((-p[0][axis] + p[1][axis] + p[2][axis] - p[3][axis]) / (4.0 * Math.sqrt(3.0)));
            this.quadrature[3 + axis][panel] = (float)((-p[0][axis] - p[1][axis] + p[2][axis] + p[3][axis]) / (4.0 * Math.sqrt(3.0)));
            this.quadrature[6 + axis][panel] = (float)((p[0][axis] - p[1][axis] + p[2][axis] - p[3][axis]) / 12.0);
         }

         this.quad[panel] = true;
      }
   }

   public static record Result(
      double fx,
      double fy,
      double fz,
      double tx,
      double ty,
      double tz,
      double cl,
      double cd,
      double acX,
      double staticMargin,
      double mach,
      double alphaDeg,
      boolean stalled,
      double liftArea,
      double frontalArea,
      double wettedArea,
      double dragArea,
      double bluntness
   ) {
   }
}
