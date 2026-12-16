// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.skin.BlockHull;
import aerocore.skin.BlockVolume;
import aerocore.skin.FitStyle;
import aerocore.skin.HullSolid;
import aerocore.skin.Mesh;
import aerocore.skin.QuadSkin;
import aerocore.skin.VisualVoxels;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.Direction.AxisDirection;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;

final class HullBlockGeometry {
   private static final int VISUAL_LIMIT = 12;
   private static final int COMPLEX_LIMIT = 10;
   private static final int SINGLE_BLOCK_PANELS = 64;
   private static final LinkedHashMap<List<BlockVolume.Box>, HullSolid> COMPLEX_COLLISION = new LinkedHashMap<>(64, 0.75F, true);
   private static final LinkedHashMap<BlockState,VisualVoxels.Geometry> FRAMED_CACHE=new LinkedHashMap<>(128,.75F,true);
   final List<BlockVolume.Box> boxes = new ArrayList<>();
   final List<HullSolid> solids = new ArrayList<>();
   private record DirectMesh(Mesh mesh,List<BlockVolume.Box> fallback){}
   private final List<DirectMesh> directMeshes=new ArrayList<>();
   private int contributingBlocks;
   int contributingBlocks(){return contributingBlocks;}
   void contributions(int count){contributingBlocks+=count;}
   final List<BlockVolume.Box> temporaryBoxes=new ArrayList<>();
   final List<HullSolid> temporarySolids=new ArrayList<>();

   void add(BlockState state, BlockGetter level, BlockPos position, BlockPos origin) {
      this.add(BuiltInRegistries.BLOCK.getKey(state.getBlock()), state, level, position, origin);
   }

   void add(ResourceLocation id, BlockState state, BlockGetter level, BlockPos position, BlockPos origin) {
      if (!state.isAir() && !ignored(state)) {
         if(id.getNamespace().equals("framedblocks")){
            VisualVoxels.Geometry framed;
            synchronized(FRAMED_CACHE){framed=FRAMED_CACHE.get(state);}
            if(framed==null){
               var aabbs=state.getCollisionShape(level,position).toAabbs();
               if(aabbs.isEmpty())aabbs=state.getShape(level,position).toAabbs();
               framed=fromAabbs(aabbs);
               synchronized(FRAMED_CACHE){FRAMED_CACHE.put(state,framed);if(FRAMED_CACHE.size()>2048)FRAMED_CACHE.remove(FRAMED_CACHE.keySet().iterator().next());}
            }
            appendGeometry(framed,position,origin);
            return;
         }
         if(id.getNamespace().equals("create_fire_control")&&id.getPath().equals("camouflaged_polyhedral_armor")){
            Mesh poly=FireControlPolyhedron.read(level,position);
            if(poly!=null&&poly.tCount>0){
               double x=position.getX()-origin.getX(),y=position.getY()-origin.getY(),z=position.getZ()-origin.getZ();poly.translate(x,y,z);
               var fallback=new ArrayList<BlockVolume.Box>();
               for(AABB a:state.getCollisionShape(level,position).toAabbs())fallback.add(new BlockVolume.Box(x+a.minX,y+a.minY,z+a.minZ,x+a.maxX,y+a.maxY,z+a.maxZ));
               directMeshes.add(new DirectMesh(poly,List.copyOf(fallback)));contributingBlocks++;return;
            }
         }
         VisualVoxels.Geometry geometry = resolve(id, PlacementGeometry.frozen(level, position, state), level, position);
         appendGeometry(geometry,position,origin);
      }
   }

   private void appendGeometry(VisualVoxels.Geometry geometry,BlockPos position,BlockPos origin){
         if (!geometry.isEmpty()) {
            this.contributingBlocks++;
            double x = (double)position.getX() - (double)origin.getX();
            double y = (double)position.getY() - (double)origin.getY();
            double z = (double)position.getZ() - (double)origin.getZ();

            for (BlockVolume.Box b : geometry.boxes()) {
               this.boxes.add(new BlockVolume.Box(x + b.minX(), y + b.minY(), z + b.minZ(), x + b.maxX(), y + b.maxY(), z + b.maxZ()));
            }

            for (HullSolid solid : geometry.solids()) {
               BlockVolume.Box b = solid.bounds();
               if (solid.isAxisAlignedBox()) {
                  this.boxes.add(new BlockVolume.Box(x + b.minX(), y + b.minY(), z + b.minZ(), x + b.maxX(), y + b.maxY(), z + b.maxZ()));
               } else {
                  this.solids.add(solid.translate(x, y, z));
               }
            }
      }
   }

   private static VisualVoxels.Geometry fromAabbs(List<AABB> aabbs){
      if(aabbs.isEmpty())return VisualBlockGeometry.EMPTY;
      var boxes=new ArrayList<BlockVolume.Box>(aabbs.size());
      for(AABB a:aabbs)if(a.getXsize()>1e-8&&a.getYsize()>1e-8&&a.getZsize()>1e-8)boxes.add(new BlockVolume.Box(a.minX,a.minY,a.minZ,a.maxX,a.maxY,a.maxZ));
      if(boxes.isEmpty())return VisualBlockGeometry.EMPTY;
      int patches=BlockHull.boxPatches(boxes,13);
      return patches>12?envelope(boxes,List.of()):new VisualVoxels.Geometry(boxes,List.of(),patches);
   }

   static boolean ignored(BlockState state) {
      return state.getBlock() instanceof LeverBlock
         || state.getBlock() instanceof ButtonBlock
         || state.getBlock() instanceof TorchBlock
         || state.getBlock() instanceof WallTorchBlock;
   }

   static VisualVoxels.Geometry resolve(ResourceLocation id, BlockState state, BlockGetter level, BlockPos position) {
      boolean slope = expectsModel(id, state);

      List<HullSolid> parametric;
      try {
         parametric = parametric(id, state);
      } catch (ClassCastException | IllegalArgumentException var15) {
         parametric = null;
      }

      VisualVoxels.Geometry visual;
      if (parametric != null) {
         visual = new VisualVoxels.Geometry(List.of(), parametric, parametric.stream().mapToInt(HullSolid::planeCount).sum());
         if (visual.isEmpty()) {
            return visual;
         }
      } else {
         try {
            visual = VisualBlockGeometry.geometry(id, state, level, position, true);
         } catch (RuntimeException var14) {
            visual = VisualBlockGeometry.EMPTY;
         }
      }

      if (slope) {
         if (visual.isEmpty()) {
            throw new IllegalArgumentException("参数化斜面缺少可用视觉几何：" + id);
         } else {
            return visual.patches() > 10 ? envelope(visual.boxes(), visual.solids()) : visual;
         }
      } else if (visual.isEmpty() || visual.patches() > 12 && (parametric == null || !id.getNamespace().equals("framedblocks"))) {
         ArrayList<BlockVolume.Box> collision = new ArrayList<>();

         for (AABB b : state.getCollisionShape(level, position).toAabbs()) {
            collision.add(new BlockVolume.Box(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ));
         }

         if (collision.isEmpty()) {
            return visual.isEmpty() ? VisualBlockGeometry.EMPTY : envelope(visual.boxes(), visual.solids());
         } else {
            int patches = BlockHull.boxPatches(collision, 10);
            if (patches <= 10) {
               return new VisualVoxels.Geometry(collision, List.of(), patches);
            } else {
               List<BlockVolume.Box> key = List.copyOf(collision);
               synchronized (COMPLEX_COLLISION) {
                  HullSolid fitted = COMPLEX_COLLISION.computeIfAbsent(key, k -> BlockHull.sixPlanes((List<BlockVolume.Box>)k, List.of()));
                  if (COMPLEX_COLLISION.size() > 4096) {
                     COMPLEX_COLLISION.pollFirstEntry();
                  }

                  return new VisualVoxels.Geometry(List.of(), List.of(fitted), 6);
               }
            }
         }
      } else {
         return visual;
      }
   }

   private static VisualVoxels.Geometry envelope(List<BlockVolume.Box> boxes, List<HullSolid> solids) {
      return new VisualVoxels.Geometry(List.of(), List.of(BlockHull.sixPlanes(boxes, solids)), 6);
   }

   Mesh fit(int budget, FitStyle style, double[] usedH) { return fit(budget, style, usedH, .08); }

   Mesh fit(int budget, FitStyle style, double[] usedH, double spacing) {
      int directPanels=directMeshes.stream().mapToInt(entry->entry.mesh().tCount).sum();
      if(directPanels+6>budget){for(var entry:directMeshes)boxes.addAll(entry.fallback());directMeshes.clear();directPanels=0;}
      if (this.boxes.isEmpty() && this.solids.isEmpty()&&directMeshes.isEmpty()) {
         return new Mesh();
      } else {
         if (this.contributingBlocks == 1 && directMeshes.isEmpty() && temporaryBoxes.isEmpty() && temporarySolids.isEmpty()) {
            budget = Math.min(budget, 64);
         }

         double h=.25;double[] bounds={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
         for(var box:boxes)include(bounds,box);for(var solid:solids)include(bounds,solid.bounds());
         Mesh fitted=new Mesh();
         if(!boxes.isEmpty()||!solids.isEmpty()){
            boolean completed=false;
            for(int attempts=0;attempts<32;attempts++){long cells=1;boolean fits=true;for(int a=0;a<3;a++){double extent=(bounds[a+3]-bounds[a])/h+12;if(!Double.isFinite(extent)||extent>512){fits=false;break;}cells*=(long)Math.ceil(extent);if(cells>1048576){fits=false;break;}}if(fits){fitted=QuadSkin.fit(filledVolume(h),Math.max(6,budget-directPanels),style,usedH,spacing);completed=true;break;}h*=1.25;}
            if(!completed)throw new IllegalArgumentException("拟合占用场超过1048576格点");
         }
         for(var entry:directMeshes)fitted.append(entry.mesh());
         return fitted;
      }
   }

   private aerocore.skin.Volume filledVolume(double h){
      var volume=BlockVolume.build(boxes,solids,h,6);if(temporaryBoxes.isEmpty()&&temporarySolids.isEmpty())return aerocore.skin.ExteriorVolume.fill(volume);
      boolean[] temporary=new boolean[volume.solid.length];for(var b:temporaryBoxes)temporary(volume,temporary,b,null);for(var solid:temporarySolids)temporary(volume,temporary,solid.bounds(),solid);
      return aerocore.skin.ExteriorVolume.fill(volume,temporary);
   }
   private static void temporary(aerocore.skin.Volume v,boolean[] temporary,BlockVolume.Box b,HullSolid solid){
      int x0=Math.max(0,(int)Math.floor((b.minX()-v.x0)/v.h)),x1=Math.min(v.nx-1,(int)Math.floor((b.maxX()-v.x0)/v.h));
      int y0=Math.max(0,(int)Math.floor((b.minY()-v.y0)/v.h)),y1=Math.min(v.ny-1,(int)Math.floor((b.maxY()-v.y0)/v.h));
      int z0=Math.max(0,(int)Math.floor((b.minZ()-v.z0)/v.h)),z1=Math.min(v.nz-1,(int)Math.floor((b.maxZ()-v.z0)/v.h));
      for(int z=z0;z<=z1;z++)for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++){double cx=v.x0+(x+.5)*v.h,cy=v.y0+(y+.5)*v.h,cz=v.z0+(z+.5)*v.h;
         if(solid==null?cx>=b.minX()&&cx<=b.maxX()&&cy>=b.minY()&&cy<=b.maxY()&&cz>=b.minZ()&&cz<=b.maxZ():solid.contains(new HullSolid.Point(cx,cy,cz)))temporary[(z*v.ny+y)*v.nx+x]=true;
      }
   }
   private static void include(double[] b,BlockVolume.Box v){b[0]=Math.min(b[0],v.minX());b[1]=Math.min(b[1],v.minY());b[2]=Math.min(b[2],v.minZ());b[3]=Math.max(b[3],v.maxX());b[4]=Math.max(b[4],v.maxY());b[5]=Math.max(b[5],v.maxZ());}
   static boolean expectsModel(ResourceLocation id, BlockState state) {
      String path = id.getPath();
      String namespace = id.getNamespace();
      boolean copy = namespace.equals("copycats")
         || namespace.equals("copyfoxies")
         || namespace.equals("copyfoxes")
         || path.contains("copycat")
         || path.contains("copyfox");
      return copy
         && (
            path.contains("slope")
               || path.contains("ramp")
               || path.contains("wedge")
               || path.contains("prism")
               || path.contains("diagonal")
               || path.contains("bevel")
               || state.getBlock().getStateDefinition().getProperty("top_width") != null
         );
   }

   static List<HullSolid> parametric(ResourceLocation id, BlockState state) {
      if (id.getNamespace().equals("framedblocks")) {
         return FramedGeometry.resolve(id.getPath(), state);
      } else if (id.getNamespace().equals("copycats")) {
         String var5 = id.getPath();

         return switch (var5) {
            case "copycat_slope", "copycat_slope_layer", "copycat_vertical_slope" -> List.of(copycat(id.getPath(), state));
            case "copycat_slice", "copycat_corner_slice", "copycat_vertical_slice" -> List.of(copycatSlice(id.getPath(), state));
            default -> null;
         };
      } else if (id.getNamespace().equals("copycat_aeronautics_sails")) {
         String var4 = id.getPath();

         return switch (var4) {
            case "copycat_sail" -> sail(direction(state, "facing"), false);
            case "copycat_symmetrical_sail" -> sail(Direction.get(AxisDirection.POSITIVE, (Axis)value(state, "axis")), true);
            default -> null;
         };
      } else if (!id.getNamespace().equals("copyfoxies") && !id.getNamespace().equals("copyfoxes")) {
         return null;
      } else {
         String var2 = id.getPath();

         return switch (var2) {
            case "copyfox_variable_slope" -> copyfoxSlope(state, false);
            case "copyfox_centered_variable_slope" -> copyfoxSlope(state, true);
            case "copyfox_edge_cut_prism" -> copyfoxCut(state, false);
            case "copyfox_edge_cut_centered_prism" -> copyfoxCut(state, true);
            default -> null;
         };
      }
   }

   private static HullSolid copycat(String kind, BlockState state) {
      Direction facing = direction(state, "facing");
      boolean vertical = kind.equals("copycat_vertical_slope");
      boolean upper = !vertical && value(state, "half").toString().equalsIgnoreCase("top");
      int layers = kind.equals("copycat_slope_layer") ? (Integer)value(state, "layers") : 4;
      double low = (double)Math.max(0, layers - 4) / 4.0;
      double high = (double)Math.min(4, layers) / 4.0;
      List<HullSolid.Point> outline = List.of(
         new HullSolid.Point(0.0, 0.0, 0.0), new HullSolid.Point(0.0, 0.0, 1.0), new HullSolid.Point(0.0, high, 1.0), new HullSolid.Point(0.0, low, 0.0)
      );
      return HullSolid.prism(outline, new HullSolid.Point(1.0, 0.0, 0.0)).transform(p -> {
         HullSolid.Point oriented = vertical ? new HullSolid.Point(1.0 - p.y(), p.x(), p.z()) : new HullSolid.Point(p.x(), upper ? 1.0 - p.y() : p.y(), p.z());
         return rotateY(oriented, (int)facing.toYRot() / 90);
      });
   }

   private static HullSolid copycatSlice(String kind, BlockState state) {
      int steps = (int)direction(state, "facing").toYRot() / 90;
      double side = (double)((Integer)value(state, "layers")).intValue() / 8.0;
      boolean vertical = kind.equals("copycat_vertical_slice");
      boolean upper = !vertical && value(state, "half").toString().equalsIgnoreCase("top");
      double x = kind.equals("copycat_slice") ? 0.0 : 1.0 - side;
      return HullSolid.box(new BlockVolume.Box(x, 0.0, 1.0 - side, 1.0, vertical ? 1.0 : side, 1.0))
         .transform(p -> rotateY(new HullSolid.Point(p.x(), upper ? 1.0 - p.y() : p.y(), p.z()), steps));
   }

   private static List<HullSolid> sail(Direction facing, boolean symmetrical) {
      if (symmetrical) {
         return List.of(sailPiece(facing, 0, 6, 0, 16, 4, 16));
      } else {
         ArrayList<HullSolid> pieces = new ArrayList<>();
         pieces.add(sailPiece(facing, 0, 9, 0, 16, 1, 16));

         for (int x : new int[]{0, 13}) {
            for (int z : new int[]{0, 13}) {
               pieces.add(sailPiece(facing, x, 5, z, 3, 4, 3));
            }
         }

         for (int edge : new int[]{0, 14}) {
            pieces.add(sailPiece(facing, 3, 6, edge, 10, 3, 2));
            pieces.add(sailPiece(facing, edge, 6, 3, 2, 3, 10));
         }

         return pieces;
      }
   }

   private static HullSolid sailPiece(Direction facing, int x, int y, int z, int w, int h, int d) {
      return HullSolid.box(
            new BlockVolume.Box((double)x / 16.0, (double)y / 16.0, (double)z / 16.0, (double)(x + w) / 16.0, (double)(y + h) / 16.0, (double)(z + d) / 16.0)
         )
         .transform(p -> {
            return switch (facing) {
               case UP -> p;
               case DOWN -> new HullSolid.Point(p.x(), 1.0 - p.y(), 1.0 - p.z());
               case SOUTH -> new HullSolid.Point(1.0 - p.x(), p.z(), p.y());
               case NORTH -> new HullSolid.Point(p.x(), p.z(), 1.0 - p.y());
               case WEST -> new HullSolid.Point(1.0 - p.y(), p.z(), 1.0 - p.x());
               case EAST -> new HullSolid.Point(p.y(), p.z(), p.x());
               default -> throw new MatchException(null, null);
            };
         });
   }

   private static List<HullSolid> copyfoxSlope(BlockState state, boolean centred) {
      Direction face = direction(state, "face");
      Direction facing = direction(state, "facing");
      if (face.getAxis() == facing.getAxis()) {
         facing = faceU(face);
      }

      int width = axis(facing);
      int thicknessAxis = axis(face);
      int length = 3 - width - thicknessAxis;
      double thickness = units(state, "thickness");
      double bottom = units(state, "bottom_width");
      double top = units(state, "top_width");
      if (bottom == 0.0 && top == 0.0) {
         return List.of();
      } else {
         double min = centred ? (1.0 - thickness) / 2.0 : (positive(face) ? 0.0 : 1.0 - thickness);
         double base = positive(facing) ? 1.0 : 0.0;
         double sign = positive(facing) ? -1.0 : 1.0;
         List<HullSolid.Point> outline = List.of(
            point(length, 0.0, width, base, thicknessAxis, min),
            point(length, 1.0, width, base, thicknessAxis, min),
            point(length, 1.0, width, base + sign * top, thicknessAxis, min),
            point(length, 0.0, width, base + sign * bottom, thicknessAxis, min)
         );
         return List.of(HullSolid.prism(outline, point(thicknessAxis, thickness, width, 0.0, length, 0.0)));
      }
   }

   private static List<HullSolid> copyfoxCut(BlockState state, boolean centred) {
      Direction face = direction(state, "facing");
      int corner = (Integer)value(state, "corner");
      double a = units(state, "u_point");
      double b = units(state, "v_point");
      double thickness = units(state, "thickness");
      boolean triangle = (Boolean)value(state, "positive_side") == ((corner & 1) == 0);
      if (!triangle || a != 0.0 && b != 0.0) {
         double[][] outline = triangle
            ? new double[][]{{0.0, 0.0}, {a, 0.0}, {0.0, b}}
            : (
               a != 0.0 && b != 0.0
                  ? new double[][]{{a, 0.0}, {1.0, 0.0}, {1.0, 1.0}, {0.0, 1.0}, {0.0, b}}
                  : new double[][]{{0.0, 0.0}, {1.0, 0.0}, {1.0, 1.0}, {0.0, 1.0}}
            );
         Direction u = faceU(face);

         Direction v = switch (face) {
            case UP -> Direction.SOUTH;
            case DOWN -> Direction.NORTH;
            default -> Direction.DOWN;
         };
         double n = centred ? (1.0 - thickness) / 2.0 : 0.0;
         ArrayList<HullSolid.Point> points = new ArrayList<>();

         for (double[] p : outline) {
            double pu = corner != 1 && corner != 2 ? p[0] : 1.0 - p[0];
            double pv = corner >= 2 ? 1.0 - p[1] : p[1];
            points.add(point(axis(u), along(u, pu), axis(v), along(v, pv), axis(face), along(face, n)));
         }

         return List.of(
            HullSolid.prism(
               points, new HullSolid.Point((double)face.getStepX() * thickness, (double)face.getStepY() * thickness, (double)face.getStepZ() * thickness)
            )
         );
      } else {
         return List.of();
      }
   }

   private static Direction faceU(Direction face) {
      return switch (face) {
         case UP, DOWN, SOUTH -> Direction.EAST;
         case NORTH -> Direction.WEST;
         case WEST -> Direction.NORTH;
         case EAST -> Direction.SOUTH;
         default -> throw new MatchException(null, null);
      };
   }

   private static HullSolid.Point rotateY(HullSolid.Point p, int steps) {
      return switch (Math.floorMod(steps, 4)) {
         case 1 -> new HullSolid.Point(1.0 - p.z(), p.y(), p.x());
         case 2 -> new HullSolid.Point(1.0 - p.x(), p.y(), 1.0 - p.z());
         case 3 -> new HullSolid.Point(p.z(), p.y(), 1.0 - p.x());
         default -> p;
      };
   }

   private static HullSolid.Point point(int a, double x, int b, double y, int c, double z) {
      double[] coord = new double[3];
      coord[a] = x;
      coord[b] = y;
      coord[c] = z;
      return new HullSolid.Point(coord[0], coord[1], coord[2]);
   }

   private static int axis(Direction direction) {
      return direction.getAxis().ordinal();
   }

   private static boolean positive(Direction direction) {
      return direction.getAxisDirection() == AxisDirection.POSITIVE;
   }

   private static double along(Direction direction, double value) {
      return positive(direction) ? value : 1.0 - value;
   }

   private static double units(BlockState state, String key) {
      return (double)((Integer)value(state, key)).intValue() / 8.0;
   }

   private static Direction direction(BlockState state, String key) {
      return (Direction)value(state, key);
   }

   private static Object value(BlockState state, String key) {
      Property<? extends Comparable<?>> property = state.getBlock().getStateDefinition().getProperty(key);
      if (property == null) {
         throw new HullBlockGeometry.UnknownParameters();
      } else {
         return state.getValue(property);
      }
   }

   static final class MissingGeometry extends IllegalArgumentException {
      MissingGeometry(ResourceLocation id) {
         super(id.toString());
      }
   }

   private static final class UnknownParameters extends IllegalArgumentException {
   }
}
