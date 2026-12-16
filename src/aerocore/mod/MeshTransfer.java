// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;
import aerocore.skin.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
/** Precomputed 512-panel packets. Client commits only a complete validated generation. */
public final class MeshTransfer {
 public static final int BLOCK=512,MAX_PARTS=16;
 private record Split(long generation,List<byte[]> blobs){}
 private record VertexKey(double x,double y,double z){}
 private static final Map<byte[],Split> CACHE=Collections.synchronizedMap(new WeakHashMap<>());
 private static final AtomicLong serial=new AtomicLong();
 private record Key(ResourceLocation dimension,UUID ship,int kind){}
 private record Pending(Key key,Split split,int next){Pending advance(){return new Pending(key,split,next+1);}}
 private static final Map<UUID,LinkedHashMap<Key,Pending>> SEND=new HashMap<>();
 public record Chunk(ResourceLocation dimension,UUID ship,int kind,long generation,int index,int total,byte[] blob) implements CustomPacketPayload {
  public static final Type<Chunk> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("aerodynamics","mesh_chunk"));
  public static final StreamCodec<FriendlyByteBuf,Chunk> CODEC=new StreamCodec<>(){
   public Chunk decode(FriendlyByteBuf b){return checked(new Chunk(b.readResourceLocation(),b.readUUID(),b.readVarInt(),b.readLong(),b.readVarInt(),b.readVarInt(),b.readByteArray(60000)));}
   public void encode(FriendlyByteBuf b,Chunk p){checked(p);b.writeResourceLocation(p.dimension);b.writeUUID(p.ship);b.writeVarInt(p.kind);b.writeLong(p.generation);b.writeVarInt(p.index);b.writeVarInt(p.total);b.writeByteArray(p.blob);}
  };
  static Chunk checked(Chunk p){if(p.kind<0||p.kind>1025||p.index<0||p.total<1||p.total>MAX_PARTS||p.index>=p.total||p.blob.length>60000)throw new IllegalArgumentException("invalid mesh chunk");return p;}
  public Type<Chunk> type(){return TYPE;}
 }
 private record Triangle(int a,int b,int c){}
 private static Mesh canonical(Mesh m){var out=new Mesh();var paired=new HashMap<Triangle,Integer>();for(int i=0;i<m.vCount;i++)out.addVertex(m.px[i],m.py[i],m.pz[i]);for(int i=0;i<m.qCount;i++){int q=4*i,a=m.quad[q],b=m.quad[q+1],c=m.quad[q+2],d=m.quad[q+3];out.addQuad(a,b,c,d);paired.merge(new Triangle(a,b,c),1,Integer::sum);paired.merge(new Triangle(a,c,d),1,Integer::sum);}for(int i=0;i<m.tCount;i++){int t=3*i;var key=new Triangle(m.tri[t],m.tri[t+1],m.tri[t+2]);int n=paired.getOrDefault(key,0);if(n>0)paired.put(key,n-1);else out.addTri(key.a,key.b,key.c);}return out;}
 public static void prepare(byte[] blob){if(blob==null||CACHE.containsKey(blob))return;var mesh=canonical(SkinCodec.decode(blob));int count=mesh.tCount-mesh.qCount;if(count>8000)throw new IllegalArgumentException("mesh exceeds 8000 panels");var chunks=new ArrayList<byte[]>();var vertexIndex=new HashMap<VertexKey,Integer>();for(int v=0;v<mesh.vCount;v++)vertexIndex.put(new VertexKey(mesh.px[v],mesh.py[v],mesh.pz[v]),v);
  for(int first=0;first<Math.max(1,count);first+=BLOCK){double[] selected=new double[count];Arrays.fill(selected,first,Math.min(count,first+BLOCK),1);var chunk=IslandGeometry.select(mesh,selected);byte[] part=SkinCodec.encode(chunk);
   var header=java.nio.ByteBuffer.wrap(blob);double ox=header.getDouble(16),oy=header.getDouble(24),oz=header.getDouble(32);var bytes=java.nio.ByteBuffer.wrap(part);bytes.putDouble(16,ox);bytes.putDouble(24,oy);bytes.putDouble(32,oz);for(int v=0;v<chunk.vCount;v++){int source=vertexIndex.get(new VertexKey(chunk.px[v],chunk.py[v],chunk.pz[v]));for(int axis=0;axis<3;axis++)bytes.putLong(48+24*v+8*axis,header.getLong(48+24*source+8*axis));}if(part.length>60000)throw new IllegalArgumentException("512 panel packet exceeds transport limit");chunks.add(part);}
  CACHE.put(blob,new Split(serial.incrementAndGet(),List.copyOf(chunks)));
 }
 public static long generation(byte[] blob){var split=CACHE.get(blob);return split==null?0:split.generation;}
 public static void send(ServerPlayer player,ResourceLocation dimension,UUID ship,int kind,byte[] blob){if(blob==null)return;var split=CACHE.get(blob);if(split==null)throw new IllegalStateException("mesh was not prepared by fit worker");var key=new Key(dimension,ship,kind);SEND.computeIfAbsent(player.getUUID(),k->new LinkedHashMap<>()).put(key,new Pending(key,split,0));}
 public static void tick(MinecraftServer server){var it=SEND.entrySet().iterator();while(it.hasNext()){var e=it.next();var player=server.getPlayerList().getPlayer(e.getKey());if(player==null){it.remove();continue;}var queue=e.getValue();for(int budget=0;budget<2&&!queue.isEmpty();budget++){var cursor=queue.entrySet().iterator();var entry=cursor.next();var p=entry.getValue();cursor.remove();if(!player.level().dimension().location().equals(p.key.dimension))continue;PacketDistributor.sendToPlayer(player,new Chunk(p.key.dimension,p.key.ship,p.key.kind,p.split.generation,p.next,p.split.blobs.size(),p.split.blobs.get(p.next)));if(p.next+1<p.split.blobs.size())queue.put(p.key,p.advance());}if(queue.isEmpty())it.remove();}}
 public static void forget(UUID player){SEND.remove(player);}public static void clear(){SEND.clear();CACHE.clear();}
 static void forget(UUID player,UUID ship){var queue=SEND.get(player);if(queue!=null)queue.keySet().removeIf(key->key.ship.equals(ship));}
 /** Deduplicates vertices across chunk boundaries to preserve the original closed topology. */
 static Mesh assemble(Mesh[] pieces){var out=new Mesh();record Vertex(double x,double y,double z){}var vertices=new HashMap<Vertex,Integer>();for(var m:pieces){int[] map=new int[m.vCount];for(int i=0;i<m.vCount;i++){var key=new Vertex(m.px[i],m.py[i],m.pz[i]);Integer v=vertices.get(key);if(v==null){v=out.vCount;vertices.put(key,v);out.addVertex(key.x,key.y,key.z);}map[i]=v;}for(int i=0;i<m.qCount;i++){int a=4*i;out.addQuad(map[m.quad[a]],map[m.quad[a+1]],map[m.quad[a+2]],map[m.quad[a+3]]);}for(int i=2*m.qCount;i<m.tCount;i++){int a=3*i;out.addTri(map[m.tri[a]],map[m.tri[a+1]],map[m.tri[a+2]]);}}return out;}
 public static final class Receiver {
  private record Channel(ResourceLocation dimension,UUID ship,int kind){}
  private static final class Build{final long generation,started=System.nanoTime();final Mesh[] pieces;int count,panels;Build(long g,int n){generation=g;pieces=new Mesh[n];}}
  private final Map<Channel,Build> pending=new LinkedHashMap<>();private final Map<Channel,Long> completed=new HashMap<>();
  public Mesh accept(Chunk chunk){Chunk.checked(chunk);var key=new Channel(chunk.dimension,chunk.ship,chunk.kind);if(chunk.generation<=completed.getOrDefault(key,-1L))return null;pending.values().removeIf(b->System.nanoTime()-b.started>30000000000L);var b=pending.get(key);if(b==null||chunk.generation>b.generation){if(pending.size()>=256)pending.remove(pending.keySet().iterator().next());b=new Build(chunk.generation,chunk.total);pending.put(key,b);}if(chunk.generation!=b.generation||b.pieces.length!=chunk.total)return null;
   if(b.pieces[chunk.index]==null){var m=SkinCodec.decode(chunk.blob);int panels=m.tCount-m.qCount;if(panels>BLOCK||b.panels+panels>8000)throw new IllegalArgumentException("invalid chunk panel count");b.panels+=panels;b.pieces[chunk.index]=m;b.count++;}
   if(b.count!=b.pieces.length)return null;var mesh=assemble(b.pieces);pending.remove(key);if(completed.size()>4096)completed.clear();completed.put(key,chunk.generation);return mesh;
  }
  /** A hidden overlay releases its meshes, so the same frozen generation must be receivable again. */
  public void forget(ResourceLocation dimension,UUID ship){
   pending.keySet().removeIf(k->k.dimension.equals(dimension)&&k.ship.equals(ship));
   completed.keySet().removeIf(k->k.dimension.equals(dimension)&&k.ship.equals(ship));
  }
  public void clear(){pending.clear();completed.clear();}
 }
}
