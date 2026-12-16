// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingFit;
import aerocore.WingSurface;
import aerocore.skin.Mesh;
import aerocore.skin.SkinCodec;
import java.util.List;
import org.joml.Vector3d;

final class WingFitDisplay {
   private WingFitDisplay() {
   }

   static Mesh mesh(SailWing wing, WingSettings settings) {
      List<WingFit.Piece> pieces = settings.fittedPieces(wing);
      Mesh result;
      if (pieces.stream().allMatch(p -> p.parameters().fit().mode() == 0)) {
         result = wing.mesh();
      } else {
         WingSurface s = wing.surface();
         result = new Mesh();

         for (WingFit.Piece piece : pieces) {
            result.append(s.withPlanform(piece.shape()).mesh());
         }

      }
      var surface = wing.surface();
      if (surface.pitch() != 0 || surface.roll() != 0 || surface.yaw() != 0) {
         var transform = new Installation(wing);
         for (int i = 0; i < result.vCount; i++) {
            var p = transform.point(new Vector3d(result.px[i], result.py[i], result.pz[i]));
            result.px[i] = p.x;
            result.py[i] = p.y;
            result.pz[i] = p.z;
         }
      }
      return result;
   }

   /** One transform for the published skin and planner curves. The aerodynamic solver already applies installation angles. */
   static final class Installation {
      final Vector3d center, forward, span, normal, targetForward, targetSpan, targetNormal;
      final double yawCos, yawSin;

      Installation(SailWing wing) {
         var s = wing.surface();
         Mesh nativeMesh = wing.wingMesh();
         var bounds = nativeMesh.bounds();
         center = nativeMesh.vCount == 0 ? new Vector3d(s.x(), s.y(), s.z())
             : new Vector3d((bounds[0]+bounds[3])*.5, (bounds[1]+bounds[4])*.5, (bounds[2]+bounds[5])*.5);
         if (nativeMesh.tCount > 0) center.add(surfaceCentroid(nativeMesh,center));
         var f = new Vector3d(s.forwardX(), s.forwardY(), s.forwardZ());
         var b = new Vector3d(s.spanX(), s.spanY(), s.spanZ());
         normal = new Vector3d(s.nx(), s.ny(), s.nz());
         yawCos = Math.cos(Math.toRadians(s.yaw()));
         yawSin = Math.sin(Math.toRadians(s.yaw()));
         forward = new Vector3d(f).mul(yawCos).fma(-yawSin, b);
         span = new Vector3d(b).mul(yawCos).fma(yawSin, f);
         var target = s.aerodynamicFrame();
         targetForward = new Vector3d(target[0][0], target[0][1], target[0][2]);
         targetSpan = new Vector3d(target[1][0], target[1][1], target[1][2]);
         targetNormal = new Vector3d(target[2][0], target[2][1], target[2][2]);
      }

      Vector3d point(Vector3d p) {
         p.sub(center);
         double x = p.dot(forward), y = p.dot(normal), z = p.dot(span);
         return p.set(center).fma(x, targetForward).fma(y, targetNormal).fma(z, targetSpan);
      }

      private static Vector3d surfaceCentroid(Mesh mesh, Vector3d reference) {
         var moment = new Vector3d();
         var a = new Vector3d(); var b = new Vector3d(); var c = new Vector3d();
         var ab = new Vector3d(); var ac = new Vector3d();
         double total = 0;
         for (int face = 0; face < mesh.tCount * 3; face += 3) {
            int j = mesh.tri[face], k = mesh.tri[face+1], l = mesh.tri[face+2];
            a.set(mesh.px[j],mesh.py[j],mesh.pz[j]).sub(reference);
            b.set(mesh.px[k],mesh.py[k],mesh.pz[k]).sub(reference);
            c.set(mesh.px[l],mesh.py[l],mesh.pz[l]).sub(reference);
            double area = b.sub(a,ab).cross(c.sub(a,ac)).length();
            moment.fma(area/3,a.add(b).add(c));
            total += area;
         }
         return total > 1e-12 ? moment.div(total) : moment.zero();
      }
   }

   static void refresh(AeroRegistry.ShipAero ship) {RigidIslands.refreshWings(ship);}
}
