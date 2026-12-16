// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.*;
import aerocore.skin.*;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import org.joml.Vector3d;

/** Revision-driven rigid islands. Only immutable captured geometry is sent to the fit worker. */
public final class RigidIslands {
 public static final int HARD=8000,REGULAR=4000,MIN_CHILD=6,MAX_CHILD=2000,MAX_SKINS=32;
 static final double DEFAULT_CHILD_SPACING=.25;
 static int totalPanels(AeroRegistry.ShipAero ship){if(ship==null)return 0;return ship.assembly==null?ship.panels+ship.wingDisplayPanels:ship.assembly.panels();}
 static int totalBlocks(AeroRegistry.ShipAero ship){if(ship==null)return 0;if(ship.assembly==null)return ship.blockCount;int count=0;for(var id:ship.assembly.members()){var member=AeroRegistry.peek(id);if(member!=null)count+=member.blockCount;}return count;}
 private static final class ChildPlan {
  final HullBlockGeometry source;int budget,cap;double spacing,actualSpacing;Mesh mesh;
  ChildPlan(HullBlockGeometry source){this.source=source;}
  Mesh fit(FitStyle style){if(mesh==null){double[] used={spacing};mesh=SmallBodyBudget.fit(source,budget,cap,style,spacing,used);actualSpacing=used[0];}return mesh;}
 }
 private static final Map<UUID,ShipFitter.Prepared> CAPTURED=new HashMap<>();
 private static final LinkedHashMap<UUID,Request> QUEUE=new LinkedHashMap<>();
 private static ExecutorService worker;
 private static Capture capture;
 private static Future<Result> running;
 private static Request active;
 private static final LinkedHashMap<UUID,WingRequest> WING_QUEUE=new LinkedHashMap<>();
 private static Future<WingVisual> wingRunning;
 private static WingRequest activeWing;
 private record WingRequest(UUID id,long epoch,long revision,List<SailWing> wings,Set<SailWing> buried,WingSettings settings,byte[] hull,int reserved){}
 private record WingVisual(WingRequest request,byte[] combined,byte[] wings,Map<SailWing,byte[]> moving,int panels){}
 static void refreshWings(AeroRegistry.ShipAero ship){if(ship.subLevel==null||ship.controller==null||ship.hullBlob==null)return;int reserved=ship.assembly==null?ship.geometry.count:Math.max(0,ship.assembly.panels()-ship.wingDisplayPanels);WING_QUEUE.put(ship.subLevel.getUniqueId(),new WingRequest(ship.subLevel.getUniqueId(),ship.definitionEpoch,ship.settings().revision(),ship.wings,ship.buriedWings,ship.settings().copy(),ship.hullBlob,reserved));}
 private static WingVisual buildWings(WingRequest request){var staticMesh=new Mesh();var moving=new HashMap<SailWing,byte[]>();int panels=0;for(var w:request.wings)if(w.enabled()&&!request.buried.contains(w)&&!RotorPitchState.usesRotorSkin(w.contraption())){var mesh=WingFitDisplay.mesh(w,request.settings);panels+=mesh.tCount-mesh.qCount;if(w.contraption()==null)staticMesh.append(mesh);else{var blob=SkinCodec.encode(mesh);MeshTransfer.prepare(blob);moving.put(w,blob);}}
  if(request.reserved+panels>HARD)throw new IllegalArgumentException("翼面更新后整体超过8000面");var combined=SkinCodec.decode(request.hull);combined.append(staticMesh);byte[] wings=SkinCodec.encode(staticMesh);MeshTransfer.prepare(wings);return new WingVisual(request,SkinCodec.encode(combined),wings,Map.copyOf(moving),panels);
 }
 private static void publishWings(WingVisual result){var r=result.request;var ship=AeroRegistry.peek(r.id);if(ship==null)return;synchronized(ship){if(ship.definitionEpoch!=r.epoch||ship.settings().revision()!=r.revision||ship.hullBlob!=r.hull)return;var oldAssembly=ship.assembly;if(oldAssembly!=null){int total=oldAssembly.panels()-ship.wingDisplayPanels+result.panels;if(total>HARD){ship.wingStatus="翼显示保持旧网格：整体预算超过8000";return;}var next=new Assembly(oldAssembly.root(),oldAssembly.revision(),oldAssembly.islands(),oldAssembly.members(),total,oldAssembly.skins());for(var id:next.members()){var member=AeroRegistry.peek(id);if(member!=null)member.assembly=next;}}ship.skinBlob=result.combined;ship.wingBlob=result.wings;ship.wingDisplayPanels=result.panels;AeroOverlaySync.publishWingMeshes(result.moving);AeroOverlaySync.invalidateWingMeshes();}}

 private static long enabledSerial,lastRevision=-1;
 private static ExecutorService worker(){if(worker==null||worker.isShutdown())worker=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"aero-island-fit");t.setDaemon(true);t.setPriority(3);return t;});return worker;}
 public record Assembly(UUID root,long revision,Map<UUID,UUID> islands,List<UUID> members,int panels,int skins){
  public boolean sameIsland(AeroRegistry.ShipAero a,AeroRegistry.ShipAero b){if(a.subLevel==null||b.subLevel==null)return false;UUID x=islands.get(a.subLevel.getUniqueId()),y=islands.get(b.subLevel.getUniqueId());return x!=null&&x.equals(y);}
 }
 private record Request(AeroControllerBlockEntity controller,ServerSubLevel root,long epoch,long revision,SailMode mode,FitStyle style,WingProfile profile,net.minecraft.core.Direction forward,int up,int budget,int previous,boolean integratedFlaps,boolean nativeRotorSkins,Set<UUID> targets){}
 private record Captured(ShipFitter.Prepared prepared,Pose3d world,UUID island){}
 private static final class Capture {
  final Request request;final List<ServerSubLevel> bodies;final Map<UUID,UUID> islands;final ArrayList<Captured> data=new ArrayList<>();final Map<UUID,Pose3d> islandFrames=new HashMap<>();final Map<UUID,ServerSubLevel> lookup=new HashMap<>();final Pose3d reference;final Map<UUID,Mesh> frozen=new HashMap<>();final Map<UUID,List<MovingHull>> frozenMoving=new HashMap<>();final Map<UUID,Integer> frozenPanels=new HashMap<>();final Map<UUID,Long> epochs=new HashMap<>();final int publishedPanels;int index;int maxSkins;double childSpacing;
  Capture(Request r){request=r;maxSkins=r.controller.maxIndependentSkins();childSpacing=r.controller.childSpacing();var oldRoot=AeroRegistry.peek(r.root.getUniqueId());publishedPanels=oldRoot==null||oldRoot.assembly==null?0:oldRoot.assembly.panels();reference=new Pose3d(r.root.logicalPose());var graph=BodyConstraints.graph(r.root.getLevel());UUID root=r.root.getUniqueId(),component=graph.connected().getOrDefault(root,root);var sorted=new TreeMap<UUID,ServerSubLevel>();sorted.put(root,r.root);
   for(var e:graph.bodies().entrySet())if(graph.connected().getOrDefault(e.getKey(),e.getKey()).equals(component))sorted.put(e.getKey(),e.getValue());
   if(sorted.size()>512)throw new IllegalArgumentException("约束结构超过512刚体");bodies=new ArrayList<>();bodies.add(r.root);for(var s:sorted.values())if(s!=r.root)bodies.add(s);
   var leaders=new HashMap<UUID,UUID>();for(var id:sorted.keySet()){UUID f=graph.fixed().getOrDefault(id,id);UUID old=leaders.get(f);if(old==null||id.equals(root))leaders.put(f,id);}
   var map=new HashMap<UUID,UUID>();for(var id:sorted.keySet())map.put(id,leaders.get(graph.fixed().getOrDefault(id,id)));islands=Map.copyOf(map);for(var body:bodies){lookup.put(body.getUniqueId(),body);var state=AeroRegistry.peek(body.getUniqueId());epochs.put(body.getUniqueId(),state==null?-1:state.definitionEpoch);if(r.targets!=null){var old=state;if(old==null||!CAPTURED.containsKey(body.getUniqueId()))throw new IllegalArgumentException("子体局部拟合缺少冻结代际");if(old.fittedHull!=null)frozen.put(body.getUniqueId(),old.fittedHull.mesh());frozenMoving.put(body.getUniqueId(),old.movingHulls);frozenPanels.put(body.getUniqueId(),old.panels+old.wingDisplayPanels);}}
  }
  void next(){var s=bodies.get(index++);if(s.isRemoved())throw new IllegalArgumentException("拟合时物理体已移除");var r=request;var settings=s==r.root?r.controller.wingSettings():r.controller.childWings(s.getUniqueId());
   var p=r.targets!=null&&!r.targets.contains(s.getUniqueId())?CAPTURED.get(s.getUniqueId()):ShipFitter.prepare(s,r.mode,r.profile,r.forward,settings,r.up,ShipFitter.readBlocks(s),r.integratedFlaps,r.nativeRotorSkins);UUID island=islands.get(s.getUniqueId());var leader=lookup.get(island);
   // Capture fixed members against the leader in the same tick, not against world poses sampled many ticks apart.
   var frame=islandFrames.computeIfAbsent(island,k->BodyInteraction.compose(reference,BodyInteraction.relative(r.root.logicalPose(),leader.logicalPose())));
   var pose=BodyInteraction.compose(frame,BodyInteraction.relative(leader.logicalPose(),s.logicalPose()));data.add(new Captured(p,pose,island));
  }
 }
 private record Published(ShipFitter.Prepared prepared,ShipFitter.Fitted fitted,SkinSdf sdf,Mesh extent,IslandGeometry.Coefficients baked,Set<SailWing> buriedWings,Map<SailWing,byte[]> movingWings,int wingPanels){}
 private record Result(Request request,Assembly assembly,List<Published> ships,Map<UUID,Long> epochs){}
 public static void request(AeroControllerBlockEntity controller,ServerSubLevel root){request(controller,root,true);}
 static void request(AeroControllerBlockEntity controller,ServerSubLevel root,boolean activation){request(controller,root,activation,null);}
 private static void request(AeroControllerBlockEntity controller,ServerSubLevel root,boolean activation,Set<UUID> targets){
  var ship=AeroRegistry.of(root.getUniqueId());if(ship.managedBy!=null&&ship.controller==controller){var owner=AeroRegistry.peek(ship.managedBy);if(owner!=null){controller=owner.controller;root=owner.subLevel;ship=owner;}}
  if(ship.controller==null||!ship.logic.aeroEnabled())ship.controller=controller;ship.subLevel=root;
  if(activation||ship.enabledAt==0)ship.enabledAt=++enabledSerial;
  var queued=QUEUE.get(root.getUniqueId());
  var prior=queued!=null?queued:capture!=null&&capture.request.root==root?capture.request:active!=null&&active.root==root&&running!=null?active:null;
  if(ship.fitRequested&&(prior==null||prior.targets==null))targets=null;
  if(targets!=null&&prior!=null&&prior.targets!=null){var union=new HashSet<>(targets);union.addAll(prior.targets);targets=Set.copyOf(union);}
  ship.fitEpoch++;ship.fitRequested=true;if(targets==null)ship.rebuildPending=true;if(ship.assembly!=null)for(var id:ship.assembly.members()){var member=AeroRegistry.peek(id);if(member!=null&&(targets==null||targets.contains(id)))member.rebuildPending=true;}
  QUEUE.put(root.getUniqueId(),new Request(controller,root,ship.fitEpoch,BodyConstraints.componentRevision(root),controller.sailMode(),controller.fitStyle(),controller.wingProfile(),controller.forward(),controller.axisUp(),Math.max(previousPanels(ship),Math.max(200,(Integer)AeroConfig.INSTANCE.panelBudget.get())),previousPanels(ship),controller.integratedFlaps(),!controller.passiveNativePropellers(),targets));
 }
 private static int previousPanels(AeroRegistry.ShipAero ship){if(ship.fittedHull!=null){var m=ship.fittedHull.mesh();return m.tCount-m.qCount;}return ship.geometry==null?0:ship.geometry.count;}
 public static void release(UUID root){QUEUE.remove(root);var s=AeroRegistry.peek(root);if(s!=null){s.fitEpoch++;s.fitRequested=false;}if(capture!=null&&capture.request.root.getUniqueId().equals(root))capture=null;}
 public static void clear(){QUEUE.clear();CAPTURED.clear();WING_QUEUE.clear();if(wingRunning!=null)wingRunning.cancel(true);wingRunning=null;activeWing=null;capture=null;active=null;if(running!=null)running.cancel(true);running=null;if(worker!=null)worker.shutdownNow();worker=null;BodyInteraction.clear();BodyConstraints.clear();lastRevision=-1;}
 public static void tick(MinecraftServer server,int tick){
  if(wingRunning!=null&&wingRunning.isDone()){try{publishWings(wingRunning.get());}catch(Exception e){var ship=activeWing==null?null:AeroRegistry.peek(activeWing.id);if(ship!=null)ship.wingStatus="翼显示保持旧网格："+e.getMessage();Aerodynamics.LOGGER.warn("wing visual update failed",e);}wingRunning=null;activeWing=null;}

  if(running!=null&&running.isDone()){try{publish(running.get());}catch(Exception e){fail(active,e);}running=null;active=null;}
  if(tick%40==0)BodyConstraints.prune();
  topology();
  BodyInteraction.enclosureTick(tick);
  long revision=BodyConstraints.revision();if(lastRevision!=revision){long after=lastRevision;lastRevision=revision;
   for(var s:List.copyOf(AeroRegistry.all()))if(s.managedBy==null&&s.subLevel!=null&&s.controller!=null&&s.logic.aeroEnabled()){
    UUID root=s.subLevel.getUniqueId();var owner=BodyConstraints.activeOwner(s.subLevel);if(owner!=null&&!owner.equals(root))continue;
    var members=s.assembly==null?List.of(root):s.assembly.members();
    if(BodyConstraints.topologySince(after,members)){request(s.controller,s.subLevel,false);continue;}
    var changed=BodyConstraints.lockedChildrenSince(after,root,members);if(changed.isEmpty())continue;
    var targets=new HashSet<UUID>();for(var child:changed){UUID island=s.assembly==null?child:s.assembly.islands().get(child);for(var id:members)if(s.assembly!=null&&Objects.equals(s.assembly.islands().get(id),island))targets.add(id);}
    targets.remove(root);if(targets.isEmpty())continue;
    boolean ready=s.assembly!=null&&members.stream().allMatch(CAPTURED::containsKey);
    request(s.controller,s.subLevel,false,ready?Set.copyOf(targets):null);
   }
  }
  if(running!=null||wingRunning!=null)return;
  if(capture==null&&QUEUE.isEmpty()&&!WING_QUEUE.isEmpty()){var it=WING_QUEUE.entrySet().iterator();activeWing=it.next().getValue();it.remove();var r=activeWing;wingRunning=worker().submit(()->buildWings(r));return;}
  Request attempting=null;try{
   if(capture==null&&!QUEUE.isEmpty()){var it=QUEUE.entrySet().iterator();var r=it.next().getValue();attempting=r;it.remove();if(valid(r))capture=new Capture(r);}
   if(capture!=null){if(!valid(capture.request)){capture=null;return;}capture.next();if(capture.index==capture.bodies.size()){var c=capture;capture=null;active=c.request;running=worker().submit(()->build(c));}}
  }catch(Exception e){var r=capture==null?(attempting==null?active:attempting):capture.request;capture=null;fail(r,e);}
 }
 private static boolean valid(Request r){
  var s=AeroRegistry.peek(r.root.getUniqueId());if(s==null||s.fitEpoch!=r.epoch)return false;
  if(r.controller.isRemoved()||r.root.isRemoved()){clearPending(s);return false;}
  if(r.revision!=BodyConstraints.componentRevision(r.root)){request(r.controller,r.root,false,r.targets);return false;}
  var graph=BodyConstraints.graph(r.root.getLevel());UUID component=graph.connected().getOrDefault(r.root.getUniqueId(),r.root.getUniqueId());
  for(var other:AeroRegistry.all())if(other!=s&&other.fitRequested&&other.subLevel!=null&&other.subLevel.getLevel()==r.root.getLevel()&&other.enabledAt>s.enabledAt){UUID id=other.subLevel.getUniqueId();if(graph.connected().getOrDefault(id,id).equals(component)){clearPending(s);return false;}}
  return true;
 }
 private static void topology(){for(var s:List.copyOf(AeroRegistry.all()))if(s.subLevel!=null&&s.logic.aeroEnabled()&&!s.fitRequested){
  if(assemblyChanged(s)){
   var root=s.managedBy==null?s:AeroRegistry.peek(s.managedBy);
   if(root!=null&&!root.fitRequested)topologyChanged(s);
  }
 }}
 static void topologyChanged(AeroRegistry.ShipAero ship) {
  retireTopology(ship);
  if(ship.assembly!=null)for(var id:ship.assembly.members()){
   var member=AeroRegistry.peek(id);if(member!=null)retireTopology(member);
  }
  AeroEvents.scheduleRebuild(ship);
 }
 private static void retireTopology(AeroRegistry.ShipAero ship){
  if(ship.topologyDirty)return;
  ship.topologyDirty=true;
  if(ship.subLevel!=null)AeroOverlaySync.retireTopology(ship.subLevel);
 }
 static boolean assemblyChanged(AeroRegistry.ShipAero s){
  var current=ShipFitter.contraptions(s.subLevel);
  var captured=Collections.newSetFromMap(new IdentityHashMap<dev.ryanhcode.sable.api.sublevel.KinematicContraption,Boolean>());
  boolean changed=false;
  for(var h:s.movingHulls)if(!(h.contraption instanceof FlapCompatibility.SurfaceMotion))captured.add(h.contraption);
  if(s.allContraptions!=null){captured.clear();captured.addAll(s.allContraptions);}
  if(!capturedTopologyCurrent(captured,current))changed=true;
  for(var w:s.wings){var c=FlapCompatibility.parent(w.contraption());if(w.contraption()!=null&&(!w.contraption().sable$isValid()||c!=null&&!current.contains(c))){changed=true;break;}}
  return changed;
 }
 private static HullBlockGeometry combine(List<Captured> members,Captured leader){var out=new HullBlockGeometry();for(var c:members)copySource(out,c.prepared.source(),c.prepared.origin(),BodyInteraction.relative(leader.world,c.world));return out;}
 static void copySource(HullBlockGeometry out,HullBlockGeometry source,BlockPos origin,Pose3d pose){
  out.contributions(source.contributingBlocks());for(var b:source.boxes)copySolid(out,HullSolid.box(b),origin,pose);for(var s:source.solids)copySolid(out,s,origin,pose);
 }
 private static void copySolid(HullBlockGeometry out,HullSolid s,BlockPos origin,Pose3d pose){var solid=s.transform(q->{var v=new Vector3d(q.x()+origin.getX(),q.y()+origin.getY(),q.z()+origin.getZ());pose.transformPosition(v);return new HullSolid.Point(v.x,v.y,v.z);});
  if(solid.isAxisAlignedBox())out.boxes.add(solid.bounds());else out.solids.add(solid);
 }
 private static Mesh extent(HullBlockGeometry source){var mesh=new Mesh();int count=source.boxes.size()+source.solids.size();if(count==0)return mesh;int n=Math.min(64,count*8);for(int i=0;i<n;i++){int part=(int)((long)i*count/n),corner=i&7;var b=part<source.boxes.size()?source.boxes.get(part):source.solids.get(part-source.boxes.size()).bounds();mesh.addVertex((corner&1)==0?b.minX():b.maxX(),(corner&2)==0?b.minY():b.maxY(),(corner&4)==0?b.minZ():b.maxZ());}return mesh;}
 private static Result build(Capture c){
  MeshTransfer.prepare(BodyInteraction.EMPTY);
  var r=c.request;UUID root=r.root.getUniqueId();var groups=new LinkedHashMap<UUID,List<Captured>>();for(var a:c.data)groups.computeIfAbsent(a.island,k->new ArrayList<>()).add(a);
  var leaders=new LinkedHashMap<UUID,Captured>();var sources=new HashMap<UUID,HullBlockGeometry>();for(var e:groups.entrySet()){Captured leader=null;for(var a:e.getValue())if(a.prepared.sub().getUniqueId().equals(e.getKey()))leader=a;if(leader==null)throw new IllegalStateException("刚体岛缺少代表");leaders.put(e.getKey(),leader);sources.put(e.getKey(),combine(e.getValue(),leader));}
  // Contacting independent pieces are temporary flood-fill blockers, never permanent host geometry.
  for(var e:leaders.entrySet()){
   var host=sources.get(e.getKey());var frame=e.getValue();double[] bounds=sourceBounds(host);
   for(var other:leaders.entrySet())if(!other.getKey().equals(e.getKey())){var temp=new HullBlockGeometry();copySource(temp,sources.get(other.getKey()),BlockPos.ZERO,BodyInteraction.relative(frame.world,other.getValue().world));addTemporary(host,temp,bounds);}
   for(var a:c.data)for(var moving:a.prepared.moving()){var temp=new HullBlockGeometry();var pose=BodyInteraction.compose(BodyInteraction.relative(frame.world,a.world),moving.pose());copySource(temp,moving.source(),BlockPos.ZERO,pose);addTemporary(host,temp,bounds);}
  }
  // Reserve child quotas before extraction; never simplify an already fitted main hull to pay for children.
  int skinLimit=c.maxSkins>0?c.maxSkins:MAX_SKINS;double childSpacing=c.childSpacing>0?c.childSpacing:DEFAULT_CHILD_SPACING;int reserveCount=Math.min(skinLimit,groups.size()-1);for(var a:c.data)reserveCount=Math.min(skinLimit,reserveCount+a.prepared.moving().size());
  int mainBudget=Math.min(r.budget,HARD-reserveCount*MIN_CHILD);if(mainBudget<r.previous)throw new IllegalArgumentException("保留原主皮"+r.previous+"面后不足以预留子皮预算；继续使用旧蒙皮");
  if(mainBudget>HARD)throw new IllegalArgumentException("主蒙皮预算超过8000");var meshes=new LinkedHashMap<UUID,Mesh>();double[] used={.25};Mesh main=r.targets==null?sources.get(root).fit(mainBudget,r.style,used):c.frozen.get(root);meshes.put(root,main);var mainSdf=new SkinSdf(main);
  int children=0;var visible=new HashSet<UUID>();for(var e:leaders.entrySet())if(!e.getKey().equals(root)){
   var leader=e.getValue();var source=sources.get(e.getKey());var rel=BodyInteraction.relative(leaders.get(root).world,leader.world);
   var shape=extent(source);for(var member:groups.get(e.getKey()))for(var wing:member.prepared.wings())if(wing.enabled()&&wing.contraption()==null)shape.append(MovingHull.transformed(WingFitDisplay.mesh(wing,member.prepared.settings()),BodyInteraction.relative(leader.world,member.world)));
   if(shape.vCount>0&&!IslandGeometry.contained(mainSdf,shape,rel,64)){visible.add(e.getKey());children++;}
  }
  var activeMoving=new IdentityHashMap<MovingHull.Input,Boolean>();for(var a:c.data)for(var input:a.prepared.moving()){
   var pose=BodyInteraction.compose(BodyInteraction.relative(leaders.get(root).world,a.world),input.pose());
   var shape=extent(input.source());for(var wing:a.prepared.wings())if(wing.enabled()&&wing.contraption()==input.contraption()&&!RotorPitchState.usesRotorSkin(wing.contraption()))shape.append(WingFitDisplay.mesh(wing,a.prepared.settings()));
   boolean exposed=shape.vCount>0&&!IslandGeometry.contained(mainSdf,shape,pose,64);activeMoving.put(input,exposed);if(exposed)children++;
  }
  if(children>skinLimit)throw new IllegalArgumentException("需建独立蒙皮"+children+"超过控制器设置"+skinLimit+"（蒙皮拟合页）");
  int wingPanels=0;var buried=new IdentityHashMap<Captured,Set<SailWing>>();var wingMeshes=new IdentityHashMap<Captured,Mesh>();for(var a:c.data){var hidden=new HashSet<SailWing>();buried.put(a,hidden);var m=new Mesh();for(var w:a.prepared.wings())if(w.enabled()&&!RotorPitchState.usesRotorSkin(w.contraption())){var wing=WingFitDisplay.mesh(w,a.prepared.settings());var pose=BodyInteraction.relative(leaders.get(root).world,a.world);if(w.contraption()!=null){dev.ryanhcode.sable.companion.math.Pose3d local=w.contraption() instanceof FlapCompatibility.SurfaceMotion flap?flap.capturedPose():new Pose3d();for(var input:a.prepared.moving())if(input.contraption()==w.contraption()){local=input.pose();break;}pose=BodyInteraction.compose(pose,local);}if(IslandGeometry.contained(mainSdf,wing,pose,64)){hidden.add(w);continue;}wingPanels+=wing.tCount-wing.qCount;if(w.contraption()==null)m.append(wing);}wingMeshes.put(a,m);}
  int mainCount=main.tCount-main.qCount,retainedChild=0,newChildren=0;
  var plans=new IdentityHashMap<HullBlockGeometry,ChildPlan>();
  for(var e:leaders.entrySet())if(!e.getKey().equals(root)&&visible.contains(e.getKey())){
   var source=sources.get(e.getKey());
   if(r.targets!=null&&!r.targets.contains(e.getKey())){var mesh=c.frozen.get(e.getKey());if(mesh!=null)retainedChild+=mesh.tCount-mesh.qCount;}
   else if(!source.boxes.isEmpty()||!source.solids.isEmpty()){plans.put(source,new ChildPlan(source));newChildren++;}
  }
  for(var a:c.data)for(var input:a.prepared.moving())if(Boolean.TRUE.equals(activeMoving.get(input))){
   Mesh oldMesh=null;
   if(r.targets!=null&&!r.targets.contains(a.prepared.sub().getUniqueId()))for(var old:c.frozenMoving.get(a.prepared.sub().getUniqueId()))if(old.contraption==input.contraption()){oldMesh=old.mesh;break;}
   if(oldMesh!=null)retainedChild+=oldMesh.tCount-oldMesh.qCount;
   else if(!input.source().boxes.isEmpty()||!input.source().solids.isEmpty()){plans.put(input.source(),new ChildPlan(input.source()));newChildren++;}
  }
  int fixedCount=mainCount+wingPanels+retainedChild,remaining=HARD-fixedCount;
  if(remaining<MIN_CHILD*newChildren)throw new IllegalArgumentException("主皮/翼/保留子皮"+fixedCount+"+子皮最低配额"+(MIN_CHILD*newChildren)+"超过8000");
  int target=Math.min(HARD,Math.max(REGULAR,fixedCount+MIN_CHILD*newChildren));
  int childBudget=newChildren==0?MIN_CHILD:Math.clamp((target-fixedCount)/newChildren,MIN_CHILD,MAX_CHILD);
  int childCap=newChildren==0?MIN_CHILD:Math.min(SmallBodyBudget.ceiling(childBudget),remaining/newChildren);
  for(var plan:plans.values()){plan.budget=childBudget;plan.cap=childCap;plan.spacing=childSpacing;}
  for(var e:leaders.entrySet())if(!e.getKey().equals(root))meshes.put(e.getKey(),r.targets!=null&&!r.targets.contains(e.getKey())?c.frozen.get(e.getKey()):plans.containsKey(sources.get(e.getKey()))?plans.get(sources.get(e.getKey())).fit(r.style):new Mesh());
  var motions=new IdentityHashMap<Captured,List<MovingHull>>();var parts=new ArrayList<IslandGeometry.Part>();var motionParts=new IdentityHashMap<MovingHull,IslandGeometry.Part>();
  // Dynamic covers win coincident faces; their local mesh stays independent forever.
  for(var a:c.data){var list=new ArrayList<MovingHull>();for(var input:a.prepared.moving()){
   Mesh mesh=null;
   if(r.targets!=null&&!r.targets.contains(a.prepared.sub().getUniqueId()))for(var old:c.frozenMoving.get(a.prepared.sub().getUniqueId()))if(old.contraption==input.contraption()){mesh=old.mesh;break;}
   if(mesh==null)mesh=plans.containsKey(input.source())?plans.get(input.source()).fit(r.style):new Mesh();var h=new MovingHull(input.contraption(),input.blocks(),mesh,input.pose());list.add(h);var pose=BodyInteraction.compose(BodyInteraction.relative(leaders.get(root).world,a.world),input.pose());var part=new IslandGeometry.Part(h.id,mesh,pose);parts.add(part);motionParts.put(h,part);
  }motions.put(a,list);}
  var hullParts=new HashMap<UUID,IslandGeometry.Part>();for(var e:meshes.entrySet()){var part=new IslandGeometry.Part(e.getKey(),e.getValue(),BodyInteraction.relative(leaders.get(root).world,leaders.get(e.getKey()).world));parts.add(part);hullParts.put(e.getKey(),part);}
  IslandGeometry.bake(parts);int total=wingPanels;for(var part:parts)total+=part.geometry.count;if(total==0){boolean nativeSail=false;if(r.mode==SailMode.COMPATIBLE||!r.integratedFlaps)for(var a:c.data)for(var state:a.prepared.blocks().values())if(r.mode==SailMode.COMPATIBLE&&SailCompatibility.isProvider(state)||!r.integratedFlaps&&FlapCompatibility.nativeIntegrated(state)){nativeSail=true;break;}if(!nativeSail&&c.data.stream().noneMatch(a->a.prepared.wings().stream().anyMatch(w->RotorPitchState.usesRotorSkin(w.contraption()))))throw new IllegalArgumentException("实际面数0/8000：未找到可用的气动表面");}if(total>HARD)throw new IllegalArgumentException("整体面数"+total+"超过8000");
  var assignments=new HashMap<UUID,Assignment>();
  if(r.targets!=null){int retained=0,previous=0;for(var id:r.targets)previous+=c.frozenPanels.getOrDefault(id,0);
   // Partial generation replaces only affected members; budgets include the unchanged published members.
   retained=c.publishedPanels-previous;int replacement=0;
   for(var a:c.data)if(r.targets.contains(a.prepared.sub().getUniqueId())){var assigned=assignedPanels(c,a,leaders,groups,hullParts,sources);assignments.put(a.prepared.sub().getUniqueId(),assigned);replacement+=assigned.geometry.count;for(var h:motions.get(a))replacement+=motionParts.get(h).geometry.count;for(var w:a.prepared.wings())if(w.enabled()&&!buried.get(a).contains(w)&&!RotorPitchState.usesRotorSkin(w.contraption())){var wm=WingFitDisplay.mesh(w,a.prepared.settings());replacement+=wm.tCount-wm.qCount;}}
   total=retained+replacement;if(total>HARD)throw new IllegalArgumentException("子体重拟合超过整体8000面，保留旧蒙皮");
  }
  var published=new ArrayList<Published>();for(var a:c.data){UUID id=a.prepared.sub().getUniqueId();if(r.targets!=null&&!r.targets.contains(id))continue;var part=hullParts.get(id);var hull=part==null?new Mesh():part.mesh;var assigned=assignments.computeIfAbsent(id,key->assignedPanels(c,a,leaders,groups,hullParts,sources));var geometry=assigned.geometry;var featureSource=new HullBlockGeometry();copySource(featureSource,sources.get(a.island),BlockPos.ZERO,BodyInteraction.relative(a.world,leaders.get(a.island).world));aerocore.skin.SourceFeatures.bake(geometry,featureSource.boxes,featureSource.solids,0,0,0);var motion=new ArrayList<MovingHull>();
   for(var wing:a.prepared.wings())if(wing.enabled()&&!buried.get(a).contains(wing))a.prepared.settings().domain(wing);
   for(var h:motions.get(a)){var mp=motionParts.get(h);var fitted=new MovingHull(h.contraption,h.blocks,mp.mesh,h.fittedPose);mp.coefficients.apply(fitted.local);for(var input:a.prepared.moving())if(input.contraption()==h.contraption){aerocore.skin.SourceFeatures.bake(fitted.local,input.source().boxes,input.source().solids,0,0,0);break;}var bounds=new Mesh();bounds.append(h.mesh);for(var w:a.prepared.wings())if(w.enabled()&&w.contraption()==h.contraption&&!RotorPitchState.usesRotorSkin(w.contraption()))bounds.append(WingFitDisplay.mesh(w,a.prepared.settings()));fitted.containmentMesh=bounds;var relativePose=BodyInteraction.compose(BodyInteraction.relative(leaders.get(root).world,a.world),h.fittedPose);fitted.occluded(IslandGeometry.contained(mainSdf,bounds,relativePose,64));motion.add(fitted);}
   int frames=motion.size();for(var w:a.prepared.wings())if(w.enabled()&&w.contraption()!=null&&!RotorPitchState.usesRotorSkin(w.contraption()))frames++;if(frames>128)throw new IllegalArgumentException("动态显示帧超过128硬上限");
   var wings=wingMeshes.get(a);var display=new Mesh();display.append(hull);display.append(wings);int count=geometry.count;for(var h:motion)count+=h.local.count;
   var source=sources.getOrDefault(id,a.prepared.source());var f=new ShipFitter.Fitted(geometry,SkinCodec.encode(display),count,plans.containsKey(source)?plans.get(source).actualSpacing:used[0],a.prepared.blocks().size(),a.prepared.blocks(),a.prepared.wings(),SkinCodec.encode(hull),SkinCodec.encode(wings),"自动刚体岛 · 整体 "+total+"/8000 · 子皮 "+children+"/"+skinLimit+" · 分辨率 "+String.format(java.util.Locale.ROOT,"%.2f",childSpacing)+"格 · 子皮配额"+childBudget+"（容许"+childCap+"）",List.copyOf(motion),source,BlockPos.ZERO);
   MeshTransfer.prepare(f.hullBlob());MeshTransfer.prepare(f.wingBlob());for(var h:motion)MeshTransfer.prepare(h.blob);var movingWings=new HashMap<SailWing,byte[]>();int localWingPanels=wings.tCount-wings.qCount;for(var w:f.wings())if(w.enabled()&&!buried.get(a).contains(w)&&w.contraption()!=null&&!RotorPitchState.usesRotorSkin(w.contraption())){byte[] blob=AeroOverlaySync.prepareWing(w,a.prepared.settings());movingWings.put(w,blob);var mesh=SkinCodec.decode(blob);localWingPanels+=mesh.tCount-mesh.qCount;}
   var extent=new Mesh();extent.append(meshes.getOrDefault(id,new Mesh()));extent.append(wings);
   published.add(new Published(a.prepared,f,new SkinSdf(meshes.getOrDefault(id,new Mesh())),extent,assigned.coefficients,Set.copyOf(buried.get(a)),Map.copyOf(movingWings),localWingPanels));
  }
  return new Result(r,new Assembly(root,r.revision,c.islands,List.copyOf(c.islands.keySet()),total,children),List.copyOf(published),c.epochs==null?Map.of():Map.copyOf(c.epochs));
 }

 static double[] sourceBounds(HullBlockGeometry source){double[] b={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};for(var box:source.boxes)include(b,box);for(var solid:source.solids)include(b,solid.bounds());return b;}
 private static void include(double[] b,BlockVolume.Box v){b[0]=Math.min(b[0],v.minX());b[1]=Math.min(b[1],v.minY());b[2]=Math.min(b[2],v.minZ());b[3]=Math.max(b[3],v.maxX());b[4]=Math.max(b[4],v.maxY());b[5]=Math.max(b[5],v.maxZ());}
 private static void addTemporary(HullBlockGeometry host,HullBlockGeometry temp,double[] bounds){if(!IslandGeometry.overlap(bounds,sourceBounds(temp),.05))return;host.temporaryBoxes.addAll(temp.boxes);host.temporarySolids.addAll(temp.solids);}
 private record Assignment(AeroCore.Geometry geometry,IslandGeometry.Coefficients coefficients){}
 /** Shared skin is partitioned to native member handles; its total pressure area is counted once. */
 private static Assignment assignedPanels(Capture capture,Captured member,Map<UUID,Captured> leaders,Map<UUID,List<Captured>> groups,Map<UUID,IslandGeometry.Part> parts,Map<UUID,HullBlockGeometry> sources){
  var part=parts.get(member.island);var leader=leaders.get(member.island);var g=part.geometry;var list=groups.get(member.island);int n=g.count;
  if(list.size()==1)return new Assignment(g,part.coefficients);
  var fields=new ArrayList<HullBlockGeometry>();for(var other:list){var source=new HullBlockGeometry();copySource(source,other.prepared.source(),other.prepared.origin(),BodyInteraction.relative(leader.world,other.world));fields.add(source);}
  double[] selected=new double[n];int owner=list.indexOf(member);var owners=new int[n];
  for(int i=0;i<n;i++){double x=g.originX+g.cx[i],y=g.originY+g.cy[i],z=g.originZ+g.cz[i],best=Double.POSITIVE_INFINITY;int chosen=0;
   for(int j=0;j<fields.size();j++){var field=fields.get(j);double d=sourceDistance(field,x,y,z);if(d<best){best=d;chosen=j;}}
   owners[i]=chosen;if(chosen==owner)selected[i]=1;
  }
  var subset=IslandGeometry.select(part.mesh,selected);var local=MovingHull.transformed(subset,BodyInteraction.relative(member.world,leader.world));var result=ShipFitter.toGeometry(local);result.sRef=g.sRef;result.span=g.span;result.chord=g.chord;int k=0;double[] exposure=new double[result.count],drag=new double[result.count],suction=new double[result.count],leak=new double[result.count];
  for(int i=0;i<n;i++)if(owners[i]==owner){exposure[k]=part.coefficients.exposure()[i];drag[k]=part.coefficients.drag()[i];suction[k]=part.coefficients.suction()[i];leak[k]=part.coefficients.leak()[i];k++;}
  var coefficients=new IslandGeometry.Coefficients(exposure,drag,suction,leak);coefficients.apply(result);return new Assignment(result,coefficients);
 }
 private static double sourceDistance(HullBlockGeometry source,double x,double y,double z){double best=Double.POSITIVE_INFINITY;for(var b:source.boxes)best=Math.min(best,boxDistance(b,x,y,z));for(var solid:source.solids){if(solid.contains(new HullSolid.Point(x,y,z)))return 0;best=Math.min(best,boxDistance(solid.bounds(),x,y,z));}return best;}
 private static double boxDistance(BlockVolume.Box b,double x,double y,double z){double dx=Math.max(0,Math.max(b.minX()-x,x-b.maxX())),dy=Math.max(0,Math.max(b.minY()-y,y-b.maxY())),dz=Math.max(0,Math.max(b.minZ()-z,z-b.maxZ()));return dx*dx+dy*dy+dz*dz;}
 private static void publish(Result result){var r=result.request;if(!valid(r))return;
  for(var pub:result.ships){
   var prepared=pub.prepared;
   if(!capturedTopologyCurrent(prepared.allContraptions(),ShipFitter.contraptions(prepared.sub()))){
    topologyChanged(AeroRegistry.of(r.root.getUniqueId()));return;
   }
  }
  if(r.targets!=null)for(var e:result.epochs.entrySet()){var state=AeroRegistry.peek(e.getKey());if(state==null||state.definitionEpoch!=e.getValue()){request(r.controller,r.root,false,r.targets);return;}}
  UUID root=r.root.getUniqueId();
  // Commit a complete generation on the server thread. Physics is held across all participants.
  publishLocked(result,0,new ArrayList<>(AeroRegistry.all()));
 }
 private static void publishLocked(Result result,int index,List<AeroRegistry.ShipAero> locks){if(index<locks.size()){synchronized(locks.get(index)){publishLocked(result,index+1,locks);}return;}
  var r=result.request;UUID root=r.root.getUniqueId();var keep=new HashSet<UUID>();for(var pub:result.ships){var p=pub.prepared;var f=pub.fitted;UUID id=p.sub().getUniqueId();keep.add(id);CAPTURED.put(id,p);var s=AeroRegistry.of(id);
   if(!id.equals(root)&&s.managedBy==null&&s.controller!=null&&s.controller!=r.controller&&s.logic.aeroEnabled()){s.controller.logic().deactivate();s.controller.setChanged();}
   s.subLevel=p.sub();s.controller=r.controller;s.managedBy=id.equals(root)?null:root;s.logic=id.equals(root)?r.controller.logic():new aerocore.ctrl.ControllerLogic();s.localWingSettings=id.equals(root)?null:r.controller.childWings(id);s.settings().loadFitted(p.settings());
   s.geometry=f.geometry();s.unoccludedGeometry=f.geometry();s.hullBlob=f.hullBlob();s.skinBlob=f.blob();s.wingBlob=f.wingBlob();s.wingDisplayPanels=pub.wingPanels;AeroOverlaySync.publishWingMeshes(pub.movingWings);s.unoccludedHull=f.hullBlob();s.unoccludedWing=f.wingBlob();s.fittedHull=pub.sdf;s.containmentMesh=pub.extent;s.baked=pub.baked;
   s.enclosedProviders=p.enclosedProviders();
   var enclosedMoving=new IdentityHashMap<dev.ryanhcode.sable.api.sublevel.KinematicContraption,Set<Long>>();
   for(var input:p.moving())if(!input.enclosedProviders().isEmpty())enclosedMoving.put(input.contraption(),input.enclosedProviders());
   s.enclosedMovingProviders=Collections.unmodifiableMap(enclosedMoving);
   s.allContraptions=p.allContraptions();s.movingHulls=f.movingHulls();s.movingEpoch++;s.source=new AeroRegistry.ShipAero.Source(f.source(),f.sourceOrigin());s.blocks=f.blocks();s.wings=f.wings();FlapCompatibility.publish(s,r.integratedFlaps);s.buriedWings=pub.buriedWings;s.wingStatus=f.wingStatus();s.sailMode=r.mode;s.panels=f.panels();s.blockCount=f.blockCount();if(!id.equals(root))s.assembly=result.assembly;s.occluded=false;
   s.definitionEpoch++;s.environment=null;s.physicsSnapshot=null;s.coupling=BodyInteraction.Coupling.NONE;s.fitRequested=false;s.rebuildPending=false;s.topologyDirty=false;s.debugReason=null;s.hudEnabled=r.controller.hudEnabled();s.forwardX=r.forward.getStepX();s.forwardZ=r.forward.getStepZ();s.logic.setSkin(pub.sdf);s.logic.activate();s.unsteady.clear();WingRelations.prepare(s);if(s.enabledAt==0)s.enabledAt=++enabledSerial;
   if(id.equals(root)){s.managedBy=null;r.controller.publish(s,f);}
  }
  if(r.targets==null)for(var s:List.copyOf(AeroRegistry.all()))if(root.equals(s.managedBy)&&!keep.contains(s.subLevel.getUniqueId()))AeroRegistry.remove(s.subLevel.getUniqueId());for(var id:result.assembly.members()){var old=AeroRegistry.peek(id);if(old!=null)old.assembly=result.assembly;}
  clearPending(AeroRegistry.of(root));BodyConstraints.controllersChanged();AeroOverlaySync.invalidateWingMeshes();
 }
 static boolean capturedTopologyCurrent(Set<?> captured,Set<?> live){return captured.equals(live);}
 private static void clearPending(AeroRegistry.ShipAero s){s.fitRequested=false;s.rebuildPending=false;if(s.assembly!=null)for(var id:s.assembly.members()){var member=AeroRegistry.peek(id);if(member!=null)member.rebuildPending=false;}}
 private static void fail(Request r,Exception e){if(r==null)return;var s=AeroRegistry.peek(r.root.getUniqueId());if(s==null||s.fitEpoch!=r.epoch)return;String reason=e.getCause()==null?e.toString():e.getCause().toString();clearPending(s);s.wingStatus="拟合失败："+reason;s.physicsWarning="新拟合失败；"+(s.geometry==null?"气动不可用":"继续使用旧蒙皮");Aerodynamics.LOGGER.error("island fitting failed {}",r.root.getUniqueId(),e);if(s.geometry==null)r.controller.notifyUnavailable("实际面数0/8000 · "+reason);}
}
