// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.*;
import dev.ryanhcode.sable.companion.math.Pose3d;
import java.util.*;
import org.joml.Vector3d;

/** Assembly-wide frozen wing ownership and 20 Hz shared induced loads; native bodies retain their own forces. */
final class AssemblyWings {
    record Role(AeroRegistry.ShipAero parent,SailWing parentWing,int tips,FlightSnapshot.ExternalLoad load,Pose3d restInParent){
        Role(AeroRegistry.ShipAero parent,SailWing parentWing,int tips,FlightSnapshot.ExternalLoad load){
            this(parent,parentWing,tips,load,null);
        }
        Role withLoad(FlightSnapshot.ExternalLoad value){return new Role(parent,parentWing,tips,value,restInParent);}
    }
    private record Node(AeroRegistry.ShipAero ship,SailWing wing){}
    private static final class Cache {
        final RigidIslands.Assembly assembly;final List<Node> nodes;final WingTopology.Links links;
        final Map<UUID,Pose3d> neutralFrames;
        final Map<AeroRegistry.ShipAero,List<SailWing>> definitions=new IdentityHashMap<>();final Map<AeroRegistry.ShipAero,Long> revisions=new IdentityHashMap<>();
        Cache(AeroRegistry.ShipAero root,List<Node> nodes,List<WingTopology.Entry> shapes,Map<UUID,Pose3d> neutralFrames){this.assembly=root.assembly;this.nodes=List.copyOf(nodes);this.neutralFrames=neutralFrames;links=WingRelations.attachMechanical(shapes,nodes.stream().map(n->new WingRelations.Segment(n.ship,n.wing)).toList(),root,true);for(var id:assembly.members()){var ship=AeroRegistry.peek(id);if(ship!=null){definitions.put(ship,ship.wings);revisions.put(ship,ship.settings().revision());}}}
        boolean valid(AeroRegistry.ShipAero root){if(assembly!=root.assembly)return false;for(var id:assembly.members()){var ship=AeroRegistry.peek(id);if(ship!=null&&(definitions.get(ship)!=ship.wings||!Objects.equals(revisions.get(ship),ship.settings().revision())))return false;}return true;}
        Role role(int index){
            int parent=links.parent()[index];
            var main=parent<0?null:nodes.get(parent);
            var member=nodes.get(index);
            Pose3d rest=null;
            if(main!=null&&main.ship!=member.ship){
                var a=neutralFrames.get(main.ship.subLevel.getUniqueId());
                var b=neutralFrames.get(member.ship.subLevel.getUniqueId());
                if(a!=null&&b!=null)rest=BodyInteraction.relative(a,b);
            }
            return new Role(main==null?null:main.ship,main==null?null:main.wing,links.tips()[index],null,rest);
        }
    }
    private static final Map<AeroRegistry.ShipAero,Cache> CACHE=Collections.synchronizedMap(new WeakHashMap<>());
    static void clear(){for(var ship:AeroRegistry.all())ship.assemblyWings=Map.of();CACHE.clear();}
    static void forget(AeroRegistry.ShipAero ship){
        if(ship==null)return;synchronized(CACHE){CACHE.entrySet().removeIf(entry->{boolean affected=entry.getKey()==ship;for(var node:entry.getValue().nodes)affected|=node.ship==ship;if(affected)for(var node:entry.getValue().nodes)node.ship.assemblyWings=Map.of();return affected;});}ship.assemblyWings=Map.of();
    }
    static void tick(){for(var root:AeroRegistry.all())if(root.managedBy==null&&root.assembly!=null&&root.logic.aeroEnabled())update(root);}
    static void update(AeroRegistry.ShipAero root){
        var cache=CACHE.get(root);
        if(cache==null||!cache.valid(root)){
            var nodes=new ArrayList<Node>();var shapes=new ArrayList<WingTopology.Entry>();
            var neutral = BodyConstraints.neutralFrames(root.subLevel);
            for(var id:root.assembly.members()){
                var ship=AeroRegistry.peek(id);if(ship==null||ship.subLevel==null)continue;var relative=neutral.getOrDefault(id,BodyInteraction.relative(root,ship));
                for(var wing:ship.wings){var s=wing.withSurface(ship.settings().fittedSurface(wing)).transformed(FlapCompatibility.neutral(wing.contraption()));s=wing.withSurface(s).transformed(relative);
                    nodes.add(new Node(ship,wing));shapes.add(new WingTopology.Entry(s,ship.settings().control(wing),ship.settings().mode(wing)==WingMode.BLADE,wing.enabled()&&!ship.buriedWings.contains(wing)));}
            }
            if(nodes.size()>1024)return;cache=new Cache(root,nodes,shapes,neutral);CACHE.put(root,cache);
        }
        boolean cross=false;for(int i=0;i<cache.nodes.size();i++){int parent=cache.links.parent()[i];if(parent>=0&&cache.nodes.get(parent).ship!=cache.nodes.get(i).ship){cross=true;break;}}
        if(!cross){var roles=new IdentityHashMap<AeroRegistry.ShipAero,Map<SailWing,Role>>();for(int i=0;i<cache.nodes.size();i++){var node=cache.nodes.get(i);int parent=cache.links.parent()[i];var main=parent<0?null:cache.nodes.get(parent);roles.computeIfAbsent(node.ship,k->new IdentityHashMap<>()).put(node.wing,new Role(main==null?null:main.ship,main==null?null:main.wing,cache.links.tips()[i],null));}for(var e:roles.entrySet())e.getKey().assemblyWings=Map.copyOf(e.getValue());return;}
        var states=new IdentityHashMap<AeroRegistry.ShipAero,FlightSnapshot>();var inputs=new FlightSnapshot.Wing[cache.nodes.size()];
        for(var node:cache.nodes)if(!states.containsKey(node.ship)&&node.ship.geometry!=null&&node.ship.subLevel!=null&&node.ship.subLevel.latestLinearVelocity!=null&&node.ship.subLevel.latestAngularVelocity!=null&&node.ship.subLevel.latestLinearVelocity.isFinite()&&node.ship.subLevel.latestAngularVelocity.isFinite()){
            var ship=node.ship;var velocity=new Vector3d(ship.subLevel.latestLinearVelocity);ship.subLevel.logicalPose().transformNormalInverse(velocity);var center=new Vector3d(ship.subLevel.logicalPose().position());
            var air=Atmosphere.sample(ship.subLevel.getLevel(),center);
            var flow=air.flow(velocity.x,velocity.y,velocity.z,AeroConfig.INSTANCE.referenceDensity.get());
            var settings=PhysicsSnapshot.settings().withMode(PhysicsLod.mode(root.subLevel.getUniqueId()),air.temperature(),air.pressureRatio());
            var snapshot=PhysicsSnapshot.capture(ship,ship.subLevel,flow,ship.subLevel.latestAngularVelocity,settings);if(snapshot!=null)states.put(ship,snapshot);
        }
        for(int i=0;i<inputs.length;i++){var node=cache.nodes.get(i);var state=states.get(node.ship);if(state!=null)for(var w:state.wings())if(Objects.equals(w.identity(),node.wing.id()==null?node.wing.leader():node.wing.id())){inputs[i]=w;break;}}
        var roles=new IdentityHashMap<AeroRegistry.ShipAero,Map<SailWing,Role>>();for(var node:cache.nodes)roles.computeIfAbsent(node.ship,k->new IdentityHashMap<>());
        for(int i=0;i<inputs.length;i++){
            var node=cache.nodes.get(i);
            var role=cache.role(i);
            roles.get(node.ship).put(node.wing,role);
            if(inputs[i]!=null&&role.restInParent()!=null){
                var input=inputs[i].withTopology(inputs[i].group(),inputs[i].tipMask(),true,inputs[i].identity());
                inputs[i]=ControlSurfaceBinding.attach(input,node.ship,node.wing,role,true);
            }
        }
        for(int parent=0;parent<inputs.length;parent++)if(cache.links.parent()[parent]==parent&&inputs[parent]!=null){
            var main=cache.nodes.get(parent);var state=states.get(main.ship);double total=0,area=0;boolean crossBody=false;
            var normal=new Vector3d(inputs[parent].surface().nx(),inputs[parent].surface().ny(),inputs[parent].surface().nz());main.ship.subLevel.logicalPose().transformNormal(normal);
            for(int i=0;i<inputs.length;i++)if(cache.links.parent()[i]==parent&&inputs[i]!=null){var node=cache.nodes.get(i);var input=inputs[i];var snap=states.get(node.ship);var s=input.surface();
                var f=new AeroCore.Flow(snap.flow().vx()+input.vx(),snap.flow().vy()+input.vy(),snap.flow().vz()+input.vz(),snap.flow().density(),snap.flow().soundSpeed());
                var load=snap.circulation(input,f);
                var n=new Vector3d(s.nx(),s.ny(),s.nz());node.ship.subLevel.logicalPose().transformNormal(n);total+=load.lift()*(n.dot(normal)<0?-1:1);area+=s.area();crossBody|=node.ship!=main.ship;
            }
            if(!crossBody||area<=0)continue;
            var input=inputs[parent];var velocity=new Vector3d(state.flow().vx()+input.vx(),state.flow().vy()+input.vy(),state.flow().vz()+input.vz());double speed=velocity.length(),q=.5*state.flow().density()*speed*speed;
            double drag=q>1e-9?total*total/(q*Math.PI*Math.pow(input.surface().span(),2)*WingAerodynamics.efficiency(input.domain(),state.settings()))*WingAerodynamics.groundFactor(input.groundHeight(),input.surface().span()):0;
            if(speed>1e-9)velocity.div(speed);main.ship.subLevel.logicalPose().transformNormal(velocity);
            for(int i=0;i<inputs.length;i++)if(cache.links.parent()[i]==parent&&inputs[i]!=null){var node=cache.nodes.get(i);double share=drag*inputs[i].surface().area()/area;var force=new Vector3d(velocity).mul(-share);node.ship.subLevel.logicalPose().transformNormalInverse(force);var byWing=roles.get(node.ship);byWing.put(node.wing,byWing.get(node.wing).withLoad(new FlightSnapshot.ExternalLoad(force.x,force.y,force.z,share,total)));}
        }
        for(var e:roles.entrySet())e.getKey().assemblyWings=Map.copyOf(e.getValue());
    }
}
