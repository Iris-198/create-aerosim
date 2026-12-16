// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.WingAerodynamics;
import aerocore.WingPartition;
import aerocore.WingProfile;
import aerocore.WingSurface;
import aerocore.WingFit.Piece;
import aerocore.mod.WingEditing.Frame;
import aerocore.skin.Mesh;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.Map.Entry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;
import org.joml.Vector3d;

public final class WingSettings {
   private final Map<String, CompoundTag> entries = new TreeMap<>();
   private final Map<String, TreeSet<Long>> selectedBlocks = new TreeMap<>();
   private long revision;
   private double hullShapeAssist=1.0;
   private final WingMerges merges=new WingMerges();
   private final Map<String, WingSettings.Compiled> compiled = new HashMap<>();
   private final Map<String, ArrayDeque<CompoundTag>> partitionUndo = new HashMap<>();
   private final Map<String, ArrayDeque<CompoundTag>> partitionRedo = new HashMap<>();

   public synchronized WingAerodynamics.Domain domain(SailWing wing) {
      String key = key(wing);
      CompoundTag source = this.entries.get(key);
      WingSettings.Compiled cached = this.compiled.get(key);
      if (cached != null && cached.wing == wing && cached.source == source) {
         return cached.domain;
      } else {
         WingAerodynamics.Domain result;
         try {
            Frame frame = this.partition(wing);
            if (!frame.compatible(wing)) {
               throw new IllegalArgumentException("翼平面已变化，请重置分片");
            }

            result = mode(wing)==WingMode.BLADE?WingAerodynamics.compileBlade(wing.surface(),frame.inSurface(wing),wing.centerOffset(),wing.reverseRootTip())
               :WingAerodynamics.compile(wing.surface(), frame.inSurface(wing), wing.centerOffset(), wing.reverseRootTip());
         } catch (IllegalArgumentException var7) {
            boolean blade=mode(wing)==WingMode.BLADE;
            result=WingAerodynamics.compileUncut(wing.surface(),blade?wing.centerOffset():0,blade&&wing.reverseRootTip(),blade);
            Aerodynamics.LOGGER.warn("wing {} partition requires reset; using current whole-wing geometry: {}", key, var7.getMessage());
         }

         this.compiled.put(key, new WingSettings.Compiled(wing, source, result));
         return result;
      }
   }

   public synchronized WingMode mode(SailWing wing){
      var tag=entries.get(key(wing));return tag!=null&&tag.contains("Mode")?WingMode.from(tag.getInt("Mode"))
          :wing.surface().symmetric()?WingMode.SYMMETRIC:WingMode.GENERAL;
   }
   public synchronized boolean control(SailWing wing){var tag=entries.get(key(wing));return tag!=null&&tag.contains("ControlSurface")?tag.getBoolean("ControlSurface"):wing.integrated();}
   public synchronized void toggleControl(SailWing wing){var tag=entries.getOrDefault(key(wing),frame(wing.surface())).copy();tag.putBoolean("ControlSurface",!control(wing));metadata(tag,wing);entries.put(key(wing),tag);revision++;}
   public synchronized SailWing mode(SailWing wing,WingMode mode,org.joml.Vector3dc hub){
      var tag=entries.getOrDefault(key(wing),frame(wing.surface())).copy();
      var s=wing.surface();
      if(mode==WingMode.BLADE){
         var n=new Vector3d(s.nx(),s.ny(),s.nz());var radial=new Vector3d(s.x(),s.y(),s.z()).sub(hub);radial.fma(-radial.dot(n),n);
         if(radial.lengthSquared()<1e-8)radial.set(s.spanX(),s.spanY(),s.spanZ());radial.normalize();
         var f=new Vector3d(radial).cross(n).normalize();
         var actual=s.aerodynamicFrame()[2];var actualNormal=new Vector3d(actual[0],actual[1],actual[2]);
         double pitch=Math.toDegrees(Math.atan2(-actualNormal.dot(f),actualNormal.dot(n)));
         double roll=Math.toDegrees(Math.asin(Math.clamp(-actualNormal.dot(radial),-1,1)));
         s=s.withFrame(f.x,f.y,f.z,radial.x,radial.y,radial.z,n.x,n.y,n.z).withInstallation(pitch,roll);
      }
      s=s.withSymmetric(mode==WingMode.SYMMETRIC);var next=wing.withSurface(s);
      tag.merge(frame(s));metadata(tag,next);tag.putInt("Mode",mode.ordinal());
      // Changing the parameter axes invalidates cuts expressed in the previous axes; preserve exact footprint.
      if(mode==WingMode.BLADE){tag.remove("Partition");partitionUndo.remove(key(wing));partitionRedo.remove(key(wing));}
      entries.put(key(wing),tag);compiled.remove(key(wing));revision++;return next;
   }

   public synchronized List<Piece> fittedPieces(SailWing wing) {
      return this.domain(wing).pieces();
   }

   public synchronized WingSurface fittedSurface(SailWing wing) {
      WingAerodynamics.Domain d = this.domain(wing);
      return d.shape() == null ? wing.surface() : wing.surface().withPlanform(d.shape());
   }

   public synchronized Frame partition(SailWing wing) {
      CompoundTag t = this.entries.get(key(wing));
      return t != null && t.contains("Partition", 10) ? WingEditing.load(t.getCompound("Partition")) : WingEditing.initial(wing);
   }

   public synchronized boolean partitionUndoable(SailWing wing) {
      return !this.partitionUndo.getOrDefault(key(wing), new ArrayDeque<>()).isEmpty();
   }

   public synchronized boolean partitionRedoable(SailWing wing) {
      return !this.partitionRedo.getOrDefault(key(wing), new ArrayDeque<>()).isEmpty();
   }

   private static void pushPartition(Map<String, ArrayDeque<CompoundTag>> history, String key, CompoundTag state) {
      ArrayDeque<CompoundTag> list = history.computeIfAbsent(key, k -> new ArrayDeque<>());
      if (list.size() >= 32) {
         list.removeFirst();
      }

      list.addLast(state.copy());
   }

   public synchronized void partition(SailWing wing, Frame frame) {
      String k = key(wing);
      CompoundTag t = this.entries.getOrDefault(k, frame(wing.surface())).copy();
      metadata(t, wing);
      pushPartition(this.partitionUndo, k, t.getCompound("Partition"));
      this.partitionRedo.remove(k);
      t.put("Partition", WingEditing.save(frame));
      this.entries.put(k, t);
      this.revision++;
   }

   public synchronized boolean partitionHistory(SailWing wing, boolean redo) {
      String k = key(wing);
      Map<String, ArrayDeque<CompoundTag>> source = redo ? this.partitionRedo : this.partitionUndo;
      Map<String, ArrayDeque<CompoundTag>> destination = redo ? this.partitionUndo : this.partitionRedo;
      ArrayDeque<CompoundTag> list = source.get(k);
      if (list != null && !list.isEmpty()) {
         CompoundTag t = this.entries.getOrDefault(k, frame(wing.surface())).copy();
         pushPartition(destination, k, t.getCompound("Partition"));
         CompoundTag restored = list.removeLast();
         if (restored.isEmpty()) {
            t.remove("Partition");
         } else {
            t.put("Partition", restored);
         }

         this.entries.put(k, t);
         this.revision++;
         return true;
      } else {
         return false;
      }
   }

   public synchronized long revision() {
      return this.revision;
   }

   public synchronized double hullShapeAssist(){return this.hullShapeAssist;}
   public synchronized void setHullShapeAssist(double value){
      if(Double.isFinite(value))this.hullShapeAssist=Math.clamp(Math.rint(value*10)/10,0,2);
   }

   synchronized CompoundTag editorState(SailWing wing) {
      var tag = entries.get(key(wing));
      return tag == null ? null : tag.copy();
   }

   synchronized void restoreEditorState(SailWing wing, CompoundTag tag) {
      String id = key(wing);
      if (tag == null) entries.remove(id);
      else entries.put(id, tag.copy());
      compiled.remove(id);
      revision++;
   }

   public synchronized double positionOffset(SailWing wing, int axis) {
      CompoundTag t = this.entries.get(key(wing));
      double v = t == null ? 0.0 : t.getDouble("Offset" + axis);
      return Double.isFinite(v) ? Math.clamp(v, -8.0, 8.0) : 0.0;
   }

   public synchronized SailWing move(SailWing wing, int axis, double delta) {
      double previous = this.positionOffset(wing, axis);
      double next = Math.clamp(Math.rint((previous + delta) * 16.0) / 16.0, -8.0, 8.0);
      double change = next - previous;
      CompoundTag t = this.entries.getOrDefault(key(wing), frame(wing.surface())).copy();
      t.putDouble("Offset" + axis, next);
      Frame editing = this.partition(wing);
      int a = (editing.axis() + 1) % 3;
      int b = (editing.axis() + 2) % 3;
      t.put(
         "Partition",
         WingEditing.save(
            new Frame(editing.axis(), editing.originA() + (a == axis ? change : 0.0), editing.originB() + (b == axis ? change : 0.0), editing.partition())
         )
      );

      for (Map<String, ArrayDeque<CompoundTag>> history : List.of(this.partitionUndo, this.partitionRedo)) {
         ArrayDeque<CompoundTag> list = history.get(key(wing));
         if (list != null) {
            ArrayDeque<CompoundTag> rebased = new ArrayDeque<>();

            for (CompoundTag saved : list) {
               if (saved.isEmpty()) {
                  rebased.add(saved);
               } else {
                  Frame frame = WingEditing.load(saved);
                  int ha = (frame.axis() + 1) % 3;
                  int hb = (frame.axis() + 2) % 3;
                  rebased.add(
                     WingEditing.save(
                        new Frame(frame.axis(), frame.originA() + (ha == axis ? change : 0.0), frame.originB() + (hb == axis ? change : 0.0), frame.partition())
                     )
                  );
               }
            }

            history.put(key(wing), rebased);
         }
      }

      this.entries.put(key(wing), t);
      this.revision++;
      return wing.translated(axis == 0 ? change : 0.0, axis == 1 ? change : 0.0, axis == 2 ? change : 0.0);
   }

   public synchronized String name(SailWing wing) {
      CompoundTag t = this.entries.get(key(wing));
      return t == null ? "" : t.getString("Name");
   }

   public synchronized void name(SailWing wing, String value) {
      CompoundTag t = this.entries.getOrDefault(key(wing), frame(wing.surface())).copy();
      metadata(t, wing);
      t.putString("Name", value.strip());
      t.putBoolean("PlannerNamed", true);
      this.entries.put(key(wing), t);
      this.revision++;
   }

   synchronized boolean needsPlannerName(SailWing wing) {
      var tag = entries.get(key(wing));
      if (tag == null) return true;
      String value = tag.getString("Name");
      return value.isBlank() || wing.integrated() && !tag.getBoolean("PlannerNamed") && value.matches("集成襟翼[1-9][0-9]*");
   }

   public synchronized List<WingSettings.Missing> missing(List<SailWing> current) {
      HashSet<String> active = new HashSet<>();

      for (SailWing wing : current) {
         active.add(key(wing));
      }

      ArrayList<WingSettings.Missing> result = new ArrayList<>();

      for (Entry<String, CompoundTag> e : this.entries.entrySet()) {
         if (!active.contains(e.getKey())) {
            CompoundTag t = e.getValue();
            if (t.getBoolean("Confirmed") || t.getBoolean("Disabled") || !t.getString("Name").isBlank() || t.contains("Partition", 10)) {
               try {
                  result.add(
                     new WingSettings.Missing(UUID.fromString(e.getKey()), t.getString("Name"), t.getBoolean("Disabled"), t.getLongArray("Positions").length)
                  );
               } catch (IllegalArgumentException var8) {
               }
            }
         }
      }

      return List.copyOf(result);
   }

   public synchronized void observeMissing(List<SailWing> current) {
      HashSet<String> active = new HashSet<>();

      for (SailWing w : current) {
         active.add(key(w));
      }

      boolean changed = false;

      for (Entry<String, CompoundTag> e : this.entries.entrySet()) {
         if (!active.contains(e.getKey()) && e.getValue().getBoolean("Confirmed") && !e.getValue().getBoolean("Review")) {
            e.getValue().putBoolean("Review", true);
            changed = true;
         }
      }

      if (changed) {
         this.revision++;
      }
   }

   /** Only call after complete static, moving and API geometry capture; publish with that generation. */
   public synchronized void pruneAbsent(List<SailWing> current) {
      var active=new HashSet<String>();var selections=new HashSet<String>();
      for(var w:current){active.add(key(w));for(long anchor:w.positions())selections.add(selectionKey(w.scope(),anchor));for(long anchor:merges.anchors(w.scope(),w.positions()))selections.add(selectionKey(w.scope(),anchor));}
      // Moving assemblies can temporarily disappear from the neutral-pose scan while
      // Create rebuilds or rotates their contraption. Keep their settings and manual
      // block selections pending so reconcile does not erase them during that gap.
      boolean changed=entries.entrySet().removeIf(e->!active.contains(e.getKey())
         && !e.getValue().getString("Scope").startsWith("moving:"));
      changed|=selectedBlocks.keySet().removeIf(k->!selections.contains(k)&&!k.startsWith("moving:"));
      compiled.keySet().retainAll(active);partitionUndo.keySet().retainAll(active);partitionRedo.keySet().retainAll(active);
      if(changed)revision++;
   }

   public static String key(SailWing w) {
      return w.id() == null ? legacyKey(w) : w.id().toString();
   }

   private static String legacyKey(SailWing w) {
      return (w.contraption() == null ? "static:" : "moving:") + w.leader();
   }

   public static CompoundTag frame(WingSurface s) {
      CompoundTag t = new CompoundTag();
      t.putDouble("Fx", s.forwardX());
      t.putDouble("Fy", s.forwardY());
      t.putDouble("Fz", s.forwardZ());
      t.putDouble("Sx", s.spanX());
      t.putDouble("Sy", s.spanY());
      t.putDouble("Sz", s.spanZ());
      t.putDouble("Nx", s.nx());
      t.putDouble("Ny", s.ny());
      t.putDouble("Nz", s.nz());
      t.putDouble("Pitch", s.pitch());
      t.putDouble("Roll", s.roll());
      t.putDouble("Yaw", s.yaw());
      t.putInt("Profile", s.profile().ordinal());
      t.putDouble("Thickness", s.visualThickness());
      t.putBoolean("Symmetric", s.symmetric());
      return t;
   }

   private static void metadata(CompoundTag tag, SailWing w) {
      tag.putString("Scope", w.scope());
      tag.putLongArray("Positions", w.positions().stream().mapToLong(Long::longValue).sorted().toArray());
      tag.putBoolean("ReverseRootTip", w.reverseRootTip());
      tag.putLong("GeometryStamp", geometryStamp(w));
   }

   private static long geometryStamp(SailWing w) {
      long value = -3750763034362895579L;

      for (long p : new TreeSet<>(w.positions())) {
         value = (value ^ p) * 1099511628211L;
      }

      Mesh mesh = w.wingMesh();
      WingSurface s = w.surface();
      long geometry = 0L;

      for (int i = 0; i < mesh.vCount; i++) {
         long vertex = 17L;

         for (double v : new double[]{mesh.px[i] - s.x(), mesh.py[i] - s.y(), mesh.pz[i] - s.z()}) {
            vertex = (vertex ^ Math.round(v * 100000.0)) * 1099511628211L;
         }

         geometry += vertex;
      }

      return value ^ geometry;
   }

   public synchronized void lifecycle(SailWing wing, WingLifecycle state) {
      CompoundTag t = this.entries.getOrDefault(key(wing), frame(wing.surface())).copy();
      metadata(t, wing);
      t.putBoolean("Disabled", !state.enabled());
      t.putBoolean("Confirmed", state.confirmed());
      t.putBoolean("Review", state.review());
      this.entries.put(key(wing), t);
      this.revision++;
   }

   public synchronized void store(SailWing wing) {
      String key = key(wing);
      CompoundTag t = this.entries.getOrDefault(key, new CompoundTag()).copy();
      t.merge(frame(wing.surface()));
      metadata(t, wing);
      this.entries.put(key, t);
      this.revision++;
   }

   private static String selectionKey(String scope, long anchor) {
      return scope + ":" + anchor;
   }

   public synchronized Set<Long> selectedBlocks(String scope, long anchor) {
      return Set.copyOf(this.selectedBlocks.getOrDefault(selectionKey(scope, anchor), new TreeSet<>()));
   }

   public synchronized boolean toggleSelectedBlock(String scope, long anchor, long block) {
      TreeSet<Long> positions = this.selectedBlocks.computeIfAbsent(selectionKey(scope, anchor), k -> new TreeSet<>());
      boolean selected;
      if (!positions.remove(block)) {
         if (positions.size() >= 4096) {
            return false;
         }

         positions.add(block);
         selected = true;
      } else {
         selected = false;
      }

      this.revision++;
      return selected;
   }

   public synchronized int selectedBlockCount(String scope, long anchor) {
      return this.selectedBlocks.getOrDefault(selectionKey(scope, anchor), new TreeSet<>()).size();
   }

   public synchronized Set<Long> selectedFor(String scope, Set<Long> sails) {
      TreeSet<Long> result = new TreeSet<>();

      var anchors=new TreeSet<Long>(sails);anchors.addAll(this.merges.anchors(scope,sails));
      for (long anchor : anchors) {
         result.addAll(this.selectedBlocks(scope, anchor));
      }

      return Set.copyOf(result);
   }

   public synchronized void setSelected(String scope, Set<Long> sails, Set<Long> blocks) {
      if(blocks.size()>4096)throw new IllegalArgumentException("可选翼块超过4096");
      for (long anchor : sails) {
         this.selectedBlocks.remove(selectionKey(scope, anchor));
      }

      if(!sails.isEmpty())this.selectedBlocks.put(selectionKey(scope,new TreeSet<>(sails).first()),new TreeSet<>(blocks));

      this.revision++;
   }

   synchronized WingRecognition.Report reconcile(String scope,WingRecognition.Report report,Map<Long,net.minecraft.world.level.block.state.BlockState> blocks){
      return this.merges.reconcile(scope,report,blocks);
   }

   synchronized void retainMergeScopes(Set<String> active){if(this.merges.retainScopes(active))this.revision++;}

   /** Validated selection commits links and ordinary materials together in a copy, then publishes one settings revision. */
   synchronized void commitMaterials(SailWing master,List<SailWing> wings,Set<Long> chosen,Map<Long,net.minecraft.world.level.block.state.BlockState> blocks){
      if(chosen.size()>4096)throw new IllegalArgumentException("可选翼块超过4096");
      var staged=this.copy();var selected=new TreeSet<Long>();
      var targets=new ArrayList<SailWing>();for(var wing:wings)if(wing!=master&&WingMerges.compatible(master,wing)&&!Collections.disjoint(wing.positions(),chosen))targets.add(wing);
      targets.sort(Comparator.comparingLong(SailWing::leader));
      for(var target:targets)staged.merges.merge(master,target,blocks);
      for(long key:chosen)if(!SailCompatibility.isSail(blocks.get(key)))selected.add(key);
      for(var target:targets)for(long key:target.positions())if(!SailCompatibility.isSail(blocks.get(key)))selected.add(key);
      if(selected.size()>4096)throw new IllegalArgumentException("合并后的可选翼块超过4096");
      var sails=new TreeSet<Long>();for(long key:master.positions())if(SailCompatibility.isSail(blocks.get(key)))sails.add(key);
      if(sails.isEmpty()||!SailCompatibility.isSail(blocks.get(master.leader())))throw new IllegalArgumentException("翼面锚点风帆已拆除");
      // Retain each original anchor's material ownership so removing that anchor can release its wing.
      var assigned=new HashSet<Long>();
      var anchors=new TreeSet<Long>(sails);anchors.addAll(staged.merges.anchors(master.scope(),sails));
      for(long anchor:anchors){var values=staged.selectedBlocks.get(selectionKey(master.scope(),anchor));if(values!=null){values.retainAll(selected);assigned.addAll(values);}}
      for(var target:targets){
         for(long key:target.positions())if(!SailCompatibility.isSail(blocks.get(key)))assigned.add(key);
      }
      selected.removeAll(assigned);
      var own=staged.selectedBlocks.computeIfAbsent(selectionKey(master.scope(),master.leader()),k->new TreeSet<>());own.addAll(selected);
      if(staged.selectedFor(master.scope(),sails).size()>4096)throw new IllegalArgumentException("可选翼块超过4096");
      staged.revision++;this.load(staged.save());
   }

   public synchronized List<SailWing> apply(List<SailWing> wings) {
      HashMap<Integer, String> matched = new HashMap<>();
      HashSet<String> used = new HashSet<>();

      for (int i = 0; i < wings.size(); i++) {
         SailWing w = wings.get(i);
         String preferred=this.merges.preferred(w.scope(),w.positions());
         String k = preferred!=null&&this.entries.containsKey(preferred)?preferred:key(w);
         if (!this.entries.containsKey(k)) {
            k = legacyKey(w);
         }

         if (this.entries.containsKey(k) && used.add(k)) {
            matched.put(i, k);
         }
      }

      ArrayList<WingSettings.Match> candidates = new ArrayList<>();

      for (int i = 0; i < wings.size(); i++) {
         if (!matched.containsKey(i)) {
            SailWing wx = wings.get(i);

            for (Entry<String, CompoundTag> e : this.entries.entrySet()) {
               if (!used.contains(e.getKey()) && wx.scope().equals(e.getValue().getString("Scope"))) {
                  long[] positions = e.getValue().getLongArray("Positions");
                  int common = 0;

                  for (long p : positions) {
                     if (wx.positions().contains(p)) {
                        common++;
                     }
                  }

                  if (common > 0) {
                     candidates.add(new WingSettings.Match(i, e.getKey(), common, (double)common / (double)(positions.length + wx.positions().size() - common)));
                  }
               }
            }
         }
      }

      candidates.sort(
         Comparator.comparingDouble(WingSettings.Match::score)
            .reversed()
            .thenComparing(Comparator.comparingInt(WingSettings.Match::common).reversed())
            .thenComparing(WingSettings.Match::key)
            .thenComparingInt(WingSettings.Match::index)
      );

      for (WingSettings.Match c : candidates) {
         if ((
               !wings.get(c.index).scope().startsWith("moving:")
                  || !candidates.stream()
                     .anyMatch(other -> other.index == c.index && !other.key.equals(c.key) && other.score == c.score && other.common == c.common)
            )
            && !matched.containsKey(c.index)
            && used.add(c.key)) {
            matched.put(c.index, c.key);
         }
      }

      ArrayList<SailWing> out = new ArrayList<>();

      for (int ix = 0; ix < wings.size(); ix++) {
         SailWing wx = wings.get(ix);
         String previous = matched.get(ix);
         String source = previous;
         if (previous == null) {
            for (WingSettings.Match cx : candidates) {
               if (cx.index == ix) {
                  boolean ambiguous = wx.scope().startsWith("moving:")
                     && candidates.stream()
                        .anyMatch(other -> other.index == cx.index && !other.key.equals(cx.key) && other.score == cx.score && other.common == cx.common);
                  if (!ambiguous) {
                     source = cx.key;
                  }
                  break;
               }
            }
         }

         CompoundTag tag = source == null ? frame(wx.surface()) : this.entries.get(source).copy();
         if (previous == null && source != null) {
            // A newly recognized wing may inherit aerodynamic settings, but has its own directory name.
            tag.remove("Name");
            tag.remove("PlannerNamed");
         }

         UUID id;
         try {
            id = UUID.fromString(previous);
         } catch (Exception var20) {
            id = UUID.randomUUID();
         }

         boolean nativeBlade = NativePropeller.owns(wx.contraption());
         WingSurface s = nativeBlade ? applyNativeBlade(wx.surface(), tag) : applyFrame(wx.surface(), tag);
         if (wx.measuredThickness() > 0.0) {
            s = s.withVisualThickness(wx.measuredThickness());
         }

         boolean review = tag.getBoolean("Confirmed")
            && (tag.getBoolean("Review") || tag.contains("GeometryStamp") && tag.getLong("GeometryStamp") != geometryStamp(wx));
         WingLifecycle state = new WingLifecycle(!tag.getBoolean("Disabled"), tag.getBoolean("Confirmed"), review);
         SailWing next = new SailWing(
            s,
            wx.positions(),
            wx.leader(),
            wx.contraption(),
            id,
            wx.geometryCenter(),
            tag.getBoolean("ReverseRootTip"),
            wx.measuredThickness(),
            wx.envelope(),
            state,
            wx.bodyEnvelope(),
            wx.integrated()
         );
         double[] move = new double[3];

         for (int axis = 0; axis < 3; axis++) {
            double value = tag.getDouble("Offset" + axis);
            move[axis] = Double.isFinite(value) ? Math.clamp(value, -8.0, 8.0) : 0.0;
         }

         next = next.translated(move[0], move[1], move[2]);
         tag.putBoolean("Review", review);
         tag.merge(frame(s));
         metadata(tag, next);
         tag.putLong("GeometryStamp", geometryStamp(wx));
         if (previous != null && !previous.equals(id.toString())) {
            this.entries.remove(previous);
         }

         this.entries.put(id.toString(), tag);
         out.add(next);
      }

      HashSet<String> active = new HashSet<>();

      for (SailWing wxx : out) {
         active.add(key(wxx));
      }

      Iterator<String> it = this.entries.keySet().iterator();

      while (this.entries.size() > 1024 && it.hasNext()) {
         String kx = it.next();
         if (!active.contains(kx)) {
            it.remove();
         }
      }

      this.revision++;
      return List.copyOf(out);
   }

   static WingSurface applyNativeBlade(WingSurface fitted, CompoundTag tag) {
      var profile = tag.contains("Profile") ? WingProfile.from(tag.getInt("Profile")) : fitted.profile();
      if (!tag.getBoolean("NativeBladeFit")) {
         for (String field : List.of("Partition", "Offset0", "Offset1", "Offset2", "ReverseRootTip")) tag.remove(field);
      }
      tag.putBoolean("NativeBladeFit", true);
      tag.putInt("Mode", WingMode.BLADE.ordinal());
      tag.putBoolean("ControlSurface", false);
      return fitted.withProfile(profile);
   }

   private static WingSurface applyFrame(WingSurface s, CompoundTag t) {
      Vector3d f = new Vector3d(t.getDouble("Fx"), t.getDouble("Fy"), t.getDouble("Fz"));
      Vector3d side = new Vector3d(t.getDouble("Sx"), t.getDouble("Sy"), t.getDouble("Sz"));
      Vector3d n = new Vector3d(t.getDouble("Nx"), t.getDouble("Ny"), t.getDouble("Nz"));
      Vector3d original = new Vector3d(s.nx(), s.ny(), s.nz());
      if (f.isFinite()
         && side.isFinite()
         && n.isFinite()
         && Math.abs(f.lengthSquared() - 1.0) < 1.0E-5
         && Math.abs(side.lengthSquared() - 1.0) < 1.0E-5
         && Math.abs(n.lengthSquared() - 1.0) < 1.0E-5
         && Math.abs(f.dot(side)) < 1.0E-5
         && Math.abs(f.dot(n)) < 1.0E-5
         && Math.abs(side.dot(n)) < 1.0E-5
         && Math.abs(n.dot(original)) > 0.999) {
         s = s.withFrame(f.x, f.y, f.z, side.x, side.y, side.z, n.x, n.y, n.z).withProfile(WingProfile.from(t.getInt("Profile")));
         if(t.contains("Mode"))s=s.withSymmetric(WingMode.from(t.getInt("Mode"))==WingMode.SYMMETRIC);
         else if (t.contains("Symmetric")) {
            s = s.withSymmetric(t.getBoolean("Symmetric"));
         }

         if (t.contains("Thickness") && Double.isFinite(t.getDouble("Thickness"))) {
            s = s.withVisualThickness(Math.max(0.0625, Math.min(64.0, t.getDouble("Thickness"))));
         }
      }

      if (Double.isFinite(t.getDouble("Pitch")) && Double.isFinite(t.getDouble("Roll"))) {
         s = s.withInstallation(t.getDouble("Pitch"), t.getDouble("Roll"));
      }

      if (Double.isFinite(t.getDouble("Yaw"))) {
         s = s.withYawReadout(t.getDouble("Yaw"));
      }

      return s;
   }

   public synchronized CompoundTag save() {
      CompoundTag data = new CompoundTag();

      for (Entry<String, CompoundTag> e : this.entries.entrySet()) {
         data.put(e.getKey(), e.getValue().copy());
      }

      CompoundTag selections = new CompoundTag();

      for (Entry<String, TreeSet<Long>> e : this.selectedBlocks.entrySet()) {
         LongArrayTag list = new LongArrayTag(e.getValue().stream().mapToLong(Long::longValue).toArray());
         selections.put(e.getKey(), list);
      }

      CompoundTag tag = new CompoundTag();
      tag.putInt("Format", 8);
      tag.put("Merges",this.merges.save());
      tag.putLong("Revision", this.revision);
      tag.putDouble("HullShapeAssist",this.hullShapeAssist);
      tag.put("Entries", data);
      tag.put("Selections", selections);
      return tag;
   }

   public synchronized void load(CompoundTag tag) {
      this.entries.clear();
      this.merges.load(tag.getCompound("Merges"));
      if(tag.getInt("Format")<8)this.merges.discardOldAutomaticRegions();
      this.selectedBlocks.clear();
      this.compiled.clear();
      this.revision = Math.max(0L, tag.getLong("Revision"));
      this.hullShapeAssist=Double.isFinite(tag.getDouble("HullShapeAssist"))?Math.clamp(Math.rint(tag.getDouble("HullShapeAssist")*10)/10,0,2):1.0;
      CompoundTag data = tag.getInt("Format") >= 2 ? tag.getCompound("Entries") : tag;

      for (String k : new TreeSet<>(data.getAllKeys())) {
         if (this.entries.size() < 1024 && data.contains(k, 10)) {
            CompoundTag value = data.getCompound(k);
            if (value.getLongArray("Positions").length <= 65536) {
               this.entries.put(k, value.copy());
            }
         }
      }

      if (tag.getInt("Format") >= 3) {
         CompoundTag selections = tag.getCompound("Selections");
         int count = 0;

         for (String key : new TreeSet<>(selections.getAllKeys())) {
            if (selections.contains(key, 12) && count < 1024) {
               long[] values = selections.getLongArray(key);
               if (values.length <= 4096) {
                  TreeSet<Long> set = new TreeSet<>();

                  for (long value : values) {
                     set.add(value);
                  }

                  this.selectedBlocks.put(key, set);
                  count++;
               }
            }
         }
      }
   }

   public synchronized WingSettings copy() {
      WingSettings result = new WingSettings();
      result.load(this.save());
      return result;
   }

   /** Publish the worker's immutable wing domains with the exact settings generation that produced them. */
   synchronized void loadFitted(WingSettings fitted) {
      synchronized(fitted) {
         load(fitted.save());
         fitted.compiled.forEach((key,value)->{
            var source=entries.get(key);
            if(java.util.Objects.equals(value.source,source))compiled.put(key,new Compiled(value.wing,source,value.domain));
         });
      }
   }

   private static record Compiled(SailWing wing, CompoundTag source, WingAerodynamics.Domain domain) {
   }

   private static record Match(int index, String key, int common, double score) {
   }

   public static record Missing(UUID id, String name, boolean disabled, int blocks) {
   }
}
