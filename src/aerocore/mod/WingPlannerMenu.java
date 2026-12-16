// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingAerodynamics;
import aerocore.WingFit;
import aerocore.WingMeasurements;
import aerocore.WingPartition;
import aerocore.WingPlanform;
import aerocore.WingProfile;
import aerocore.WingSections;
import aerocore.WingSurface;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

public final class WingPlannerMenu extends AbstractContainerMenu {
   private static final int COUNT = 21;
   private final ItemStack stack;
   private final Player owner;
   private final ContainerData data;
   private int body;
   private UUID selectedBody;
   private int wing;
   private final UUID token = UUID.randomUUID();
   private PlannerPayloads.View clientView;
   private final Map<UUID, UUID> selections = new HashMap<>();
   private UUID selectedWing;
   private String message = "";
   private long directoryGeneration;
   private Object lastDirectoryStamp;
   private String directoryMessage="";
   private Object lastStamp;
   private Object cachedStamp;
   private PlannerPayloads.View cachedView;
   private WingPreviewPayload.Key pendingPreview;
   private long nextPreview;

   public WingPlannerMenu(int id, Inventory inv, ItemStack stack) {
      super((MenuType)Aerodynamics.WING_PLANNER_MENU.get(), id);
      this.stack = stack;
      this.owner = inv.player;
      PlannerPlayerData.migrate(this.owner, stack);
      this.body = PlannerPlayerData.selected(this.owner);
      this.selectedBody=this.bodyId();
      this.selectedWing = PlannerPlayerData.wing(this.owner, this.bodyId());
      this.data = new ContainerData() {
         public int getCount() {
            return 21;
         }

         public void set(int i, int v) {
         }

         public int get(int i) {
            return WingPlannerMenu.this.value(i);
         }
      };
      this.addDataSlots(this.data);
   }

   private WingPlannerMenu(int id) {
      super((MenuType)Aerodynamics.WING_PLANNER_MENU.get(), id);
      this.stack = ItemStack.EMPTY;
      this.owner = null;
      this.data = new SimpleContainerData(21);
      this.addDataSlots(this.data);
   }

   public static WingPlannerMenu client(int id, Inventory inv) {
      return new WingPlannerMenu(id);
   }

   public int value(int i) {
      if (this.owner == null) {
         return this.data.get(i);
      } else {
         List<UUID> ids = PlannerPlayerData.assemblies(this.owner);
         AeroRegistry.ShipAero ship = this.ship();
         List<SailWing> wings = ship == null ? List.of() : ship.wings;
         this.selectWing(wings);
         int n = wings.size();
         SailWing w = n == 0 ? null : wings.get(this.wing);
         WingSurface s = w == null ? null : w.surface();
         double var10000;
         if (s == null) {
            var10000 = 0.0;
         } else {
            switch (i) {
               case 5:
                  var10000 = s.chord();
                  break;
               case 6:
                  var10000 = s.span();
                  break;
               case 7:
                  var10000 = s.area();
                  break;
               case 8:
                  var10000 = s.forwardX();
                  break;
               case 9:
                  var10000 = s.forwardY();
                  break;
               case 10:
                  var10000 = s.forwardZ();
                  break;
               case 11:
                  var10000 = s.spanX();
                  break;
               case 12:
                  var10000 = s.spanY();
                  break;
               case 13:
                  var10000 = s.spanZ();
                  break;
               case 14:
                  var10000 = s.nx();
                  break;
               case 15:
                  var10000 = s.ny();
                  break;
               case 16:
                  var10000 = s.nz();
                  break;
               default:
                  var10000 = 0.0;
            }
         }
         return switch (i) {
            case 0 -> this.body;
            case 1 -> ids.size();
            case 2 -> rowIndex(entries());
            case 3 -> entries().size();
            case 4 -> s == null ? 0 : s.profile().ordinal();
            default -> (int)Math.max(-32767L, Math.min(32767L, Math.round(var10000 * (double)(i < 8 ? 10 : 1000))));
            case 17 -> w != null && w.contraption() != null ? 1 : 0;
            case 18 -> ship != null ? 1 : 0;
            case 19 -> ship != null && ship.logic.aeroEnabled() ? 1 : 0;
            case 20 -> ship != null && ship.controller != null ? ship.controller.axisUp() : 1;
         };
      }
   }

   private UUID bodyId() {
      List<UUID> ids = PlannerPlayerData.assemblies(this.owner);
      return ids.isEmpty() ? PlannerPayloads.NONE : ids.get(Math.floorMod(this.body, ids.size()));
   }

   private record Entry(AeroRegistry.ShipAero owner,SailWing wing){}
   private AeroRegistry.ShipAero rootShip(){
      if(owner==null)return null;var ids=PlannerPlayerData.assemblies(owner);if(ids.isEmpty())return null;
      body=Math.floorMod(body,ids.size());if(selectedBody!=null&&ids.contains(selectedBody))body=ids.indexOf(selectedBody);selectedBody=ids.get(body);
      var s=AeroRegistry.peek(selectedBody);return valid(s)?s:null;
   }
   private boolean valid(AeroRegistry.ShipAero s){return s!=null&&s.controller!=null&&!s.controller.isRemoved()&&s.subLevel!=null&&s.subLevel.getLevel()==owner.level();}
   private List<AeroRegistry.ShipAero> members(){
      var root=rootShip();if(root==null)return List.of();var out=new ArrayList<AeroRegistry.ShipAero>();out.add(root);
      if(root.assembly!=null)for(var id:root.assembly.members()){var s=AeroRegistry.peek(id);if(s!=root&&valid(s)&&s.controller==root.controller&&s.assembly==root.assembly&&root.subLevel.getUniqueId().equals(s.managedBy))out.add(s);}
      return out;
   }
   private List<Entry> entries(){var rows=new ArrayList<Entry>();for(var s:members()){if(s.managedBy!=null)s.localWingSettings=s.controller.childWings(s.subLevel.getUniqueId());for(var w:s.wings){if(w.integrated()&&s.buriedWings.contains(w))continue;if(rows.size()>=8192)return rows;rows.add(new Entry(s,w));}}return rows;}
   private Object assemblyStamp(){var out=new ArrayList<Object>();for(var s:members())out.add(List.of(s.subLevel.getUniqueId(),s.settings().revision(),s.wings,s.rebuildPending,s.logic.aeroEnabled(),s.wingStatus));return out;}
   /** Resolve the selected row to its original native body; never copy/transform editable wing definitions into root. */
   private AeroRegistry.ShipAero ship(){
      var rows=entries();if(rows.isEmpty()){wing=0;selectedWing=null;return rootShip();}
      Entry pick=rows.getFirst();for(var row:rows)if(row.wing.id().equals(selectedWing)){pick=row;break;}
      selectedWing=pick.wing.id();wing=pick.owner.wings.indexOf(pick.wing);return pick.owner;
   }
   private int rowIndex(List<Entry> rows){for(int i=0;i<rows.size();i++)if(rows.get(i).wing.id().equals(selectedWing))return i;return 0;}

   private void selectWing(List<SailWing> wings) {
      if (wings.isEmpty()) {
         this.wing = 0;
         this.selectedWing = null;
      } else {
         if (this.selectedWing != null) {
            for (int i = 0; i < wings.size(); i++) {
               if (this.selectedWing.equals(wings.get(i).id())) {
                  this.wing = i;
                  return;
               }
            }
         }

         this.wing = 0;
         this.selectedWing = wings.getFirst().id();
      }
   }

   public boolean clickMenuButton(Player p, int action) {
      if (!this.stillValid(p)) {
         return false;
      } else {
         List<UUID> ids = PlannerPlayerData.assemblies(this.owner);
         AeroRegistry.ShipAero ship = this.ship();
         if (action != 9 && action != 10 && (action < 10000 || action >= 10000+PlannerPlayerData.MAX_BODIES)) {
            var rows=entries();if(rows.isEmpty())return false;
            int index;if(action>=200&&action<8392)index=action-200;else if(action==0||action==1)index=Math.floorMod(rowIndex(rows)+(action==0?1:-1),rows.size());else return false;
            if(index>=rows.size())return false;selectedWing=rows.get(index).wing.id();ship();PlannerPlayerData.wing(owner,bodyId(),selectedWing);
         } else {
            if (ids.isEmpty()) {
               return false;
            }

            if (this.selectedWing != null) {
               this.selections.put(this.bodyId(), this.selectedWing);
            }

            if (action >= 10000 && action - 10000 >= ids.size()) {
               return false;
            }

            this.body = action >= 10000 ? action - 10000 : Math.floorMod(this.body + (action == 9 ? 1 : -1), ids.size());
            this.selectedBody=ids.get(this.body);
            this.selectedWing = this.selections.getOrDefault(this.bodyId(), PlannerPlayerData.wing(this.owner, this.bodyId()));
            this.wing = 0;
            PlannerPlayerData.select(this.owner, this.body);
            PlannerPlayerData.sync(this.owner);
         }

         this.message = "";
         this.broadcastFullState();
         this.push(true);
         return true;
      }
   }

   public boolean requestEdit(Player player, PlannerPayloads.Edit request) {
      if (this.stillValid(player) && request.containerId() == this.containerId && this.token.equals(request.token())) {
         PlannerPayloads.View current = this.snapshot();
         if (current.ship().equals(request.ship()) && current.revision() == request.revision() && current.wing().equals(request.wing())) {
            if (request.action() == 8) {
               if(!PlannerPlayerData.permits(this.owner,request.ship()))return false;
               PlannerPlayerData.unbindBody(this.owner,request.ship());
               this.body = 0;
               this.selectedBody=null;
               this.wing = 0;
               this.selectedWing = null;
               PlannerPlayerData.select(this.owner, 0);
               PlannerPlayerData.sync(this.owner);
            } else {
               AeroRegistry.ShipAero ship = this.ship();
               if (request.action() == 18 && ship != null && ship.logic.aeroEnabled() && !ship.rebuildPending) {
                  AeroEvents.scheduleRebuild(ship);
                  this.message = "正在按相邻风帆重新识别与拟合";
                  this.push(true);
                  return true;
               }

               if (ship == null || !ship.logic.aeroEnabled() || ship.rebuildPending || current.wings().isEmpty()) {
                  this.message = "目标未就绪，等待重建或开启空气动力学模式";
                  this.push(true);
                  return false;
               }

               if(request.action()==19)return PlannerSelection.inspect(player,ship,ship.wings.get(this.wing));
               if (request.action() == 13) {
                  return PlannerSelection.begin(player, ship, ship.wings.get(this.wing));
               }

               var history = PlannerEditHistory.of(player, ship);
               var before = new PlannerEditHistory.WingState(ship, ship.wings.get(wing));
               if (request.action() >= 14 && request.action() <= 16) {
                  var cold = request.action() == 14 ? null : new PlannerEditHistory.ColdState(List.of(ship));
                  boolean changed = lifecycle(ship, this.wing, request.action(), false);
                  if (changed) {
                     if (cold == null) history.add(before, new PlannerEditHistory.WingState(ship, ship.wings.get(wing)));
                     else history.addRefit(cold);
                     this.message = request.action() == 14 ? "翼面已确认；结构变化仍按实际几何更新" : (request.action() == 15 ? "翼面已停用，材料交回机身计算；可用恢复按钮重新启用" : "已恢复翼面，正在重新拟合");
                     this.push(true);
                  }

                  return changed;
               }

               if (!ship.wings.get(this.wing).enabled()) {
                  this.message = "该翼已停用，请先恢复翼面";
                  this.push(true);
                  return false;
               }

               if (!edit(ship, this.wing, request.action())) {
                  return false;
               }
               history.add(before, new PlannerEditHistory.WingState(ship, ship.wings.get(wing)));
            }

            this.message = "已保存";
            this.broadcastFullState();
            this.push(true);
            return true;
         } else {
            this.message = "数据已更新，请核对后重试";
            this.push(true);
            return false;
         }
      } else {
         return false;
      }
   }

   public PlannerPayloads.View snapshot() {
      if (this.owner == null) {
         return this.clientView;
      } else {
         AeroRegistry.ShipAero currentShip = this.ship();
         List<SailWing> definitions = currentShip == null ? List.of() : currentShip.wings;
         Object stamp = List.of(
            PlannerPlayerData.assemblies(this.owner),
            this.body,
            this.selectedWing == null ? PlannerPayloads.NONE : this.selectedWing,
            currentShip == null ? -1L : currentShip.settings().revision(),
            definitions, assemblyStamp(),
            currentShip != null && currentShip.rebuildPending,
            currentShip != null && currentShip.logic.aeroEnabled(),
            this.message,
            currentShip == null ? "" : currentShip.wingStatus
         );
         if (stamp.equals(this.cachedStamp) && this.cachedView != null) {
            return this.cachedView;
         } else {
            assignDefaultNames();
            this.cachedView = this.computeSnapshot();
            this.cachedStamp = stamp;
            return this.cachedView;
         }
      }
   }

   private void assignDefaultNames() {
      var root = rootShip();
      if (root == null || root.rebuildPending) return;
      var rows = entries();
      var occupied = new HashSet<String>();
      for (var entry : rows) occupied.add(entry.owner.settings().name(entry.wing));
      int main = 1, child = 1;
      boolean changed = false;
      for (var entry : rows) {
         var settings = entry.owner.settings();
         if (entry.owner.rebuildPending || !settings.needsPlannerName(entry.wing)) continue;
         String label;
         do {
            label = entry.owner == root && entry.wing.contraption() == null ? "主翼" + main++ : "子翼" + child++;
         } while (!occupied.add(label));
         settings.name(entry.wing, label);
         changed = true;
      }
      if (changed) root.controller.setChanged();
   }

   private PlannerPayloads.View computeSnapshot() {
      if (this.owner == null) {
         return this.clientView;
      } else {
         List<UUID> ids = PlannerPlayerData.assemblies(this.owner);
         AeroRegistry.ShipAero ship = this.ship();
         List<SailWing> list = ship == null || selectedWing == null ? List.of() : ship.wings;
         if(ship!=null)WingRelations.prepare(ship);
         this.selectWing(list);
         var allRows=entries();List<UUID> wingIds=allRows.stream().map(e->e.wing.id()).toList();
         double[] v = new double[PlannerPayloads.VALUE_COUNT];
         double[][] edges = new double[0][];
         if (!list.isEmpty()) {
            SailWing w = list.get(this.wing);
            SailWing fitted = w.withSurface(ship.settings().fittedSurface(w));
            WingSurface s = fitted.surface();
            WingMeasurements m = fitted.measurements();
            v[0] = m.area();
            v[1] = m.span();
            v[2] = m.meanChord();
            v[3] = m.aspectRatio();
            v[4] = m.signedMin();
            v[5] = m.signedMax();
            v[6] = (double)m.branches().size();
            v[7] = m.branches().getFirst().root();
            v[8] = m.branches().getFirst().tip();
            if (m.branches().size() > 1) {
               v[9] = m.branches().get(1).root();
               v[10] = m.branches().get(1).tip();
            }

            v[11] = s.forwardX();
            v[12] = s.forwardY();
            v[13] = s.forwardZ();
            v[14] = s.spanX();
            v[15] = s.spanY();
            v[16] = s.spanZ();
            v[17] = s.nx();
            v[18] = s.ny();
            v[19] = s.nz();
            v[20] = (double)s.profile().ordinal();
            v[21] = w.contraption() == null ? 0.0 : 1.0;
            v[22] = s.symmetric() ? 1.0 : 0.0;
            v[109]=ship.settings().mode(w).ordinal();
            v[115]=ship.settings().control(w)?1:0;
            if(ship.settings().mode(w)==WingMode.BLADE){var radii=BladeGeometry.radii(ship,fitted);v[110]=radii[0];v[111]=radii[1];v[112]=radii[2];v[113]=ship.settings().domain(w).elements().size();v[114]=BodyConstraints.hub(ship.subLevel)!=null||w.contraption()!=null?1:0;}
            v[23] = w.reverseRootTip() ? 1.0 : 0.0;
            WingSections sections = fitted.sections();
            v[24] = w.measuredThickness();
            v[25] = w.measuredThickness() / m.meanChord();
            v[26] = sections.meanAerodynamicChord();
            WingSections.Branch b = sections.branches().getFirst();
            v[27] = b.rootChord();
            v[28] = b.tipChord();
            v[29] = Math.toDegrees(b.sweepRadians());
            if (sections.branches().size() > 1) {
               b = sections.branches().get(1);
               v[30] = b.rootChord();
               v[31] = b.tipChord();
               v[32] = Math.toDegrees(b.sweepRadians());
            }

            v[102] = ship.settings().domain(w).efficiency();
            v[99] = s.pitch();
            v[100] = s.roll();
            v[101] = s.yaw();
            v[103] = s.x();
            v[104] = s.y();
            v[105] = s.z();

            for (int axis = 0; axis < 3; axis++) {
               v[106 + axis] = ship.settings().positionOffset(w, axis);
            }

            v[33] = v[25] > 0.1 ? 0.0 : (v[25] > 0.06 ? 1.0 : (v[25] > 0.04 ? 2.0 : 3.0));
            v[34] = (double)w.positions().size();

            for (int i = 0; i < sections.stations().size(); i++) {
               v[35 + i * 2] = sections.stations().get(i).signedSpan();
               v[36 + i * 2] = sections.stations().get(i).chord();
            }

            edges = s.planform().edges();
            if (edges.length > 8192) {
               edges = new double[0][];
            }
         }

         long anchor = list.isEmpty() ? 0L : list.get(this.wing).leader();
         List<PlannerPayloads.Material> materials = list.isEmpty() ? List.of() : materialRows(ship, list.get(this.wing));
         boolean pending = ship != null && ship.rebuildPending;
         boolean active = ship != null && ship.logic.aeroEnabled();
         String status = pending
            ? "结构已变化，异步重建期间沿用旧气动"
            : (
               ship == null
                  ? "目标未加载或不在当前维度"
                  : (
                     !active
                        ? "请先开启气动并选择空气动力学模式"
                        : (!this.message.isEmpty() ? this.message : (!ship.wingStatus.isEmpty() ? ship.wingStatus : "翼定义已保存；改变机头不覆盖现有方向"))
                  )
            );
         if(ship!=null) {
            if (!list.isEmpty()) {
               var group = WingRelations.group(ship,list.get(this.wing));
               if (group.size() > 1) {
                  var totals = WingRelations.measureGroup(group);
                  status = String.format(java.util.Locale.ROOT,"整翼 %d 段 · %.2f m² / 展长 %.2f m · %s",group.size(),totals.area(),totals.span(),status);
               }
            }
            status="物理整体 · "+members().size()+" 体 · 当前翼属"+(ship.managedBy==null?"主体":"子体")+" · "+status;
         }
         WingLifecycle lifecycle = list.isEmpty() ? WingLifecycle.AUTOMATIC : list.get(this.wing).lifecycle();
         ArrayList<PlannerPayloads.WingRow> rows = new ArrayList<>();

         for (var entry : allRows) {
            var item = entry.wing;
            var rowShip = entry.owner;
            var settings = rowShip.settings();
            String label = settings.name(item);
            var icon = item.integrated() ? PlannerPayloads.WingIcon.INTEGRATED : switch (settings.mode(item)) {
               case SYMMETRIC -> PlannerPayloads.WingIcon.SYMMETRIC;
               case BLADE -> PlannerPayloads.WingIcon.BLADE;
               default -> PlannerPayloads.WingIcon.STANDARD;
            };
            WingLifecycle life = item.lifecycle();
            rows.add(
               new PlannerPayloads.WingRow(
                  item.id(),
                  label.length()>32?label.substring(0,32):label,
                  item.surface().area(),
                  item.enabled(),
                  life.confirmed(),
                  life.review(),
                  item.contraption() != null||rowShip.managedBy!=null,
                  icon
               )
            );
         }

         double[][] blockGrid = new double[0][];
         if (!list.isEmpty()) {
            try {
               blockGrid = PlannerBlockGrid.edges(list.get(this.wing));
            } catch (IllegalArgumentException var181) {
               status = var181.getMessage();
            }
         }

         return new PlannerPayloads.View(
            this.containerId,
            this.token,
            ship == null ? -1L : ship.settings().revision(),
            ids,
            this.body,
            wingIds,
            rowIndex(allRows),
            active,
            pending,
            status,
            v,
            edges,
            anchor,
            materials,
            list.isEmpty() ? "" : ship.settings().name(list.get(this.wing)),
            lifecycle.enabled(),
            lifecycle.confirmed(),
            lifecycle.review(),
            ship != null && ship.sailMode == SailMode.AERODYNAMICS ? ship.settings().missing(list) : List.of(),
            rows,
            list.isEmpty() ? PlannerPayloads.PartitionView.empty() : partitionView(ship, list.get(this.wing)),
            blockGrid
         );
      }
   }

   private static PlannerPayloads.PartitionView partitionView(AeroRegistry.ShipAero ship, SailWing w) {
      WingSettings settings = ship.settings();

      try {
         WingEditing.Frame frame = settings.partition(w);
         if (!frame.compatible(w)) {
            return new PlannerPayloads.PartitionView(
               List.of(), List.of(), List.of(), settings.partitionUndoable(w), settings.partitionRedoable(w), "翼平面已变化，请重置编辑分片；整翼物理仍按当前几何计算"
            );
         } else {
            WingPartition local = frame.inSurface(w);
            List<WingPartition.Measurement> areas = local.measure(w.surface().planform());
            List<WingPartition.Cut> cuts = local.cuts(w.surface().planform());
            if (cuts.size() > 4096) {
               throw new IllegalArgumentException("分片切口超出预览预算");
            } else {
               ArrayList<PlannerPayloads.FitView> fits = new ArrayList<>();

               var pieces = settings.fittedPieces(w);
               if (pieces.size() != local.cells().size()) {
                  // The solver can collapse identical sections. The editor still needs each actual section outline.
                  pieces = WingFit.pieces(w.surface(), local, w.centerOffset(), w.reverseRootTip());
               }
               for (WingFit.Piece piece : pieces) {
                  WingMeasurements m = WingMeasurements.measure(piece.shape(), w.centerOffset(), w.reverseRootTip());
                  WingSections sections = WingSections.measure(piece.shape(), w.centerOffset(), m);
                  WingSections.Branch first = sections.branches().getFirst();
                  WingMeasurements.Branch branch = m.branches().getFirst();
                  double trailing = trailingSweep(piece.shape(), branch, w.centerOffset());
                  double[] meanQuarter = WingFit.meanQuarterChord(piece.shape());
                  fits.add(
                     new PlannerPayloads.FitView(
                        piece.id(),
                        piece.parameters().fit().mode(),
                        piece.shape().edges(),
                        WingFit.quarterChord(piece.shape()),
                        first.rootChord(),
                        first.tipChord(),
                        m.span(),
                        Math.toDegrees(first.sweepRadians()),
                        trailing,
                        WingFit.efficiency(WingFit.forEfficiency(piece.shape(), w.centerOffset(), w.reverseRootTip())),
                        WingFit.initial(piece.parameters().fit().mode(), piece.measured(), w.centerOffset(), w.reverseRootTip()).blend(),
                        meanQuarter[0],
                        meanQuarter[1]
                     )
                  );
               }

               return new PlannerPayloads.PartitionView(local.cells(), areas, cuts, settings.partitionUndoable(w), settings.partitionRedoable(w), "", fits);
            }
         }
      } catch (IllegalArgumentException var171) {
         return new PlannerPayloads.PartitionView(
            List.of(), List.of(), List.of(), settings.partitionUndoable(w), settings.partitionRedoable(w), var171.getMessage()
         );
      }
   }

   private static double trailingSweep(WingPlanform shape, WingMeasurements.Branch branch, double offset) {
      double n = 0.0;
      double t = 0.0;
      double x = 0.0;
      double t2 = 0.0;
      double tx = 0.0;

      for (int i = 0; i < 64; i++) {
         double d = branch.length() * ((double)i + 0.5) / 64.0;
         double s = branch.root() + Math.signum(branch.tip() - branch.root()) * d - offset;
         double[][] intervals = shape.chordIntervals(s);
         if (intervals.length != 0) {
            double trailing = intervals[0][0];
            n++;
            t += d;
            x += trailing;
            t2 += d * d;
            tx += d * trailing;
         }
      }

      return n * t2 - t * t < 1.0E-10 ? 0.0 : Math.toDegrees(Math.atan(-(n * tx - t * x) / (n * t2 - t * t)));
   }

   public boolean requestPartition(Player player, PlannerPayloads.PartitionEdit request) {
      if (this.stillValid(player)
         && request.menu() == this.containerId
         && this.token.equals(request.token())
         && request.action() >= 0
         && request.action() <= 12) {
         for (double value : new double[]{request.ax(), request.ay(), request.bx(), request.by()}) {
            if (!Double.isFinite(value) || Math.abs(value) > 1.0E8) {
               return false;
            }
         }

         AeroRegistry.ShipAero ship = this.ship();
         if (ship != null && ship.logic.aeroEnabled() && !ship.rebuildPending && !ship.wings.isEmpty()) {
            PlannerPayloads.View current = this.snapshot();
            if (current.ship().equals(request.ship()) && current.wing().equals(request.wing()) && current.revision() == request.revision()) {
               SailWing w = ship.wings.get(this.wing);
               var history = PlannerEditHistory.of(player, ship);
               if (request.action() == 2 || request.action() == 3) {
                  return replayHistory(history, request.action() == 3);
               }
               var before = new PlannerEditHistory.WingState(ship, w);
               if (!w.enabled()) {
                  this.message = "请先恢复翼面，再编辑分片";
                  this.push(true);
                  return false;
               } else {
                  WingSettings settings = ship.settings();

                  try {
                     if (request.action() == 4) {
                        settings.partition(w, WingEditing.initial(w));
                     } else {
                        WingEditing.Frame frame = settings.partition(w);
                        if (!frame.compatible(w)) {
                           throw new IllegalArgumentException("翼平面已变化，请先重置分片");
                        }

                        WingPartition part = frame.partition();
                        WingPlanform shape = frame.shape(w);
                        if (request.action() == 0) {
                           if (Math.abs(request.by() - request.ay()) > 1.0E-6 || Math.abs(request.bx() - request.ax()) < 0.01) {
                              throw new IllegalArgumentException("切割线只能平行于当前弦向");
                           }

                           double[] a = frame.point(w, request.ax(), request.ay());
                           double[] b = frame.point(w, request.bx(), request.by());
                           part = part.split(shape, request.first(), a[0], a[1], b[0], b[1]);
                        } else if (request.action() == 1) {
                           part = part.merge(shape, request.first(), request.second());
                        } else {
                           WingPartition.Parameters old = part.cell(request.first()).parameters();
                           int profile = old.profile();
                           int symmetry = old.symmetry();
                           double lift = old.liftScale();
                           double drag = old.dragScale();
                           if (request.action() == 5) {
                              profile = (profile + 2) % 5 - 1;
                           } else if (request.action() == 6) {
                              symmetry = (symmetry + 2) % 3 - 1;
                           } else if (request.action() == 7 || request.action() == 8) {
                              lift = Math.max(0.0, Math.min(2.0, Math.rint((lift + (request.action() == 7 ? -0.1 : 0.1)) * 10.0) / 10.0));
                           } else if (request.action() == 9 || request.action() == 10) {
                              drag = Math.max(0.1, Math.min(3.0, Math.rint((drag + (request.action() == 9 ? -0.1 : 0.1)) * 10.0) / 10.0));
                           } else if (request.action() == 11) {
                              profile = -1;
                              symmetry = -1;
                              drag = 1.0;
                              lift = 1.0;
                           } else {
                              if (request.action() != 12 || request.ax() != Math.rint(request.ax()) || !(request.ax() >= -1.0) || !(request.ax() <= 3.0)) {
                                 throw new IllegalArgumentException("未知分片参数操作");
                              }

                              profile = (int)request.ax();
                           }

                           part = part.withParameters(request.first(), new WingPartition.Parameters(profile, symmetry, lift, drag, old.fit()));
                        }

                        WingEditing.Frame nextFrame = new WingEditing.Frame(frame.axis(), frame.originA(), frame.originB(), part);
                        WingAerodynamics.compile(w.surface(), nextFrame.inSurface(w), w.centerOffset(), w.reverseRootTip());
                        settings.partition(w, nextFrame);
                     }
                  } catch (IllegalArgumentException var191) {
                     this.message = var191.getMessage();
                     this.push(true);
                     return false;
                  }

                  settings.domain(w);
                  WingFitDisplay.refresh(ship);
                  synchronized (ship) {
                     ship.definitionEpoch++;
                     if (request.action() >= 2 || settings.domain(w).pieces().stream().anyMatch(p -> p.parameters().fit().mode() > 0)) {
                        ship.clearPhysics(null);
                     }
                  }

                  ship.controller.setChanged();

                  history.add(before, new PlannerEditHistory.WingState(ship, w));
                  this.message = switch (request.action()) {
                     case 0 -> "已拆分；各片按实际形状拟合，安装角继承整翼";
                     case 1 -> "已合并相邻编辑分片，连续翼仍统一求解";
                     case 4 -> "已重置编辑分片";
                     default -> "已保存分片参数；安装角继承所属翼面";
                  };
                  this.push(true);
                  return true;
               }
            } else {
               this.message = "数据已更新，请核对分片后重试";
               this.push(true);
               return false;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   public boolean requestFit(Player player, PlannerPayloads.FitEdit request) {
      if (this.stillValid(player) && request.menu() == this.containerId && this.token.equals(request.token()) && request.mode() >= 0 && request.mode() <= 4) {
         AeroRegistry.ShipAero ship = this.ship();
         if (ship != null && ship.logic.aeroEnabled() && !ship.rebuildPending && !ship.wings.isEmpty()) {
            PlannerPayloads.View current = this.snapshot();
            if (current.ship().equals(request.ship()) && current.wing().equals(request.wing()) && current.revision() == request.revision()) {
               SailWing w = ship.wings.get(this.wing);
               if (!w.enabled()) {
                  return false;
               } else {
                  WingSettings settings = ship.settings();
                  var history = PlannerEditHistory.of(player, ship);
                  var before = new PlannerEditHistory.WingState(ship, w);

                  try {
                     WingEditing.Frame frame = settings.partition(w);
                     if (!frame.compatible(w)) {
                        throw new IllegalArgumentException("翼平面已变化，请重置分片");
                     }

                     WingPartition part = frame.partition();
                     WingPartition local = frame.inSurface(w);
                     if (!request.cell().equals(PlannerPayloads.NONE)) {
                        part.cell(request.cell());
                     }

                     for (WingPartition.Cell cell : local.cells()) {
                        if (request.cell().equals(PlannerPayloads.NONE) || cell.id().equals(request.cell())) {
                           WingPlanform raw = WingFit.clipped(w.surface().planform(), cell);
                           WingFit f = WingFit.initial(request.mode(), raw, w.centerOffset(), w.reverseRootTip());
                           WingPartition.Parameters p = cell.parameters();
                           part = part.withParameters(cell.id(), new WingPartition.Parameters(p.profile(), p.symmetry(), p.liftScale(), p.dragScale(), f));
                        }
                     }

                     WingEditing.Frame next = new WingEditing.Frame(frame.axis(), frame.originA(), frame.originB(), part);
                     WingAerodynamics.compile(w.surface(), next.inSurface(w), w.centerOffset(), w.reverseRootTip());
                     settings.partition(w, next);
                     settings.domain(w);
                     WingFitDisplay.refresh(ship);
                  } catch (IllegalArgumentException var171) {
                     this.message = var171.getMessage();
                     this.push(true);
                     return false;
                  }

                  synchronized (ship) {
                     ship.definitionEpoch++;
                     ship.clearPhysics(null);
                  }

                  ship.controller.setChanged();
                  history.add(before, new PlannerEditHistory.WingState(ship, w));
                  this.message = "已按实际搭建形状拟合；参数仅测量显示";
                  this.push(true);
                  return true;
               }
            } else {
               this.message = "数据已更新，请重新选择拟合方式";
               this.push(true);
               return false;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   public void receive(PlannerPayloads.View view) {
      if (this.owner == null && view.containerId() == this.containerId) {
         this.clientView = view;
      }
   }

   static Set<Long> sailPositions(AeroRegistry.ShipAero ship, SailWing wing) {
      Map<Long, BlockState> blocks = wing.contraption() == null ? ship.blocks : ShipFitter.readMovingBlocks(wing.contraption());
      TreeSet<Long> sails = new TreeSet<>();

      for (long key : wing.positions()) {
         if (SailCompatibility.isSail(blocks.get(key))) {
            sails.add(key);
         }
      }

      return sails;
   }

   public static List<PlannerPayloads.Material> materialRows(AeroRegistry.ShipAero ship, SailWing wing) {
      if (!wing.enabled() || ship.buriedWings.contains(wing)) return List.of();
      return new WingMaterialFrontier(ship, wing).rows();
   }

   static void commitMaterials(AeroRegistry.ShipAero ship, SailWing master, Set<Long> positions){
      if (!master.enabled() || ship.buriedWings.contains(master)) throw new IllegalArgumentException("翼面没有外露部分");
      var frontier = new WingMaterialFrontier(ship, master);
      frontier.validate(positions);
      ship.settings().commitMaterials(master,ship.wings,positions,frontier.blocks);
   }

   void mergeWings(WingMaterialFrames.Merge request) {
      if (!matches(request.menu(),request.token()) || !bodyId().equals(request.assembly())) return;
      var owner = ship();
      if (owner == null || owner.rebuildPending || !owner.logic.aeroEnabled() || !request.master().equals(selectedWing)
          || request.revision() != owner.settings().revision() || wing >= owner.wings.size()) return;
      var master = owner.wings.get(wing);
      var other = owner.wings.stream().filter(w -> w != master && w.id().equals(request.other())).findFirst().orElse(null);
      if (other == null || !master.enabled() || !other.enabled() || !WingMerges.compatible(master,other)) {
         message = "请选择两片斜邻接触的普通翼面";
      } else {
         var frontier = new WingMaterialFrontier(owner,master);
         var chosen = new TreeSet<>(frontier.original());
         frontier.prune(chosen);
         var contact = frontier.candidates(Set.of()).stream().filter(other.positions()::contains).findFirst();
         if (contact.isEmpty()) message = "所选翼面没有可用的斜邻接触点";
         else {
            chosen.add(contact.get());
            try {
               var history = PlannerEditHistory.of(this.owner, owner);
               var before = new PlannerEditHistory.ColdState(List.of(owner));
               commitMaterials(owner,master,chosen);
               owner.controller.setChanged();
               history.addRefit(before);
               message = "已合并斜邻翼面，正在重新拟合";
            } catch (IllegalArgumentException e) {
               message = e.getMessage();
            }
         }
      }
      push(true);
   }

   public boolean requestMaterials(Player player, PlannerPayloads.MaterialEdit request) {
      if (this.stillValid(player) && request.menu() == this.containerId && this.token.equals(request.token()) && request.positions().size() <= 4096) {
         PlannerPayloads.View current = this.snapshot();
         AeroRegistry.ShipAero ship = this.ship();
         if (ship != null
            && ship.logic.aeroEnabled()
            && !ship.rebuildPending
            && current.ship().equals(request.ship())
            && current.wing().equals(request.wing())
            && current.revision() == request.revision()) {
               SailWing selected = ship.wings.get(this.wing);
               var history = PlannerEditHistory.of(player, ship);
               var before = new PlannerEditHistory.ColdState(List.of(ship));
               try{commitMaterials(ship,selected,request.positions());}
               catch(IllegalArgumentException failure){this.message="未保存翼面选择："+failure.getMessage();this.push(true);return false;}
               ship.controller.setChanged();
               history.addRefit(before);
               this.message = "已保存勾选，正在重新拟合";
               this.push(true);
               return true;
         } else {
            this.message = "数据已更新，请核对后重试";
            this.push(true);
            return false;
         }
      } else {
         return false;
      }
   }

   public boolean requestName(Player player, PlannerPayloads.NameEdit request) {
      if (this.stillValid(player)
         && request.menu() == this.containerId
         && this.token.equals(request.token())
         && request.name().length() <= 32
         && !request.name().isBlank()
         && !request.name().codePoints().anyMatch(c -> Character.isISOControl(c) || c == 167)) {
         PlannerPayloads.View current = this.snapshot();
         AeroRegistry.ShipAero ship = this.ship();
         if (ship != null
            && !ship.rebuildPending
            && !current.wings().isEmpty()
            && current.ship().equals(request.ship())
            && current.wing().equals(request.wing())
            && current.revision() == request.revision()) {
            var w = ship.wings.get(wing);
            var history = PlannerEditHistory.of(player, ship);
            var before = new PlannerEditHistory.WingState(ship, w);
            ship.settings().name(w, request.name());
            history.add(before, new PlannerEditHistory.WingState(ship, w));
            ship.controller.setChanged();
            this.message = "翼面名称已保存";
            this.push(true);
            return true;
         } else {
            this.message = "数据已更新，请核对后重试";
            this.push(true);
            return false;
         }
      } else {
         return false;
      }
   }

   public PlannerPayloads.View view() {
      return this.owner == null ? this.clientView : this.snapshot();
   }

   void requestPreview(WingPreviewPayload.Request request) {
      var key = request.key();
      if (matches(key.menu(), key.token()) && key.assembly().equals(bodyId())) pendingPreview = key;
   }

   private void pushPreview(ServerPlayer player, AeroRegistry.ShipAero ship) {
      if (pendingPreview == null || player.level().getGameTime() < nextPreview) return;
      var key = pendingPreview;
      pendingPreview = null;
      if (ship == null || !key.assembly().equals(bodyId()) || !key.wing().equals(selectedWing)
          || key.revision() != ship.settings().revision() || wing >= ship.wings.size()) return;
      nextPreview = player.level().getGameTime() + 5;
      PacketDistributor.sendToPlayer(player, WingPreviewGeometry.capture(key, ship, ship.wings.get(wing), members(), snapshot()));
   }

   void push(boolean force) {
      if (this.owner instanceof ServerPlayer player && player.connection != null) {
         AeroRegistry.ShipAero ship = this.ship();
         List<SailWing> list = ship == null || selectedWing == null ? List.of() : ship.wings;
         if(ship!=null)WingRelations.prepare(ship);
         this.selectWing(list);
         Object stamp = List.of(
            PlannerPlayerData.assemblies(this.owner),
            this.bodyId(),
            ship == null ? -1L : ship.settings().revision(),
            this.selectedWing == null ? PlannerPayloads.NONE : this.selectedWing,
            list.size(), assemblyStamp(),
            ship != null && ship.logic.aeroEnabled(),
            ship != null && ship.rebuildPending,
            this.message
         );
         if (force || !stamp.equals(this.lastStamp)) {
            this.lastStamp = stamp;
            PacketDistributor.sendToPlayer(player, this.snapshot(), new CustomPacketPayload[0]);
         }

         pushDirectory(force);
         pushPreview(player, ship);
      }
   }

   private Map<UUID,UUID> directoryParents(){
      var links=new HashMap<UUID,UUID>();var active=new HashSet<UUID>();for(var e:entries())active.add(e.wing.id());
      for(var e:entries()){var s=e.owner;var w=e.wing;if(!s.settings().control(w)&&WingRelations.parent(s,w).wing()==w)continue;WingRelations.prepare(s);UUID parent=null;var shared=s.assemblyWings.get(w);if(shared!=null&&shared.parentWing()!=null&&shared.parentWing()!=w)parent=shared.parentWing().id();
          if(parent==null){int index=s.wings.indexOf(w),p=WingRelations.links(s).parent()[index];if(p>=0&&p<s.wings.size()&&p!=index)parent=s.wings.get(p).id();}if(parent!=null&&active.contains(parent))links.put(w.id(),parent);
      }return links;
   }
   public WingDirectoryPayloads.State directoryState() {
      var root = rootShip();
      var view = snapshot();
      var directory = root == null ? new WingDirectory() : root.controller.wingDirectory();
      var history = root == null ? null : PlannerEditHistory.current(owner, root);
      return new WingDirectoryPayloads.State(containerId, token, bodyId(), directory.revision(),
         directory.rows(view.rows(), directoryParents()), directoryMessage,
         history != null && history.available(false), history != null && history.available(true));
   }

   public boolean requestDirectory(Player p, WingDirectoryPayloads.Edit request) {
      if (!stillValid(p) || request.menu() != containerId || !token.equals(request.token()) || !bodyId().equals(request.assembly())) return false;
      var root = rootShip();
      if (root == null || root.rebuildPending) return false;
      var directory = root.controller.wingDirectory();
      if (request.revision() != directory.revision()) {
         directoryMessage = "目录已更新，请重试";
         pushDirectory(true);
         return false;
      }
      if (request.operation() == 9) {
         var entries = entries();
         for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).wing.id().equals(request.node())) return clickMenuButton(p, 200 + i);
         }
         push(true);
         return false;
      }
      var history = PlannerEditHistory.of(p, root);
      if (request.operation() == 7 || request.operation() == 8) return replayHistory(history, request.operation() == 8);

      var active = new HashSet<UUID>();
      for (var e : entries()) active.add(e.wing.id());
      var before = new PlannerEditHistory.DirectoryState(directory);
      try {
         switch (request.operation()) {
            case 0 -> directory.createPlannerGroup(request.parent(), request.name());
            case 1 -> directory.rename(request.node(), request.name());
            case 2 -> directory.append(request.node(), request.parent(), snapshot().rows(), directoryParents());
            case 3 -> directory.remove(request.node());
            case 4 -> directory.toggle(request.node(), active);
            case 5, 6 -> directory.place(request.node(), request.parent(), request.operation() == 6, snapshot().rows(), directoryParents());
            default -> throw new IllegalArgumentException("未知目录操作");
         }
         if (request.operation() != 4) history.add(before, new PlannerEditHistory.DirectoryState(directory));
         root.controller.setChanged();
         directoryMessage = "目录已保存";
         pushDirectory(true);
         return true;
      } catch (IllegalArgumentException failure) {
         directoryMessage = failure.getMessage();
         pushDirectory(true);
         return false;
      }
   }

   private boolean replayHistory(PlannerEditHistory history, boolean redo) {
      boolean changed = history.replay(redo);
      directoryMessage = "";
      message = changed ? (redo ? "已重做" : "已撤销") : "没有可恢复的编辑，或结构、设置已变化";
      push(true);
      return changed;
   }

   private void pushDirectory(boolean force) {
      if (owner instanceof ServerPlayer p && p.connection != null) {
         var state = directoryState();
         Object stamp = List.of(state.assembly(), state.revision(), state.rows(), state.message(), state.undo(), state.redo());
         if (force || !stamp.equals(lastDirectoryStamp)) {
            lastDirectoryStamp = stamp;
            for (var chunk : WingDirectoryPayloads.chunks(state, ++directoryGeneration)) PacketDistributor.sendToPlayer(p, chunk);
         }
      }
   }

   public void broadcastChanges() {
      super.broadcastChanges();
      this.push(false);
   }

   public static boolean edit(AeroRegistry.ShipAero ship, int index, int action) {
      if (index < 0 || index >= ship.wings.size() || ship.hullBlob == null) {
         return false;
      } else if (!ship.wings.get(index).enabled()) {
         return false;
      } else {
         SailWing w = ship.wings.get(index);
         WingSurface s = w.surface();
         if(action==36){ship.settings().toggleControl(w);WingRelations.prepare(ship);ship.unsteady.clear();ship.clearPhysics(null);ship.controller.setChanged();return true;}
         if (action == 2 || action == 3) {
            s = s.rotated(Math.toRadians(action == 2 ? 15.0 : -15.0));
         } else if (action == 17) {
            s = s.withFrame(-s.forwardX(), -s.forwardY(), -s.forwardZ(), s.spanX(), s.spanY(), s.spanZ(), s.nx(), s.ny(), s.nz());
         } else if (action == 24 || action == 25) {
            s = s.rotated(Math.toRadians(action == 24 ? -1.0 : 1.0));
         } else if (action >= 26 && action <= 29) {
            s = s.withInstallation(
               s.pitch() + (double)(action == 26 ? -1 : (action == 27 ? 1 : 0)), s.roll() + (double)(action == 28 ? -1 : (action == 29 ? 1 : 0))
            );
         } else if (action >= 20 && action <= 23) {
            s = s.withProfile(WingProfile.from(action - 20));
         } else if (action == 4) {
            s = s.withFrame(s.forwardX(), s.forwardY(), s.forwardZ(), -s.spanX(), -s.spanY(), -s.spanZ(), s.nx(), s.ny(), s.nz());
         } else if (action == 5) {
            s = s.withFrame(s.forwardX(), s.forwardY(), s.forwardZ(), s.spanX(), s.spanY(), s.spanZ(), -s.nx(), -s.ny(), -s.nz());
         } else if (action == 6) {
            s = s.withProfile(WingProfile.from(s.profile().ordinal() + 1));
         } else if (action == 11) {
            s = ship.settings().mode(w,WingMode.from(ship.settings().mode(w).ordinal()+1),BladeGeometry.hub(ship,w)).surface();
         } else if (action != 12) {
            if (action == 7) {
               Vector3d n = new Vector3d(s.nx(), s.ny(), s.nz());
               Vector3d f = new Vector3d(ship.forwardX, 0.0, ship.forwardZ);
               Vector3d up = new Vector3d(0.0, (double)ship.controller.axisUp(), 0.0);
               Vector3d center = WingAssembler.geometryCenter(ShipFitter.readBlocks(ship.subLevel));
               if (w.contraption() != null) {
                  Pose3d pose = w.pose(1.0F);
                  pose.transformNormalInverse(f);
                  pose.transformNormalInverse(up);
                  pose.transformPositionInverse(center);
               }

               if (n.dot(up) < 0.0) {
                  n.negate();
               }

               f.fma(-f.dot(n), n);
               if (f.lengthSquared() < 1.0E-8) {
                  f.set(Math.abs(n.x) < 0.8 ? 1.0 : 0.0, Math.abs(n.x) < 0.8 ? 0.0 : 1.0, 0.0).fma(-f.dot(n), n);
               }

               f.normalize();
               Vector3d side = n.cross(f, new Vector3d()).normalize();
               if (new Vector3d(s.x(), s.y(), s.z()).sub(center).dot(side) < 0.0) {
                  side.negate();
               }

               s = s.withFrame(f.x, f.y, f.z, side.x, side.y, side.z, n.x, n.y, n.z).resetAngles();
            } else if (action < 30 || action > 35) {
               return false;
            }
         }

         if(action==7&&ship.settings().mode(w)==WingMode.BLADE){
            s=ship.settings().mode(w,WingMode.BLADE,BladeGeometry.hub(ship,w)).surface().withInstallation(0,0).withYawReadout(0);
         }
         SailWing updated = w.withSurface(s);
         if (action >= 30 && action <= 35) {
            updated = ship.settings().move(w, (action - 30) / 2, action % 2 == 0 ? -0.0625 : 0.0625);
         }

         if (action == 12) {
            updated = updated.withRootTipReversed(!w.reverseRootTip());
         }

         if (action == 7) {
            updated = updated.withRootTipReversed(false);
         }

         ArrayList<SailWing> wings = new ArrayList<>(ship.wings);
         wings.set(index, updated);
         synchronized (ship) {
            ship.definitionEpoch++;
            ship.wings = List.copyOf(wings);
            ship.clearPhysics(null);
            ship.settings().store(updated);
            ship.settings().domain(updated);
            WingRelations.prepare(ship);
            WingFitDisplay.refresh(ship);
         }

         ship.controller.setChanged();
         Aerodynamics.LOGGER
            .info(
               "wing planner edited ship={} wing={} action={} chordDirection=({},{},{})",
               new Object[]{ship.subLevel.getUniqueId(), WingSettings.key(w), action, s.forwardX(), s.forwardY(), s.forwardZ()}
            );
         return true;
      }
   }

   public ItemStack quickMoveStack(Player p, int i) {
      return ItemStack.EMPTY;
   }

   public static boolean lifecycle(AeroRegistry.ShipAero ship, int index, int action) {
      return lifecycle(ship, index, action, true);
   }

   private static boolean lifecycle(AeroRegistry.ShipAero ship, int index, int action, boolean rebuild) {
      if (index >= 0 && index < ship.wings.size() && !ship.rebuildPending) {
         SailWing wing = ship.wings.get(index);
         WingLifecycle old = wing.lifecycle();
         WingLifecycle next;
         if (action == 14 && old.enabled()) {
            next = new WingLifecycle(true, true, false);
         } else if (action == 15 && old.enabled()) {
            next = new WingLifecycle(false, old.confirmed(), old.review());
         } else {
            if (action != 16 || old.enabled()) {
               return false;
            }

            next = new WingLifecycle(true, false, false);
         }

         synchronized (ship) {
            ArrayList<SailWing> wings = new ArrayList<>(ship.wings);
            wings.set(index, wing.withLifecycle(next));
            if(action==14)ship.wings = List.copyOf(wings);
            ship.settings().lifecycle(wing, next);
            ship.definitionEpoch++;
         }

         ship.controller.setChanged();
         if (action != 14 && rebuild) {
            AeroEvents.scheduleRebuild(ship);
         }

         return true;
      } else {
         return false;
      }
   }

   boolean matches(int id, UUID requestToken) {
      return id == this.containerId && this.token.equals(requestToken);
   }

   public boolean stillValid(Player p) {
      return p == this.owner && p.isAlive() && this.stack == WingPlannerItem.held(p) && !this.stack.isEmpty();
   }
}
