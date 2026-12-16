// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider.LiftProviderContext;

/** Anchor-bound wing membership, independent of temporary bridges, edits, geometry epochs and world poses. */
final class WingMerges {
 private static final int MAX_GROUPS=1024,MAX_MEMBERS=65536,MAX_TOTAL=262144;
 private static final class Group {
  final long anchor;final int axis;final TreeSet<Long> members=new TreeSet<>();long parent;String id="";
  Group(long anchor,int axis){this.anchor=anchor;this.axis=axis;parent=anchor;members.add(anchor);}
 }
 private final TreeMap<String,TreeMap<Long,Group>> scopes=new TreeMap<>();
 private TreeMap<Long,Group> scope(String key){return scopes.computeIfAbsent(key,k->new TreeMap<>());}
 private static Group root(Map<Long,Group> groups,Group node){
  for(int step=0;step<MAX_GROUPS;step++){var parent=groups.get(node.parent);if(parent==null||parent==node)return node;node=parent;}
  throw new IllegalArgumentException("翼面锚点关系成环");
 }
 private static void union(Map<Long,Group> groups,Group master,Group other){
  master=root(groups,master);other=root(groups,other);if(master!=other){if(master.axis!=other.axis)throw new IllegalArgumentException("不同法向的翼面保持独立");other.parent=master.anchor;}
 }
 static boolean compatible(SailWing a,SailWing b){
  if(a.integrated()||b.integrated()||a.contraption()!=b.contraption()||!a.scope().equals(b.scope()))return false;
  for(long key:a.positions()){
   BlockPos p=BlockPos.of(key);
   for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(int z=-1;z<=1;z++){
    if(Math.abs(x)+Math.abs(y)+Math.abs(z)>=2&&b.positions().contains(p.offset(x,y,z).asLong()))return true;
   }
  }
  return false;
 }
 private static int axis(SailWing w){var s=w.surface();return Math.abs(s.nx())>.9?0:Math.abs(s.ny())>.9?1:2;}
 private Group remember(SailWing wing,Map<Long,BlockState> blocks){
  if(!SailCompatibility.isSail(blocks.get(wing.leader())))throw new IllegalArgumentException("翼面锚点风帆已拆除");
  var groups=scope(wing.scope());Group group=groups.get(wing.leader());
  if(group==null){if(size()>=MAX_GROUPS)throw new IllegalArgumentException("翼面锚点超过1024");group=new Group(wing.leader(),axis(wing));groups.put(group.anchor,group);}
  var unowned=new TreeSet<Long>();
  var owned=new HashSet<Long>();for(var other:groups.values())if(other!=group)owned.addAll(other.members);
  for(long key:wing.positions())if(SailCompatibility.isSail(blocks.get(key))&&!owned.contains(key))unowned.add(key);
  add(group,unowned);if(wing.id()!=null)group.id=wing.id().toString();return group;
 }
 private int size(){int n=0;for(var s:scopes.values())n+=s.size();return n;}
 private static void add(Group group,Collection<Long> members){if(group.members.size()+members.stream().filter(k->!group.members.contains(k)).count()>MAX_MEMBERS)throw new IllegalArgumentException("翼面成员超过65536");group.members.addAll(members);}
 void merge(SailWing master,SailWing target,Map<Long,BlockState> blocks){
  if(!compatible(master,target))throw new IllegalArgumentException("只能手动合并斜邻接触的普通翼面");
  var a=remember(master,blocks);var b=remember(target,blocks);union(scope(master.scope()),a,b);
 }
 Set<Long> anchors(String key,Set<Long> positions){
  var groups=scopes.get(key);if(groups==null)return Set.of();var roots=new HashSet<Long>();
  for(var g:groups.values())if(!Collections.disjoint(g.members,positions))roots.add(root(groups,g).anchor);
  var result=new TreeSet<Long>();for(var g:groups.values())if(roots.contains(root(groups,g).anchor))result.add(g.anchor);
  return result;
 }
 String preferred(String key,Set<Long> positions){
  var groups=scopes.get(key);if(groups==null)return null;
  Group chosen=null;for(long anchor:anchors(key,positions)){var r=root(groups,groups.get(anchor));if(chosen==null||r.anchor<chosen.anchor)chosen=r;}
  return chosen==null||chosen.id.isEmpty()?null:chosen.id;
 }
 /** Only authoritative captures call this: absent bridge members are retained; absent sail anchors remove incident links. */
 WingRecognition.Report reconcile(String key,WingRecognition.Report raw,Map<Long,BlockState> blocks){
  var groups=scope(key);
  var gone=new HashSet<Long>();for(var g:groups.values())if(!SailCompatibility.isSail(blocks.get(g.anchor)))gone.add(g.anchor);
  for(var region:raw.regions()){
   int axis=SailCompatibility.directionAxis(region.anchor().dir());
   for(long member:region.positions()){var g=groups.get(member);if(g!=null&&g.axis!=axis)gone.add(member);}
  }
  for(long anchor:gone)groups.remove(anchor);
  for(var g:groups.values())if(gone.contains(g.parent)||!groups.containsKey(g.parent))g.parent=g.anchor;
  var owner=new HashMap<Long,Group>();for(var g:groups.values())for(long member:g.members)owner.putIfAbsent(member,g);
  for(var region:raw.regions()){
   int axis=SailCompatibility.directionAxis(region.anchor().dir());
   for(long member:region.positions()){var previous=owner.get(member);if(previous!=null&&previous.axis!=axis){owner.remove(member);previous.members.remove(member);}}
   var found=new TreeMap<Long,Group>();
   for(long member:region.positions()){var g=owner.get(member);if(g!=null&&g.axis==axis)found.put(g.anchor,g);}
   Group leader;
   if(found.isEmpty()){
    if(size()>=MAX_GROUPS)throw new IllegalArgumentException("翼面锚点超过1024");
    leader=new Group(region.anchor().pos().asLong(),axis);groups.put(leader.anchor,leader);
   }else{
    leader=found.firstEntry().getValue();
    // A manual master survives later incidental geometric contact with another group.
    for(var g:found.values())if(!root(groups,g).id.isEmpty()){leader=g;break;}
    for(var g:found.values())union(groups,leader,g);
   }
   for(long member:region.positions())if(!owner.containsKey(member)){add(leader,List.of(member));owner.put(member,leader);}
   owner.putIfAbsent(leader.anchor,leader);
  }
  var components=new TreeMap<Long,TreeSet<Long>>();
  for(var region:raw.regions())for(long member:region.positions()){
   Group g=owner.get(member);if(g==null||g.axis!=SailCompatibility.directionAxis(region.anchor().dir()))continue;
   var r=root(groups,g);components.computeIfAbsent(r.anchor,k->new TreeSet<>()).add(member);
  }
  var regions=new ArrayList<WingRecognition.Region>();for(var entry:components.entrySet()){
   var root=groups.get(entry.getKey());
   // The leader remains the original sail rather than a newly smaller position key.
   BlockPos pos=BlockPos.of(root.anchor);var state=blocks.get(root.anchor);if(state==null)continue;
   Vec3 normal=root.axis==0?new Vec3(1,0,0):root.axis==1?new Vec3(0,1,0):new Vec3(0,0,1);
   regions.add(new WingRecognition.Region(new LiftProviderContext(pos,state,normal),entry.getValue(),.125));
  }
  return new WingRecognition.Report(regions,raw.rejected(),raw.reason());
 }
 boolean retainScopes(Set<String> active){return scopes.keySet().removeIf(key->!active.contains(key));}
 void discardOldAutomaticRegions(){for(var groups:scopes.values())groups.values().removeIf(group->group.id.isEmpty());}
 CompoundTag save(){
  var out=new CompoundTag();var list=new ListTag();int total=0;
  for(var scope:scopes.entrySet())for(var g:scope.getValue().values()){
   total+=g.members.size();if(total>MAX_TOTAL)throw new IllegalArgumentException("翼面合并记录超过262144成员");
   var tag=new CompoundTag();tag.putString("Scope",scope.getKey());tag.putLong("Anchor",g.anchor);tag.putLong("Parent",g.parent);tag.putInt("Axis",g.axis);tag.putString("Id",g.id);tag.putLongArray("Members",g.members.stream().mapToLong(Long::longValue).toArray());list.add(tag);
  }
  out.put("Groups",list);return out;
 }
 void load(CompoundTag saved){
  scopes.clear();var list=saved.getList("Groups",10);int total=0;
  for(int i=0;i<Math.min(MAX_GROUPS,list.size());i++){
   var tag=list.getCompound(i);String scope=tag.getString("Scope");int axis=tag.getInt("Axis");long[] members=tag.getLongArray("Members");
   if(scope.length()>256||axis<0||axis>2||members.length>MAX_MEMBERS||total+members.length>MAX_TOTAL)continue;
   var g=new Group(tag.getLong("Anchor"),axis);g.parent=tag.getLong("Parent");g.id=tag.getString("Id");if(g.id.length()>36)g.id="";
   for(long member:members)g.members.add(member);scope(scope).putIfAbsent(g.anchor,g);total+=members.length;
  }
  for(var groups:scopes.values())for(var g:groups.values()){if(!groups.containsKey(g.parent)||groups.get(g.parent).axis!=g.axis)g.parent=g.anchor;try{root(groups,g);}catch(IllegalArgumentException cycle){g.parent=g.anchor;}}
 }
}
