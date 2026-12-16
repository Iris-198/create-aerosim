// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.*;
import java.util.*;

/** Revision/definition cache. Pose changes transform wing frames but do not change frozen ownership. */
final class WingRelations {
    record Segment(AeroRegistry.ShipAero ship, SailWing wing) {}

    static WingTopology.Links attachMechanical(List<WingTopology.Entry> entries, List<Segment> segments,
                                               AeroRegistry.ShipAero root, boolean nativeBodies) {
        var links = WingTopology.compile(entries);
        var parents = links.parent();
        var tips = links.tips();
        var fixed = nativeBodies ? BodyConstraints.graph(root.subLevel.getLevel()).fixed() : Map.<UUID,UUID>of();
        UUID rootId = root.subLevel == null ? null : root.subLevel.getUniqueId();
        UUID rootIsland = rootId == null ? null : fixed.getOrDefault(rootId,rootId);
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            var part = segments.get(i);
            if (!entry.active() || entry.blade() || parents[i] >= 0) continue;
            boolean articulated = part.wing.contraption() != null;
            UUID partId = part.ship.subLevel == null ? null : part.ship.subLevel.getUniqueId();
            if (!articulated && (!nativeBodies || partId == null || Objects.equals(rootIsland,fixed.getOrDefault(partId,partId)))) continue;
            double best = .55;
            int host = -1;
            for (int j = 0; j < entries.size(); j++) {
                var candidate = segments.get(j);
                var main = entries.get(j);
                if (i == j || !main.active() || main.control() || main.blade() || candidate.wing.contraption() != null) continue;
                UUID hostId = candidate.ship.subLevel == null ? null : candidate.ship.subLevel.getUniqueId();
                if (candidate.ship != part.ship && (!nativeBodies || hostId == null || !Objects.equals(rootIsland,fixed.getOrDefault(hostId,hostId)))) continue;
                // A native-body segment cannot choose a sibling segment on its own moving body as its parent.
                if (!articulated && candidate.ship == part.ship) continue;
                double gap = WingTopology.contact(entry.surface(),main.surface());
                if (gap <= best) { best = gap; host = j; }
            }
            if (host >= 0) { parents[i] = host; tips[i] = 0; }
        }
        for (int i = 0; i < parents.length; i++) if (parents[i] >= 0 && parents[parents[i]] < 0) parents[parents[i]] = parents[i];
        return links;
    }

    static Segment parent(AeroRegistry.ShipAero ship, SailWing wing) {
        var role = ship.assemblyWings.get(wing);
        if (role != null && role.parentWing() != null) return new Segment(role.parent(), role.parentWing());
        int index = ship.wings.indexOf(wing);
        if (index >= 0) {
            int parent = prepare(ship).parent()[index];
            if (parent >= 0) return new Segment(ship,ship.wings.get(parent));
        }
        return new Segment(ship,wing);
    }

    static List<Segment> group(AeroRegistry.ShipAero owner, SailWing wing) {
        var root = parent(owner,wing);
        var result = new ArrayList<Segment>();
        result.add(root);
        var members = owner.assembly == null ? List.of(owner.subLevel.getUniqueId()) : owner.assembly.members();
        for (var id : members) {
            var ship = AeroRegistry.peek(id);
            if (ship == null || ship.controller != owner.controller) continue;
            for (var other : ship.wings) {
                if ((ship != root.ship || other != root.wing) && other.enabled() && parent(ship,other).equals(root)) result.add(new Segment(ship,other));
            }
        }
        return List.copyOf(result);
    }

    record Measurements(double area, double span) {}

    static Measurements measureGroup(List<Segment> group) {
        var host = group.getFirst();
        var reference = AeroRegistry.peek(host.ship.managedBy == null ? host.ship.subLevel.getUniqueId() : host.ship.managedBy);
        if (reference == null) reference = host.ship;
        var frames = BodyConstraints.neutralFrames(reference.subLevel);
        var base = neutralSurface(reference,frames,host);
        var right = new org.joml.Vector3d(base.spanX(),base.spanY(),base.spanZ());
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY, area = 0;
        for (var part : group) {
            if (!part.wing.enabled() || part.ship.buriedWings.contains(part.wing)) continue;
            var s = neutralSurface(reference,frames,part);
            double offset = right.dot(s.x()-base.x(),s.y()-base.y(),s.z()-base.z());
            double chord = right.dot(s.forwardX(),s.forwardY(),s.forwardZ());
            double span = right.dot(s.spanX(),s.spanY(),s.spanZ());
            for (var face : s.planform().patches()) for (int i=0;i<face.length;i+=2) {
                double value = offset + face[i]*chord + face[i+1]*span;
                min = Math.min(min,value);
                max = Math.max(max,value);
            }
            area += s.area();
        }
        return new Measurements(area,max>=min?max-min:0);
    }

    private static WingSurface neutralSurface(AeroRegistry.ShipAero reference,
        Map<UUID,dev.ryanhcode.sable.companion.math.Pose3d> frames, Segment part) {
        var local = part.ship.settings().fittedSurface(part.wing);
        var body = frames.getOrDefault(part.ship.subLevel.getUniqueId(),BodyInteraction.relative(reference,part.ship));
        return part.wing.withSurface(local).transformed(BodyInteraction.compose(body,FlapCompatibility.neutral(part.wing.contraption())));
    }
    private record Cache(List<SailWing> definitions,long revision,WingTopology.Links links){}
    private static final Map<AeroRegistry.ShipAero,Cache> CACHE=Collections.synchronizedMap(new WeakHashMap<>());
    static WingTopology.Links links(AeroRegistry.ShipAero ship){
        var cache=CACHE.get(ship);if(cache!=null&&cache.definitions==ship.wings&&cache.revision==ship.settings().revision())return cache.links;
        int[] parents=new int[ship.wings.size()],tips=new int[parents.length];Arrays.fill(parents,-1);Arrays.fill(tips,3);return new WingTopology.Links(parents,tips);
    }
    static WingTopology.Links prepare(AeroRegistry.ShipAero ship){
        var definitions=ship.wings;long revision=ship.settings().revision();var previous=CACHE.get(ship);
        if(previous!=null&&previous.definitions==definitions&&previous.revision==revision)return previous.links;
        var entries=new ArrayList<WingTopology.Entry>();
        var segments=new ArrayList<Segment>();
        for(var w:definitions){var s=w.withSurface(ship.settings().fittedSurface(w)).transformed(FlapCompatibility.neutral(w.contraption()));
            segments.add(new Segment(ship,w));
            entries.add(new WingTopology.Entry(s,ship.settings().control(w),ship.settings().mode(w)==WingMode.BLADE,w.enabled()&&!ship.buriedWings.contains(w)));}
        var links=attachMechanical(entries,segments,ship,false);CACHE.put(ship,new Cache(definitions,revision,links));return links;
    }
    static String label(AeroRegistry.ShipAero ship,SailWing wing){
        int index=ship.wings.indexOf(wing);if(index<0)return "";
        boolean control=ship.settings().control(wing)||parent(ship,wing).wing()!=wing;
        if(!control)return "";var shared=ship.assemblyWings.get(wing);if(shared!=null&&shared.parentWing()!=null&&shared.parent()!=ship)return " [控制面→"+shared.parent().settings().name(shared.parentWing())+"·子体]";int parent=links(ship).parent()[index];
        return parent<0?" [控制面·独立]":" [控制面→"+ship.settings().name(ship.wings.get(parent))+"]";
    }
    static String rowName(AeroRegistry.ShipAero ship,SailWing wing){
        String name=ship.settings().name(wing);if(!ship.settings().control(wing)&&parent(ship,wing).wing()==wing)return name;
        var shared=ship.assemblyWings.get(wing);if(shared!=null&&shared.parentWing()!=null)return "控→"+shared.parent().settings().name(shared.parentWing())+" · "+name;
        int index=ship.wings.indexOf(wing),parent=index<0?-1:links(ship).parent()[index];
        return "控→"+(parent<0?"独立":ship.settings().name(ship.wings.get(parent)))+" · "+name;
    }
}
