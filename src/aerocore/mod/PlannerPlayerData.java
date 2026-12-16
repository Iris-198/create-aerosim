// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import net.minecraft.nbt.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import java.util.*;
import java.nio.charset.StandardCharsets;

/** 规划工具共用的玩家船列表；服务端持久化，旧物品绑定仅导入一次。 */
public final class PlannerPlayerData {
    private static final String KEY="AerodynamicsWingPlanner";
    public static final int MAX_SHIPS=16;
    public static final int MAX_BODIES=8192;
    private static final Map<Player,List<UUID>> CLIENT_BODIES=Collections.synchronizedMap(new WeakHashMap<>());
    private PlannerPlayerData(){}
    private static CompoundTag data(Player p){return p.getPersistentData().getCompound(KEY);}
    public static List<UUID> bindings(Player p){return decode(data(p));}
    public static UUID wing(Player p,UUID ship){var t=data(p).getCompound("SelectedWings");UUID root=assemblyId(ship);return t.hasUUID(root.toString())?t.getUUID(root.toString()):t.hasUUID(ship.toString())?t.getUUID(ship.toString()):null;}
    public static void wing(Player p,UUID ship,UUID wing){if(wing==null||!permits(p,ship))return;var data=data(p).copy();var selected=data.getCompound("SelectedWings").copy();selected.putUUID(assemblyId(ship).toString(),wing);data.put("SelectedWings",selected);p.getPersistentData().put(KEY,data);}
    /** Explicit bindings stay limited to 16; connected members are authorized by current assembly membership. */
    public static List<UUID> bodies(Player p){
        if(p.level().isClientSide())return new ArrayList<>(CLIENT_BODIES.getOrDefault(p,bindings(p)));
        var out=new LinkedHashSet<UUID>();for(var id:bindings(p)){
            out.add(id);var ship=AeroRegistry.peek(id);if(ship==null||ship.subLevel==null||ship.subLevel.getLevel()!=p.level())continue;
            var root=ship.managedBy==null?ship:AeroRegistry.peek(ship.managedBy);if(root==null||root.subLevel==null||root.assembly==null||root.controller!=ship.controller)continue;
            out.add(root.subLevel.getUniqueId());for(var member:root.assembly.members()){
                var child=AeroRegistry.peek(member);if(child!=null&&child.controller==root.controller&&child.assembly==root.assembly&&child.subLevel!=null&&child.subLevel.getLevel()==p.level())out.add(member);
                if(out.size()>=MAX_BODIES)break;
            }
        }return new ArrayList<>(out);
    }
    public static UUID assemblyId(UUID id){var s=AeroRegistry.peek(id);return s!=null&&s.managedBy!=null?s.managedBy:id;}
    /** One tab/binding per controller assembly; permissions still retain actual member ids. */
    public static List<UUID> assemblies(Player p){var out=new LinkedHashSet<UUID>();for(var id:bindings(p))out.add(assemblyId(id));if(p.level().isClientSide())return new ArrayList<>(CLIENT_BODIES.getOrDefault(p,new ArrayList<>(out)));return new ArrayList<>(out);}
    public static boolean permits(Player p,UUID id){return bodies(p).contains(id);}
    public static void unbindBody(Player p,UUID body){var ids=bindings(p);ids.removeIf(id->{if(id.equals(body))return true;var ship=AeroRegistry.peek(id);return ship!=null&&ship.assembly!=null&&ship.assembly.members().contains(body);});save(p,ids);select(p,0);}
    static List<UUID> decode(CompoundTag tag){
        var ids=new LinkedHashSet<UUID>();var list=tag.getList("Ships",Tag.TAG_COMPOUND);
        for(int i=0;i<list.size()&&ids.size()<MAX_SHIPS;i++)if(list.getCompound(i).hasUUID("Id"))ids.add(list.getCompound(i).getUUID("Id"));
        return new ArrayList<>(ids);
    }
    public static void save(Player p,List<UUID> ids){
        var tag=data(p).copy();var list=new ListTag();
        for(UUID id:new LinkedHashSet<>(ids.stream().map(PlannerPlayerData::assemblyId).toList())){if(list.size()>=MAX_SHIPS)break;var t=new CompoundTag();t.putUUID("Id",id);list.add(t);}
        tag.put("Ships",list);var selected=tag.getCompound("SelectedWings").copy();var keep=decode(tag).stream().map(UUID::toString).collect(java.util.stream.Collectors.toSet());for(var k:new HashSet<>(selected.getAllKeys()))if(!keep.contains(k)&&!keepSelection(p,k,decode(tag)))selected.remove(k);tag.put("SelectedWings",selected);p.getPersistentData().put(KEY,tag);
    }
    private static boolean keepSelection(Player p,String key,List<UUID> bindings){try{UUID id=UUID.fromString(key);for(var bound:bindings){var ship=AeroRegistry.peek(bound);if(ship!=null&&ship.assembly!=null&&ship.assembly.members().contains(id))return true;}}catch(IllegalArgumentException ignored){}return false;}
    public static int selected(Player p){var ids=assemblies(p);var tag=data(p);if(tag.hasUUID("SelectedBody")){int index=ids.indexOf(assemblyId(tag.getUUID("SelectedBody")));if(index>=0)return index;}return ids.isEmpty()?0:Math.floorMod(tag.getInt("Selected"),ids.size());}
    public static void select(Player p,int index){var t=data(p).copy();t.putInt("Selected",index);var ids=assemblies(p);if(!ids.isEmpty())t.putUUID("SelectedBody",ids.get(Math.floorMod(index,ids.size())));else t.remove("SelectedBody");p.getPersistentData().put(KEY,t);}
    public static void copy(Player original,Player replacement){replacement.getPersistentData().put(KEY,data(original).copy());}
    public static boolean migrate(Player p,ItemStack stack){
        if(p.level().isClientSide()||!(stack.getItem() instanceof WingPlannerItem))return false;
        var old=WingPlannerItem.read(stack);if(!old.contains("Ships",Tag.TAG_LIST))return false;
        var legacy=decode(old);var tag=data(p).copy();var imported=tag.getList("Imported",Tag.TAG_STRING);
        String token=UUID.nameUUIDFromBytes(legacy.toString().getBytes(StandardCharsets.UTF_8)).toString();
        boolean seen=false;for(var e:imported)if(e.getAsString().equals(token))seen=true;
        if(!seen){
            var ids=bindings(p);var combined=new LinkedHashSet<>(ids);combined.addAll(legacy);
            if(combined.size()>MAX_SHIPS){p.displayClientMessage(net.minecraft.network.chat.Component.literal("§e旧工具绑定尚未全部导入，请先解绑部分船后再次使用"),true);return false;}
            for(var id:legacy)if(!ids.contains(id))ids.add(id);
            save(p,ids);tag=data(p).copy();
            if(imported.size()<256){imported.add(StringTag.valueOf(token));tag.put("Imported",imported);}
            p.getPersistentData().put(KEY,tag);
            if(!legacy.isEmpty()){var id=legacy.get(Math.floorMod(old.getInt("Selected"),legacy.size()));select(p,Math.max(0,ids.indexOf(id)));}
        }
        old.remove("Ships");old.remove("Selected");WingPlannerItem.write(stack,old);p.getInventory().setChanged();return true;
    }
    public static void sync(Player p){
        if(p instanceof net.minecraft.server.level.ServerPlayer server&&server.connection!=null)
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(server,new PlannerPayloads.Bindings(assemblies(p),selected(p)));
    }
    public static void receive(Player p,List<UUID> ids,int selected){if(p!=null&&p.level().isClientSide()){CLIENT_BODIES.put(p,List.copyOf(ids));select(p,selected);}}
}
