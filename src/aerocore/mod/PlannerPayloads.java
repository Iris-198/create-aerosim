// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingPartition;
import aerocore.mod.WingSettings.Missing;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
import net.minecraft.resources.ResourceLocation;

public final class PlannerPayloads {
   public static final UUID NONE = new UUID(0L, 0L);
   public static final int VALUE_COUNT = 116;
   public static final int MAX_EDGES = 8192;
   public static final int MAX_MATERIALS = 4096;

   private static PlannerPayloads.PartitionView partition(FriendlyByteBuf b) {
      int n = b.readVarInt();
      if (n >= 0 && n <= 16) {
         ArrayList<WingPartition.Cell> cells = new ArrayList<>();
         ArrayList<WingPartition.Measurement> areas = new ArrayList<>();
         int totalRegions = 0;
         int i = 0;

         while (i < n) {
            UUID id = b.readUUID();
            double area = b.readDouble();
            if (Double.isFinite(area) && !(area < 0.0)) {
               areas.add(new WingPartition.Measurement(id, area));
               WingPartition.Parameters params = new WingPartition.Parameters(b.readInt(), b.readInt(), b.readDouble(), b.readDouble(), WingFitCodec.read(b));
               int nr = b.readVarInt();
               if (nr >= 1 && nr <= 128 && (totalRegions += nr) <= 128) {
                  ArrayList<WingPartition.Region> regions = new ArrayList<>();

                  for (int j = 0; j < nr; j++) {
                     int np = b.readVarInt();
                     if (np < 0 || np > 32) {
                        throw new IllegalArgumentException("too many planes");
                     }

                     ArrayList<WingPartition.Plane> planes = new ArrayList<>();

                     for (int k = 0; k < np; k++) {
                        planes.add(new WingPartition.Plane(b.readDouble(), b.readDouble(), b.readDouble()));
                     }

                     regions.add(new WingPartition.Region(planes));
                  }

                  cells.add(new WingPartition.Cell(id, regions, params));
                  i++;
                  continue;
               }

               throw new IllegalArgumentException("too many regions");
            }

            throw new IllegalArgumentException("invalid cell area");
         }

         if (cells.stream().map(WingPartition.Cell::id).distinct().count() != (long)cells.size()) {
            throw new IllegalArgumentException("duplicate cell id");
         } else {
            i = b.readVarInt();
            if (i >= 0 && i <= 4096) {
               ArrayList<WingPartition.Cut> cuts = new ArrayList<>();
               Set<UUID> ids = cells.stream().map(WingPartition.Cell::id).collect(Collectors.toSet());

               for (int ix = 0; ix < i; ix++) {
                  double ax = b.readDouble();
                  double ay = b.readDouble();
                  double bx = b.readDouble();
                  double by = b.readDouble();

                  for (double v : new double[]{ax, ay, bx, by}) {
                     if (!Double.isFinite(v)) {
                        throw new IllegalArgumentException("invalid cut");
                     }
                  }

                  UUID a = b.readUUID();
                  UUID c = b.readUUID();
                  if (!ids.contains(a) || !ids.contains(c) || a.equals(c)) {
                     throw new IllegalArgumentException("invalid cut cells");
                  }

                  cuts.add(new WingPartition.Cut(ax, ay, bx, by, a, c));
               }

               boolean undo = b.readBoolean();
               boolean redo = b.readBoolean();
               String message = b.readUtf(160);
               int nf = b.readVarInt();
               if (nf >= 0 && nf <= 16) {
                  ArrayList<PlannerPayloads.FitView> fits = new ArrayList<>();

                  for (int ix = 0; ix < nf; ix++) {
                     UUID id = b.readUUID();
                     int mode = b.readVarInt();
                     if (!ids.contains(id) || mode < 0 || mode > 4) {
                        throw new IllegalArgumentException("invalid fitted cell");
                     }

                     double[][] edges = lines(b, 8192);
                     double[][] quarter = lines(b, 64);
                     double[] vx = new double[9];

                     for (int j = 0; j < vx.length; j++) {
                        vx[j] = b.readDouble();
                        if (!Double.isFinite(vx[j])) {
                           throw new IllegalArgumentException("invalid fit measurement");
                        }
                     }

                     fits.add(new PlannerPayloads.FitView(id, mode, edges, quarter, vx[0], vx[1], vx[2], vx[3], vx[4], vx[5], vx[6], vx[7], vx[8]));
                  }

                  return new PlannerPayloads.PartitionView(cells, areas, cuts, undo, redo, message, fits);
               } else {
                  throw new IllegalArgumentException("invalid fitted pieces");
               }
            } else {
               throw new IllegalArgumentException("too many cuts");
            }
         }
      } else {
         throw new IllegalArgumentException("too many cells");
      }
   }

   private static void partition(FriendlyByteBuf b, PlannerPayloads.PartitionView p) {
      if (p.cells.size() <= 16 && p.cuts.size() <= 4096 && p.areas.size() == p.cells.size()) {
         b.writeVarInt(p.cells.size());

         for (int i = 0; i < p.cells.size(); i++) {
            WingPartition.Cell cell = p.cells.get(i);
            b.writeUUID(cell.id());
            b.writeDouble(p.areas.get(i).area());
            WingPartition.Parameters params = cell.parameters();
            b.writeInt(params.profile());
            b.writeInt(params.symmetry());
            b.writeDouble(params.liftScale());
            b.writeDouble(params.dragScale());
            WingFitCodec.write(b, params.fit());
            b.writeVarInt(cell.regions().size());

            for (WingPartition.Region r : cell.regions()) {
               b.writeVarInt(r.planes().size());

               for (WingPartition.Plane plane : r.planes()) {
                  b.writeDouble(plane.x());
                  b.writeDouble(plane.y());
                  b.writeDouble(plane.offset());
               }
            }
         }

         b.writeVarInt(p.cuts.size());

         for (WingPartition.Cut cut : p.cuts) {
            b.writeDouble(cut.ax());
            b.writeDouble(cut.ay());
            b.writeDouble(cut.bx());
            b.writeDouble(cut.by());
            b.writeUUID(cut.first());
            b.writeUUID(cut.second());
         }

         b.writeBoolean(p.undo);
         b.writeBoolean(p.redo);
         b.writeUtf(p.message, 160);
         b.writeVarInt(p.fits.size());

         for (PlannerPayloads.FitView f : p.fits) {
            b.writeUUID(f.cell);
            b.writeVarInt(f.mode);
            lines(b, f.edges, 8192);
            lines(b, f.quarter, 64);

            for (double v : new double[]{f.root, f.tip, f.span, f.leadingSweep, f.trailingSweep, f.efficiency, f.blend, f.meanQuarter, f.meanSpan}) {
               b.writeDouble(v);
            }
         }
      } else {
         throw new IllegalArgumentException("invalid partition view");
      }
   }

   private static double[][] lines(FriendlyByteBuf b, int max) {
      int n = b.readVarInt();
      if (n >= 0 && n <= max) {
         double[][] out = new double[n][4];

         for (double[] line : out) {
            for (int j = 0; j < 4; j++) {
               line[j] = b.readDouble();
               if (!Double.isFinite(line[j]) || Math.abs(line[j]) > 1.0E8) {
                  throw new IllegalArgumentException("invalid fit line");
               }
            }
         }

         return out;
      } else {
         throw new IllegalArgumentException("too many fit lines");
      }
   }

   private static void lines(FriendlyByteBuf b, double[][] lines, int max) {
      if (lines.length > max) {
         throw new IllegalArgumentException("too many fit lines");
      } else {
         b.writeVarInt(lines.length);

         for (double[] line : lines) {
            for (double v : line) {
               b.writeDouble(v);
            }
         }
      }
   }

   private PlannerPayloads() {
   }

   private static ResourceLocation id(String name) {
      return ResourceLocation.fromNamespaceAndPath("aerodynamics", name);
   }

   private static List<UUID> ids(FriendlyByteBuf b, int max) {
      int n = b.readVarInt();
      if (n >= 0 && n <= max) {
         ArrayList<UUID> ids = new ArrayList<>();

         for (int i = 0; i < n; i++) {
            ids.add(b.readUUID());
         }

         return List.copyOf(ids);
      } else {
         throw new IllegalArgumentException("planner list too large");
      }
   }

   private static void ids(FriendlyByteBuf b, List<UUID> ids, int max) {
      if (ids.size() > max) {
         throw new IllegalArgumentException("planner list too large");
      } else {
         b.writeVarInt(ids.size());

         for (UUID id : ids) {
            b.writeUUID(id);
         }
      }
   }

   private static long[] positions(FriendlyByteBuf b) {
      int n = b.readVarInt();
      if (n >= 0 && n <= 4096) {
         long[] a = new long[n];

         for (int i = 0; i < n; i++) {
            a[i] = b.readLong();
         }

         return a;
      } else {
         throw new IllegalArgumentException("selection too large");
      }
   }

   private static void positions(FriendlyByteBuf b, long[] a) {
      if (a.length > 4096) {
         throw new IllegalArgumentException("selection too large");
      } else {
         b.writeVarInt(a.length);

         for (long p : a) {
            b.writeLong(p);
         }
      }
   }

   private static double[] pose(FriendlyByteBuf b) {
      double[] p = new double[13];

      for (int i = 0; i < 13; i++) {
         p[i] = b.readDouble();
         if (!Double.isFinite(p[i])) {
            throw new IllegalArgumentException("invalid pose");
         }
      }

      return p;
   }

   private static void pose(FriendlyByteBuf b, double[] p) {
      if (p.length != 13) {
         throw new IllegalArgumentException("invalid pose");
      } else {
         for (double v : p) {
            if (!Double.isFinite(v)) {
               throw new IllegalArgumentException("invalid pose");
            }

            b.writeDouble(v);
         }
      }
   }

   public static record Bindings(List<UUID> ships, int selected) implements CustomPacketPayload {
      public static final Type<PlannerPayloads.Bindings> TYPE = new Type(PlannerPayloads.id("planner_bindings"));
      public static final StreamCodec<FriendlyByteBuf, PlannerPayloads.Bindings> CODEC = new StreamCodec<FriendlyByteBuf, PlannerPayloads.Bindings>() {
         public PlannerPayloads.Bindings decode(FriendlyByteBuf b) {
            return new PlannerPayloads.Bindings(PlannerPayloads.ids(b, PlannerPlayerData.MAX_BODIES), b.readVarInt());
         }

         public void encode(FriendlyByteBuf b, PlannerPayloads.Bindings p) {
            PlannerPayloads.ids(b, p.ships, PlannerPlayerData.MAX_BODIES);
            b.writeVarInt(p.selected);
         }
      };

      public Bindings(List<UUID> ships, int selected) {
         ships = List.copyOf(ships);
         this.ships = ships;
         this.selected = selected;
      }

      public Type<PlannerPayloads.Bindings> type() {
         return TYPE;
      }
   }

   public static record Edit(int containerId, UUID token, UUID ship, UUID wing, long revision, int action) implements CustomPacketPayload {
      public static final Type<PlannerPayloads.Edit> TYPE = new Type(PlannerPayloads.id("planner_edit"));
      public static final StreamCodec<FriendlyByteBuf, PlannerPayloads.Edit> CODEC = new StreamCodec<FriendlyByteBuf, PlannerPayloads.Edit>() {
         public PlannerPayloads.Edit decode(FriendlyByteBuf b) {
            return new PlannerPayloads.Edit(b.readVarInt(), b.readUUID(), b.readUUID(), b.readUUID(), b.readLong(), b.readVarInt());
         }

         public void encode(FriendlyByteBuf b, PlannerPayloads.Edit p) {
            b.writeVarInt(p.containerId);
            b.writeUUID(p.token);
            b.writeUUID(p.ship);
            b.writeUUID(p.wing);
            b.writeLong(p.revision);
            b.writeVarInt(p.action);
         }
      };

      public Type<PlannerPayloads.Edit> type() {
         return TYPE;
      }
   }

   public static record FitEdit(int menu, UUID token, UUID ship, UUID wing, long revision, UUID cell, int mode) implements CustomPacketPayload {
      public static final Type<PlannerPayloads.FitEdit> TYPE = new Type(PlannerPayloads.id("planner_fit"));
      public static final StreamCodec<FriendlyByteBuf, PlannerPayloads.FitEdit> CODEC = new StreamCodec<FriendlyByteBuf, PlannerPayloads.FitEdit>() {
         public PlannerPayloads.FitEdit decode(FriendlyByteBuf b) {
            return new PlannerPayloads.FitEdit(b.readVarInt(), b.readUUID(), b.readUUID(), b.readUUID(), b.readLong(), b.readUUID(), b.readVarInt());
         }

         public void encode(FriendlyByteBuf b, PlannerPayloads.FitEdit p) {
            b.writeVarInt(p.menu);
            b.writeUUID(p.token);
            b.writeUUID(p.ship);
            b.writeUUID(p.wing);
            b.writeLong(p.revision);
            b.writeUUID(p.cell);
            b.writeVarInt(p.mode);
         }
      };

      public Type<PlannerPayloads.FitEdit> type() {
         return TYPE;
      }
   }

   public static record FitView(
      UUID cell,
      int mode,
      double[][] edges,
      double[][] quarter,
      double root,
      double tip,
      double span,
      double leadingSweep,
      double trailingSweep,
      double efficiency,
      double blend,
      double meanQuarter,
      double meanSpan
   ) {
      public FitView(
         UUID cell,
         int mode,
         double[][] edges,
         double[][] quarter,
         double root,
         double tip,
         double span,
         double leadingSweep,
         double trailingSweep,
         double efficiency,
         double blend,
         double meanQuarter,
         double meanSpan
      ) {
         edges = Arrays.stream(edges).map(rec$ -> (double[])((double[])rec$).clone()).toArray(double[][]::new);
         quarter = Arrays.stream(quarter).map(rec$ -> (double[])((double[])rec$).clone()).toArray(double[][]::new);
         this.cell = cell;
         this.mode = mode;
         this.edges = edges;
         this.quarter = quarter;
         this.root = root;
         this.tip = tip;
         this.span = span;
         this.leadingSweep = leadingSweep;
         this.trailingSweep = trailingSweep;
         this.efficiency = efficiency;
         this.blend = blend;
         this.meanQuarter = meanQuarter;
         this.meanSpan = meanSpan;
      }

      @Override
      public boolean equals(Object o) {
         if (o instanceof PlannerPayloads.FitView f
            && this.cell.equals(f.cell)
            && this.mode == f.mode
            && Arrays.deepEquals(this.edges, f.edges)
            && Arrays.deepEquals(this.quarter, f.quarter)
            && this.root == f.root
            && this.tip == f.tip
            && this.span == f.span
            && this.leadingSweep == f.leadingSweep
            && this.trailingSweep == f.trailingSweep
            && this.efficiency == f.efficiency
            && this.blend == f.blend
            && this.meanQuarter == f.meanQuarter
            && this.meanSpan == f.meanSpan) {
            return true;
         }

         return false;
      }

      @Override
      public int hashCode() {
         return Objects.hash(
            this.cell,
            this.mode,
            Arrays.deepHashCode(this.edges),
            Arrays.deepHashCode(this.quarter),
            this.root,
            this.tip,
            this.span,
            this.leadingSweep,
            this.trailingSweep,
            this.efficiency,
            this.blend,
            this.meanQuarter,
            this.meanSpan
         );
      }
   }

   public static record Material(long position, String name, boolean selected) {
   }

   public static record MaterialEdit(int menu, UUID token, UUID ship, UUID wing, long revision, Set<Long> positions) implements CustomPacketPayload {
      public static final Type<PlannerPayloads.MaterialEdit> TYPE = new Type(PlannerPayloads.id("planner_material_edit"));
      public static final StreamCodec<FriendlyByteBuf, PlannerPayloads.MaterialEdit> CODEC = new StreamCodec<FriendlyByteBuf, PlannerPayloads.MaterialEdit>() {
         public PlannerPayloads.MaterialEdit decode(FriendlyByteBuf b) {
            int menu = b.readVarInt();
            UUID token = b.readUUID();
            UUID ship = b.readUUID();
            UUID wing = b.readUUID();
            long revision = b.readLong();
            int n = b.readVarInt();
            if (n >= 0 && n <= 4096) {
               HashSet<Long> set = new HashSet<>();

               for (int i = 0; i < n; i++) {
                  set.add(b.readLong());
               }

               return new PlannerPayloads.MaterialEdit(menu, token, ship, wing, revision, set);
            } else {
               throw new IllegalArgumentException("invalid selection size");
            }
         }

         public void encode(FriendlyByteBuf b, PlannerPayloads.MaterialEdit p) {
            if (p.positions.size() > 4096) {
               throw new IllegalArgumentException("invalid selection size");
            } else {
               b.writeVarInt(p.menu);
               b.writeUUID(p.token);
               b.writeUUID(p.ship);
               b.writeUUID(p.wing);
               b.writeLong(p.revision);
               b.writeVarInt(p.positions.size());

               for (long position : p.positions) {
                  b.writeLong(position);
               }
            }
         }
      };

      public MaterialEdit(int menu, UUID token, UUID ship, UUID wing, long revision, Set<Long> positions) {
         positions = Set.copyOf(positions);
         this.menu = menu;
         this.token = token;
         this.ship = ship;
         this.wing = wing;
         this.revision = revision;
         this.positions = positions;
      }

      public Type<PlannerPayloads.MaterialEdit> type() {
         return TYPE;
      }
   }

   public static record NameEdit(int menu, UUID token, UUID ship, UUID wing, long revision, String name) implements CustomPacketPayload {
      public static final Type<PlannerPayloads.NameEdit> TYPE = new Type(PlannerPayloads.id("planner_name"));
      public static final StreamCodec<FriendlyByteBuf, PlannerPayloads.NameEdit> CODEC = new StreamCodec<FriendlyByteBuf, PlannerPayloads.NameEdit>() {
         public PlannerPayloads.NameEdit decode(FriendlyByteBuf b) {
            return new PlannerPayloads.NameEdit(b.readVarInt(), b.readUUID(), b.readUUID(), b.readUUID(), b.readLong(), b.readUtf(32));
         }

         public void encode(FriendlyByteBuf b, PlannerPayloads.NameEdit p) {
            b.writeVarInt(p.menu);
            b.writeUUID(p.token);
            b.writeUUID(p.ship);
            b.writeUUID(p.wing);
            b.writeLong(p.revision);
            b.writeUtf(p.name, 32);
         }
      };

      public Type<PlannerPayloads.NameEdit> type() {
         return TYPE;
      }
   }

   public static record PartitionEdit(
      int menu, UUID token, UUID ship, UUID wing, long revision, int action, UUID first, UUID second, double ax, double ay, double bx, double by
   ) implements CustomPacketPayload {
      public static final Type<PlannerPayloads.PartitionEdit> TYPE = new Type(PlannerPayloads.id("planner_partition_edit"));
      public static final StreamCodec<FriendlyByteBuf, PlannerPayloads.PartitionEdit> CODEC = new StreamCodec<FriendlyByteBuf, PlannerPayloads.PartitionEdit>() {
         public PlannerPayloads.PartitionEdit decode(FriendlyByteBuf b) {
            int menu = b.readVarInt();
            UUID token = b.readUUID();
            UUID ship = b.readUUID();
            UUID wing = b.readUUID();
            long revision = b.readLong();
            int action = b.readVarInt();
            UUID first = b.readUUID();
            UUID second = b.readUUID();
            double ax = b.readDouble();
            double ay = b.readDouble();
            double bx = b.readDouble();
            double by = b.readDouble();
            if (action >= 0 && action <= 12) {
               for (double v : new double[]{ax, ay, bx, by}) {
                  if (!Double.isFinite(v) || Math.abs(v) > 1.0E8) {
                     throw new IllegalArgumentException("invalid cut coordinate");
                  }
               }

               return new PlannerPayloads.PartitionEdit(menu, token, ship, wing, revision, action, first, second, ax, ay, bx, by);
            } else {
               throw new IllegalArgumentException("invalid edit action");
            }
         }

         public void encode(FriendlyByteBuf b, PlannerPayloads.PartitionEdit p) {
            b.writeVarInt(p.menu);
            b.writeUUID(p.token);
            b.writeUUID(p.ship);
            b.writeUUID(p.wing);
            b.writeLong(p.revision);
            b.writeVarInt(p.action);
            b.writeUUID(p.first);
            b.writeUUID(p.second);
            b.writeDouble(p.ax);
            b.writeDouble(p.ay);
            b.writeDouble(p.bx);
            b.writeDouble(p.by);
         }
      };

      public Type<PlannerPayloads.PartitionEdit> type() {
         return TYPE;
      }
   }

   public static record PartitionView(
      List<WingPartition.Cell> cells,
      List<WingPartition.Measurement> areas,
      List<WingPartition.Cut> cuts,
      boolean undo,
      boolean redo,
      String message,
      List<PlannerPayloads.FitView> fits
   ) {
      public PartitionView(
         List<WingPartition.Cell> cells, List<WingPartition.Measurement> areas, List<WingPartition.Cut> cuts, boolean undo, boolean redo, String message
      ) {
         this(cells, areas, cuts, undo, redo, message, List.of());
      }

      public PartitionView(
         List<WingPartition.Cell> cells,
         List<WingPartition.Measurement> areas,
         List<WingPartition.Cut> cuts,
         boolean undo,
         boolean redo,
         String message,
         List<PlannerPayloads.FitView> fits
      ) {
         fits = List.copyOf(fits);
         cells = List.copyOf(cells);
         areas = List.copyOf(areas);
         cuts = List.copyOf(cuts);
         this.cells = cells;
         this.areas = areas;
         this.cuts = cuts;
         this.undo = undo;
         this.redo = redo;
         this.message = message;
         this.fits = fits;
      }

      public static PlannerPayloads.PartitionView empty() {
         return new PlannerPayloads.PartitionView(List.of(), List.of(), List.of(), false, false, "");
      }
   }

   public static record PickClick(UUID token, long position, boolean remove) implements CustomPacketPayload {
      public static final Type<PlannerPayloads.PickClick> TYPE = new Type(PlannerPayloads.id("planner_pick_click"));
      public static final StreamCodec<FriendlyByteBuf, PlannerPayloads.PickClick> CODEC = new StreamCodec<FriendlyByteBuf, PlannerPayloads.PickClick>() {
         public PlannerPayloads.PickClick decode(FriendlyByteBuf b) {
            return new PlannerPayloads.PickClick(b.readUUID(), b.readLong(), b.readBoolean());
         }

         public void encode(FriendlyByteBuf b, PlannerPayloads.PickClick p) {
            b.writeUUID(p.token);
            b.writeLong(p.position);
            b.writeBoolean(p.remove);
         }
      };

      public Type<PlannerPayloads.PickClick> type() {
         return TYPE;
      }
   }

   public static record PickPose(UUID token, double[] pose) implements CustomPacketPayload {
      public static final Type<PlannerPayloads.PickPose> TYPE = new Type(PlannerPayloads.id("planner_pick_pose"));
      public static final StreamCodec<FriendlyByteBuf, PlannerPayloads.PickPose> CODEC = new StreamCodec<FriendlyByteBuf, PlannerPayloads.PickPose>() {
         public PlannerPayloads.PickPose decode(FriendlyByteBuf b) {
            return new PlannerPayloads.PickPose(b.readUUID(), PlannerPayloads.pose(b));
         }

         public void encode(FriendlyByteBuf b, PlannerPayloads.PickPose p) {
            b.writeUUID(p.token);
            PlannerPayloads.pose(b, p.pose);
         }
      };

      public PickPose(UUID token, double[] pose) {
         pose = (double[])pose.clone();
         this.token = token;
         this.pose = pose;
      }

      public double[] pose() {
         return (double[])this.pose.clone();
      }

      public Type<PlannerPayloads.PickPose> type() {
         return TYPE;
      }
   }

   public static record PickState(ResourceLocation dimension,UUID ship,UUID wing,UUID token,long revision,boolean active,long[] candidates,long[] selected,double[] pose,boolean inspect,byte[] surface) implements CustomPacketPayload {
      public PickState(ResourceLocation dimension,UUID ship,UUID wing,UUID token,long revision,boolean active,long[] candidates,long[] selected,double[] pose){this(dimension,ship,wing,token,revision,active,candidates,selected,pose,false,new byte[0]);}
      public PickState{candidates=candidates.clone();selected=selected.clone();pose=pose.clone();surface=surface.clone();if(surface.length>524288)throw new IllegalArgumentException("翼面查看网格超限");}
      public long[] candidates(){return candidates.clone();}public long[] selected(){return selected.clone();}public double[] pose(){return pose.clone();}public byte[] surface(){return surface.clone();}
      public static final Type<PickState> TYPE=new Type<>(PlannerPayloads.id("planner_pick_state"));
      public static final StreamCodec<FriendlyByteBuf,PickState> CODEC=new StreamCodec<>(){
         public PickState decode(FriendlyByteBuf b){return new PickState(b.readResourceLocation(),b.readUUID(),b.readUUID(),b.readUUID(),b.readLong(),b.readBoolean(),PlannerPayloads.positions(b),PlannerPayloads.positions(b),PlannerPayloads.pose(b),b.readBoolean(),b.readByteArray(524288));}
         public void encode(FriendlyByteBuf b,PickState p){b.writeResourceLocation(p.dimension);b.writeUUID(p.ship);b.writeUUID(p.wing);b.writeUUID(p.token);b.writeLong(p.revision);b.writeBoolean(p.active);PlannerPayloads.positions(b,p.candidates);PlannerPayloads.positions(b,p.selected);PlannerPayloads.pose(b,p.pose);b.writeBoolean(p.inspect);b.writeByteArray(p.surface);}
      };
      public Type<PickState> type(){return TYPE;}
   }

   public static record View(
      int containerId,
      UUID token,
      long revision,
      List<UUID> ships,
      int body,
      List<UUID> wings,
      int selected,
      boolean active,
      boolean pending,
      String message,
      double[] values,
      double[][] edges,
      long anchor,
      List<PlannerPayloads.Material> materials,
      String name,
      boolean enabled,
      boolean confirmed,
      boolean review,
      List<Missing> missing,
      List<PlannerPayloads.WingRow> rows,
      PlannerPayloads.PartitionView partition,
      double[][] blocks
   ) implements CustomPacketPayload {
      public static final Type<PlannerPayloads.View> TYPE = new Type(PlannerPayloads.id("planner_view"));
      public static final StreamCodec<FriendlyByteBuf, PlannerPayloads.View> CODEC = new StreamCodec<FriendlyByteBuf, PlannerPayloads.View>() {
         public PlannerPayloads.View decode(FriendlyByteBuf b) {
            int menu = b.readVarInt();
            UUID token = b.readUUID();
            long rev = b.readLong();
            List<UUID> ships = PlannerPayloads.ids(b, PlannerPlayerData.MAX_BODIES);
            int body = b.readVarInt();
            List<UUID> wings = PlannerPayloads.ids(b, 8192);
            int selected = b.readVarInt();
            boolean active = b.readBoolean();
            boolean pending = b.readBoolean();
            String message = b.readUtf(256);
            double[] values = new double[VALUE_COUNT];

            for (int i = 0; i < values.length; i++) {
               values[i] = b.readDouble();
               if (!Double.isFinite(values[i])) {
                  throw new IllegalArgumentException("invalid planner value");
               }
            }

            int count = b.readVarInt();
            if (count >= 0 && count <= 8192) {
               double[][] edges = new double[count][4];

               for (double[] edge : edges) {
                  for (int ix = 0; ix < 4; ix++) {
                     edge[ix] = b.readDouble();
                     if (!Double.isFinite(edge[ix])) {
                        throw new IllegalArgumentException("invalid planner edge");
                     }
                  }
               }

               long anchor = b.readLong();
               int size = b.readVarInt();
               if (size >= 0 && size <= 4096) {
                  ArrayList<PlannerPayloads.Material> materials = new ArrayList<>();

                  for (int ixx = 0; ixx < size; ixx++) {
                     materials.add(new PlannerPayloads.Material(b.readLong(), b.readUtf(160), b.readBoolean()));
                  }

                  String name = b.readUtf(32);
                  boolean enabled = b.readBoolean();
                  boolean confirmed = b.readBoolean();
                  boolean review = b.readBoolean();
                  int absent = b.readVarInt();
                  if (absent >= 0 && absent <= 1024) {
                     ArrayList<Missing> missing = new ArrayList<>();

                     for (int ixx = 0; ixx < absent; ixx++) {
                        UUID id = b.readUUID();
                        String label = b.readUtf(32);
                        boolean disabled = b.readBoolean();
                        int blocks = b.readVarInt();
                        if (blocks < 0 || blocks > 65536) {
                           throw new IllegalArgumentException("invalid wing record");
                        }

                        missing.add(new Missing(id, label, disabled, blocks));
                     }

                     int rowCount = b.readVarInt();
                     if (rowCount >= 0 && rowCount <= 8192) {
                        ArrayList<PlannerPayloads.WingRow> rows = new ArrayList<>();

                        for (int ixx = 0; ixx < rowCount; ixx++) {
                           UUID id = b.readUUID();
                           String label = b.readUtf(32);
                           double area = b.readDouble();
                           if (!Double.isFinite(area) || area < 0.0) {
                              throw new IllegalArgumentException("invalid wing area");
                           }

                           rows.add(new PlannerPayloads.WingRow(id, label, area, b.readBoolean(), b.readBoolean(), b.readBoolean(), b.readBoolean(), b.readEnum(WingIcon.class)));
                        }

                        return new PlannerPayloads.View(
                           menu,
                           token,
                           rev,
                           ships,
                           body,
                           wings,
                           selected,
                           active,
                           pending,
                           message,
                           values,
                           edges,
                           anchor,
                           materials,
                           name,
                           enabled,
                           confirmed,
                           review,
                           missing,
                           rows,
                           PlannerPayloads.partition(b),
                           PlannerPayloads.lines(b, 32768)
                        );
                     } else {
                        throw new IllegalArgumentException("wing list too large");
                     }
                  } else {
                     throw new IllegalArgumentException("missing wing records too large");
                  }
               } else {
                  throw new IllegalArgumentException("invalid wing materials");
               }
            } else {
               throw new IllegalArgumentException("planner outline too large");
            }
         }

         public void encode(FriendlyByteBuf b, PlannerPayloads.View p) {
            if (p.values.length == VALUE_COUNT && p.edges.length <= 8192) {
               b.writeVarInt(p.containerId);
               b.writeUUID(p.token);
               b.writeLong(p.revision);
               PlannerPayloads.ids(b, p.ships, PlannerPlayerData.MAX_BODIES);
               b.writeVarInt(p.body);
               PlannerPayloads.ids(b, p.wings, 8192);
               b.writeVarInt(p.selected);
               b.writeBoolean(p.active);
               b.writeBoolean(p.pending);
               b.writeUtf(p.message, 256);

               for (double v : p.values) {
                  if (!Double.isFinite(v)) {
                     throw new IllegalArgumentException("invalid planner value");
                  }

                  b.writeDouble(v);
               }

               b.writeVarInt(p.edges.length);

               for (double[] edge : p.edges) {
                  if (edge.length != 4) {
                     throw new IllegalArgumentException("invalid planner edge");
                  }

                  for (double v : edge) {
                     if (!Double.isFinite(v)) {
                        throw new IllegalArgumentException("invalid planner edge");
                     }

                     b.writeDouble(v);
                  }
               }

               if (p.materials.size() > 4096) {
                  throw new IllegalArgumentException("invalid wing materials");
               } else {
                  b.writeLong(p.anchor);
                  b.writeVarInt(p.materials.size());

                  for (PlannerPayloads.Material row : p.materials) {
                     b.writeLong(row.position);
                     b.writeUtf(row.name, 160);
                     b.writeBoolean(row.selected);
                  }

                  b.writeUtf(p.name, 32);
                  b.writeBoolean(p.enabled);
                  b.writeBoolean(p.confirmed);
                  b.writeBoolean(p.review);
                  if (p.missing.size() > 1024) {
                     throw new IllegalArgumentException("missing wing records too large");
                  } else {
                     b.writeVarInt(p.missing.size());

                     for (Missing row : p.missing) {
                        b.writeUUID(row.id());
                        b.writeUtf(row.name(), 32);
                        b.writeBoolean(row.disabled());
                        b.writeVarInt(row.blocks());
                     }

                     if (p.rows.size() > 8192) {
                        throw new IllegalArgumentException("wing list too large");
                     } else {
                        b.writeVarInt(p.rows.size());

                        for (PlannerPayloads.WingRow row : p.rows) {
                           b.writeUUID(row.id());
                           b.writeUtf(row.name(), 32);
                           b.writeDouble(row.area());
                           b.writeBoolean(row.enabled());
                           b.writeBoolean(row.confirmed());
                           b.writeBoolean(row.review());
                           b.writeBoolean(row.moving());
                           b.writeEnum(row.icon());
                        }

                        PlannerPayloads.partition(b, p.partition);
                        PlannerPayloads.lines(b, p.blocks, 32768);
                     }
                  }
               }
            } else {
               throw new IllegalArgumentException("invalid planner snapshot");
            }
         }
      };

      public View(
         int containerId,
         UUID token,
         long revision,
         List<UUID> ships,
         int body,
         List<UUID> wings,
         int selected,
         boolean active,
         boolean pending,
         String message,
         double[] values,
         double[][] edges,
         long anchor,
         List<PlannerPayloads.Material> materials,
         String name,
         boolean enabled,
         boolean confirmed,
         boolean review,
         List<Missing> missing,
         List<PlannerPayloads.WingRow> rows,
         PlannerPayloads.PartitionView partition
      ) {
         this(
            containerId,
            token,
            revision,
            ships,
            body,
            wings,
            selected,
            active,
            pending,
            message,
            values,
            edges,
            anchor,
            materials,
            name,
            enabled,
            confirmed,
            review,
            missing,
            rows,
            partition,
            new double[0][]
         );
      }

      public View(
         int containerId,
         UUID token,
         long revision,
         List<UUID> ships,
         int body,
         List<UUID> wings,
         int selected,
         boolean active,
         boolean pending,
         String message,
         double[] values,
         double[][] edges,
         long anchor,
         List<PlannerPayloads.Material> materials,
         String name,
         boolean enabled,
         boolean confirmed,
         boolean review,
         List<Missing> missing,
         List<PlannerPayloads.WingRow> rows
      ) {
         this(
            containerId,
            token,
            revision,
            ships,
            body,
            wings,
            selected,
            active,
            pending,
            message,
            values,
            edges,
            anchor,
            materials,
            name,
            enabled,
            confirmed,
            review,
            missing,
            rows,
            PlannerPayloads.PartitionView.empty()
         );
      }

      public View(
         int containerId,
         UUID token,
         long revision,
         List<UUID> ships,
         int body,
         List<UUID> wings,
         int selected,
         boolean active,
         boolean pending,
         String message,
         double[] values,
         double[][] edges,
         long anchor,
         List<PlannerPayloads.Material> materials,
         String name,
         boolean enabled,
         boolean confirmed,
         boolean review,
         List<Missing> missing
      ) {
         this(
            containerId,
            token,
            revision,
            ships,
            body,
            wings,
            selected,
            active,
            pending,
            message,
            values,
            edges,
            anchor,
            materials,
            name,
            enabled,
            confirmed,
            review,
            missing,
            List.of()
         );
      }

      public View(
         int containerId,
         UUID token,
         long revision,
         List<UUID> ships,
         int body,
         List<UUID> wings,
         int selected,
         boolean active,
         boolean pending,
         String message,
         double[] values,
         double[][] edges,
         long anchor,
         List<PlannerPayloads.Material> materials,
         String name,
         boolean enabled,
         boolean confirmed,
         boolean review
      ) {
         this(
            containerId,
            token,
            revision,
            ships,
            body,
            wings,
            selected,
            active,
            pending,
            message,
            values,
            edges,
            anchor,
            materials,
            name,
            enabled,
            confirmed,
            review,
            List.of()
         );
      }

      public View(
         int containerId,
         UUID token,
         long revision,
         List<UUID> ships,
         int body,
         List<UUID> wings,
         int selected,
         boolean active,
         boolean pending,
         String message,
         double[] values,
         double[][] edges,
         long anchor,
         List<PlannerPayloads.Material> materials,
         String name
      ) {
         this(containerId, token, revision, ships, body, wings, selected, active, pending, message, values, edges, anchor, materials, name, true, false, false);
      }

      public View(
         int containerId,
         UUID token,
         long revision,
         List<UUID> ships,
         int body,
         List<UUID> wings,
         int selected,
         boolean active,
         boolean pending,
         String message,
         double[] values,
         double[][] edges,
         long anchor,
         List<PlannerPayloads.Material> materials
      ) {
         this(containerId, token, revision, ships, body, wings, selected, active, pending, message, values, edges, anchor, materials, "");
      }

      public View(
         int containerId,
         UUID token,
         long revision,
         List<UUID> ships,
         int body,
         List<UUID> wings,
         int selected,
         boolean active,
         boolean pending,
         String message,
         double[] values,
         double[][] edges,
         long anchor,
         List<PlannerPayloads.Material> materials,
         String name,
         boolean enabled,
         boolean confirmed,
         boolean review,
         List<Missing> missing,
         List<PlannerPayloads.WingRow> rows,
         PlannerPayloads.PartitionView partition,
         double[][] blocks
      ) {
         ships = List.copyOf(ships);
         wings = List.copyOf(wings);
         values = (double[])values.clone();
         edges = Arrays.stream(edges).map(rec$ -> (double[])((double[])rec$).clone()).toArray(double[][]::new);
         blocks = Arrays.stream(blocks).map(rec$ -> (double[])((double[])rec$).clone()).toArray(double[][]::new);
         materials = List.copyOf(materials);
         missing = List.copyOf(missing);
         rows = List.copyOf(rows);
         this.containerId = containerId;
         this.token = token;
         this.revision = revision;
         this.ships = ships;
         this.body = body;
         this.wings = wings;
         this.selected = selected;
         this.active = active;
         this.pending = pending;
         this.message = message;
         this.values = values;
         this.edges = edges;
         this.anchor = anchor;
         this.materials = materials;
         this.name = name;
         this.enabled = enabled;
         this.confirmed = confirmed;
         this.review = review;
         this.missing = missing;
         this.rows = rows;
         this.partition = partition;
         this.blocks = blocks;
      }

      public double[][] blocks() {
         return Arrays.stream(this.blocks).map(rec$ -> (double[])((double[])rec$).clone()).toArray(double[][]::new);
      }

      public double[] values() {
         return (double[])this.values.clone();
      }

      public double[][] edges() {
         return Arrays.stream(this.edges).map(rec$ -> (double[])((double[])rec$).clone()).toArray(double[][]::new);
      }

      public double value(int i) {
         return this.values[i];
      }

      public UUID ship() {
         return this.ships.isEmpty() ? PlannerPayloads.NONE : this.ships.get(Math.floorMod(this.body, this.ships.size()));
      }

      public UUID wing() {
         return this.wings.isEmpty() ? PlannerPayloads.NONE : this.wings.get(Math.floorMod(this.selected, this.wings.size()));
      }

      public Type<PlannerPayloads.View> type() {
         return TYPE;
      }
   }

   public enum WingIcon { STANDARD, INTEGRATED, SYMMETRIC, BLADE }

   public static record WingRow(UUID id, String name, double area, boolean enabled, boolean confirmed, boolean review, boolean moving, WingIcon icon) {
      public WingRow(UUID id, String name, double area, boolean enabled, boolean confirmed, boolean review, boolean moving) {
         this(id, name, area, enabled, confirmed, review, moving, WingIcon.STANDARD);
      }
   }
}
