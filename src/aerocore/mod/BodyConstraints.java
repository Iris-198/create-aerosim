// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.constraint.*;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerLevel;
import java.util.*;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import dev.ryanhcode.sable.companion.math.Pose3d;

/** Constraint revisions own all graph work. Flight callbacks are constant-time map lookups. */
public final class BodyConstraints {
    public record Edge(ServerSubLevel a,ServerSubLevel b,boolean fixed) { }
    private record Joint(Edge edge,PhysicsConstraintHandle handle,int axes,boolean generic,org.joml.Vector3d pos1,org.joml.Vector3d pos2, Quaterniond rest) { }
    private static final Map<UUID,Long> TOPOLOGY=new HashMap<>(),AXES=new HashMap<>(),BODY_REVISION=new HashMap<>();
    private static final IdentityHashMap<Object,Long> LOCK_CHANGES=new IdentityHashMap<>();
    public record Graph(long revision,List<Edge> edges,Map<UUID,UUID> connected,Map<UUID,UUID> fixed,Map<UUID,ServerSubLevel> bodies) { }
    private static final IdentityHashMap<Object,Joint> JOINTS=new IdentityHashMap<>();
    private static final Map<ServerLevel,Graph> GRAPHS=new WeakHashMap<>();
    private static final Map<UUID,UUID> OWNERS=new HashMap<>();
    private static final Map<ServerSubLevel,Joint> ROTOR_JOINTS=new IdentityHashMap<>();
    private static long rotorRevision=-1;
    private static long revision,controllerRevision,lastOwners=-1,lastControllers=-1;
    private BodyConstraints() { }
    public static synchronized void added(PhysicsPipelineBody a,PhysicsPipelineBody b,PhysicsConstraintConfiguration<?> c,PhysicsConstraintHandle h) {
        if(!(a instanceof ServerSubLevel sa)||!(b instanceof ServerSubLevel sb)||h==null||c instanceof FreeConstraintConfiguration)return;
        boolean fixed=c instanceof FixedConstraintConfiguration;
        org.joml.Vector3d p1=null,p2=null;int axes=0;boolean generic=c instanceof GenericConstraintConfiguration;
        Quaterniond rest=null;
        if(c instanceof GenericConstraintConfiguration g){p1=new Vector3d(g.pos1());p2=new Vector3d(g.pos2());axes=mask(g.lockedAxes().toArray(ConstraintJointAxis[]::new));rest=new Quaterniond(g.orientation1()).mul(new Quaterniond(g.orientation2()).invert()).normalize();}
        if(c instanceof FixedConstraintConfiguration f){p1=new org.joml.Vector3d(f.pos1());p2=new org.joml.Vector3d(f.pos2());}
        var edge=new Edge(sa,sb,fixed);JOINTS.put(h,new Joint(edge,h,axes,generic,p1,p2,rest));touch(edge,true);
    }
    private static int mask(ConstraintJointAxis[] axes){int bits=0;for(var axis:axes)bits|=1<<axis.ordinal();return bits;}
    private static void touch(Edge e,boolean topology){revision++;for(var s:List.of(e.a,e.b)){UUID id=s.getUniqueId();BODY_REVISION.put(id,revision);(topology?TOPOLOGY:AXES).put(id,revision);}}
    public static synchronized void removed(Object h){var j=JOINTS.remove(h);LOCK_CHANGES.remove(h);if(j!=null)touch(j.edge,true);}
    public static synchronized void locked(Object h,ConstraintJointAxis[] axes){
        var j=JOINTS.get(h);if(j==null||!j.generic)return;int bits=mask(axes);if(bits==j.axes)return;
        // Generic locks are reversible motor state, never a permanent weld, even when all six axes lock.
        JOINTS.put(h,new Joint(j.edge,j.handle,bits,true,j.pos1,j.pos2,j.rest));touch(j.edge,false);LOCK_CHANGES.put(h,revision);
    }
    static synchronized boolean topologySince(long after,Collection<UUID> members){for(var id:members)if(TOPOLOGY.getOrDefault(id,0L)>after)return true;return false;}
    static synchronized Set<UUID> lockedChildrenSince(long after,UUID root,Collection<UUID> members){
        var out=new HashSet<UUID>();for(var e:LOCK_CHANGES.entrySet())if(e.getValue()>after){var j=JOINTS.get(e.getKey());if(j!=null){UUID a=j.edge.a.getUniqueId(),b=j.edge.b.getUniqueId();UUID target=b.equals(root)?a:b;if(members.contains(target))out.add(target);}}return out;
    }
    static synchronized long componentRevision(ServerSubLevel sub){var g=graph(sub.getLevel());UUID id=sub.getUniqueId(),root=g.connected.getOrDefault(id,id);long result=BODY_REVISION.getOrDefault(id,0L);for(var e:g.connected.entrySet())if(e.getValue().equals(root))result=Math.max(result,BODY_REVISION.getOrDefault(e.getKey(),0L));return result;}
    static synchronized org.joml.Vector3d hub(ServerSubLevel sub){
        if(sub==null)return null;Joint chosen=null;
        for(var joint:JOINTS.values())if(joint.generic&&(joint.edge.a==sub||joint.edge.b==sub)){
            if(chosen==null||joint.edge.b==sub&&chosen.edge.b!=sub||joint.edge.b==chosen.edge.b&&joint.edge.a.getUniqueId().compareTo(chosen.edge.a.getUniqueId())<0)chosen=joint;
        }
        var p=chosen==null?null:chosen.edge.b==sub?chosen.pos2:chosen.pos1;return p==null?null:new org.joml.Vector3d(p);
    }
    record RotorJoint(Vector3d hub, Vector3d relativeWorldOmega) {}
    static synchronized RotorJoint rotorJoint(ServerSubLevel sub, org.joml.Vector3dc worldOmega) {
        if(rotorRevision!=revision){
            ROTOR_JOINTS.clear();
            var ambiguous=Collections.newSetFromMap(new IdentityHashMap<ServerSubLevel,Boolean>());
            for(var joint:JOINTS.values()){
                if(ROTOR_JOINTS.put(joint.edge.b,joint)!=null)ambiguous.add(joint.edge.b);
            }
            for(var body:ambiguous)ROTOR_JOINTS.remove(body);
            int linear=mask(ConstraintJointAxis.LINEAR), angular=mask(ConstraintJointAxis.ANGULAR);
            ROTOR_JOINTS.values().removeIf(j -> !j.generic || (j.axes&linear)!=linear || Integer.bitCount(angular&~j.axes)!=1);
            rotorRevision=revision;
        }
        var incoming=ROTOR_JOINTS.get(sub);
        if(incoming==null || !incoming.handle.isValid())return null;
        var parentOmega=incoming.edge.a.latestAngularVelocity;
        if(parentOmega==null || !parentOmega.isFinite())return null;
        return new RotorJoint(new Vector3d(incoming.pos2),new Vector3d(worldOmega).sub(parentOmega));
    }

    public static synchronized long revision(){return revision;}
    public static synchronized void controllersChanged(){controllerRevision++;}
    public static synchronized void prune(){var it=JOINTS.entrySet().iterator();while(it.hasNext()){var e=it.next();var j=e.getValue();if(j.edge.a.isRemoved()||j.edge.b.isRemoved()||!j.handle.isValid()){it.remove();LOCK_CHANGES.remove(e.getKey());touch(j.edge,true);}}}
    public static synchronized Graph graph(ServerLevel level) {
        var cached=GRAPHS.get(level);if(cached!=null&&cached.revision==revision)return cached;
        var edges=new ArrayList<Edge>();var bodies=new HashMap<UUID,ServerSubLevel>();var connected=new UnionFind();var fixed=new UnionFind();
        for(var joint:JOINTS.values()){var e=joint.edge;if(e.a.getLevel()!=level)continue;edges.add(e);UUID a=e.a.getUniqueId(),b=e.b.getUniqueId();bodies.put(a,e.a);bodies.put(b,e.b);connected.union(a,b);fixed.add(a);fixed.add(b);if(e.fixed)fixed.union(a,b);}
        cached=new Graph(revision,List.copyOf(edges),connected.roots(),fixed.roots(),Map.copyOf(bodies));GRAPHS.put(level,cached);return cached;
    }
    public static List<Edge> edges(ServerLevel level){return graph(level).edges;}

    static synchronized Map<UUID,Pose3d> neutralFrames(ServerSubLevel root) {
        var result = new HashMap<UUID,Pose3d>();
        result.put(root.getUniqueId(), new Pose3d());
        var adjacent = new HashMap<ServerSubLevel,List<Joint>>();
        for (var joint : JOINTS.values()) {
            if (joint.edge.a.getLevel() != root.getLevel()) continue;
            adjacent.computeIfAbsent(joint.edge.a,k -> new ArrayList<>()).add(joint);
            adjacent.computeIfAbsent(joint.edge.b,k -> new ArrayList<>()).add(joint);
        }
        var queue = new ArrayDeque<ServerSubLevel>();
        queue.add(root);
        while (!queue.isEmpty()) {
            var parent = queue.removeFirst();
            var joints = adjacent.getOrDefault(parent,List.of()).stream().sorted(Comparator.comparing((Joint j) -> !j.edge.fixed)
                .thenComparing(j -> (j.edge.a == parent ? j.edge.b : j.edge.a).getUniqueId())).toList();
            for (var joint : joints) {
                boolean forward = joint.edge.a == parent;
                var child = forward ? joint.edge.b : joint.edge.a;
                UUID id = child.getUniqueId();
                if (result.containsKey(id)) continue;
                Pose3d step = BodyInteraction.relative(parent.logicalPose(),child.logicalPose());
                if (joint.rest != null) {
                    step.orientation().set(joint.rest);
                    if (!forward) step.orientation().invert();
                    step.position().set(forward ? joint.pos1 : joint.pos2);
                    step.rotationPoint().set(forward ? joint.pos2 : joint.pos1);
                }
                result.put(id, BodyInteraction.compose(result.get(parent.getUniqueId()),step));
                queue.add(child);
            }
        }
        return result;
    }

    static synchronized boolean nativeMovingMember(ServerSubLevel sub) {
        return JOINTS.values().stream().anyMatch(joint -> joint.rest != null && joint.edge.b == sub);
    }
    public static Set<UUID> connected(UUID start,List<Edge> edges,boolean fixedOnly){var uf=new UnionFind();uf.add(start);for(var e:edges)if(!fixedOnly||e.fixed)uf.union(e.a.getUniqueId(),e.b.getUniqueId());UUID r=uf.find(start);var result=new HashSet<UUID>();for(var id:uf.parent.keySet())if(uf.find(id).equals(r))result.add(id);return result;}
    public static synchronized UUID activeOwner(ServerSubLevel sub) {
        if(lastOwners!=revision||lastControllers!=controllerRevision){
            OWNERS.clear();var winners=new HashMap<UUID,AeroRegistry.ShipAero>();
            for(var s:AeroRegistry.all())if(s.managedBy==null&&s.subLevel!=null&&!s.subLevel.isRemoved()&&s.logic.aeroEnabled()) {
                var graph=graph(s.subLevel.getLevel());UUID id=s.subLevel.getUniqueId(),component=graph.connected.getOrDefault(id,id);var winner=winners.get(component);
                if(winner==null||s.enabledAt>winner.enabledAt||s.enabledAt==winner.enabledAt&&id.compareTo(winner.subLevel.getUniqueId())<0)winners.put(component,s);
            }
            for(var g:GRAPHS.values())for(var e:g.connected.entrySet()){var winner=winners.get(e.getValue());if(winner!=null)OWNERS.put(e.getKey(),winner.subLevel.getUniqueId());}
            for(var winner:winners.values())OWNERS.put(winner.subLevel.getUniqueId(),winner.subLevel.getUniqueId());lastOwners=revision;lastControllers=controllerRevision;
        }
        return OWNERS.get(sub.getUniqueId());
    }
    public static synchronized void clear(){JOINTS.clear();TOPOLOGY.clear();AXES.clear();BODY_REVISION.clear();LOCK_CHANGES.clear();GRAPHS.clear();OWNERS.clear();ROTOR_JOINTS.clear();revision++;controllerRevision++;}
    public static final class UnionFind {
        private final Map<UUID,UUID> parent=new HashMap<>();
        public void add(UUID id){parent.putIfAbsent(id,id);}
        public UUID find(UUID id){add(id);UUID p=parent.get(id);if(!p.equals(id)){p=find(p);parent.put(id,p);}return p;}
        public void union(UUID a,UUID b){UUID x=find(a),y=find(b);if(x.equals(y))return;if(x.compareTo(y)<0)parent.put(y,x);else parent.put(x,y);}
        public Map<UUID,UUID> roots(){var out=new HashMap<UUID,UUID>();for(UUID id:parent.keySet())out.put(id,find(id));return Map.copyOf(out);}
    }
}
