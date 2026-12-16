// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.Condensation;
import aerocore.MachCloud;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
import net.minecraft.resources.ResourceLocation;

public final class AeroOverlayPayloads {
   public static final int MAX_BLOB = 524288;
   public static final int DEFAULT_COLOR = 1077460180;

   private AeroOverlayPayloads() {
   }

   private static ResourceLocation id(String name) {
      return ResourceLocation.fromNamespaceAndPath("aerodynamics", name);
   }

   public static record Color(int containerId, int argb, boolean edge) implements CustomPacketPayload {
      public static final Type<AeroOverlayPayloads.Color> TYPE = new Type(AeroOverlayPayloads.id("skin_color"));
      public static final StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.Color> CODEC = new StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.Color>() {
         public AeroOverlayPayloads.Color decode(FriendlyByteBuf b) {
            return new AeroOverlayPayloads.Color(b.readVarInt(), b.readInt(), b.readBoolean());
         }

         public void encode(FriendlyByteBuf b, AeroOverlayPayloads.Color p) {
            b.writeVarInt(p.containerId);
            b.writeInt(p.argb);
            b.writeBoolean(p.edge);
         }
      };

      public Type<AeroOverlayPayloads.Color> type() {
         return TYPE;
      }
   }

   public static record GogglesColor(int containerId, int argb, boolean edge, boolean goggles) implements CustomPacketPayload {
      public static final Type<AeroOverlayPayloads.GogglesColor> TYPE = new Type(AeroOverlayPayloads.id("goggles_color"));
      public static final StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.GogglesColor> CODEC = new StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.GogglesColor>() {
         public AeroOverlayPayloads.GogglesColor decode(FriendlyByteBuf b) {
            return new AeroOverlayPayloads.GogglesColor(b.readVarInt(), b.readInt(), b.readBoolean(), b.readBoolean());
         }

         public void encode(FriendlyByteBuf b, AeroOverlayPayloads.GogglesColor p) {
            b.writeVarInt(p.containerId);
            b.writeInt(p.argb);
            b.writeBoolean(p.edge);
            b.writeBoolean(p.goggles);
         }
      };

      public Type<AeroOverlayPayloads.GogglesColor> type() {
         return TYPE;
      }
   }

   /** Static wing skin is sent separately from the hull so it can be tinted differently. */
   public static record WingSkin(ResourceLocation dimension, UUID ship, byte[] blob) implements CustomPacketPayload {
      public static final Type<WingSkin> TYPE = new Type<>(AeroOverlayPayloads.id("skin_wing"));
      public static final StreamCodec<FriendlyByteBuf, WingSkin> CODEC = new StreamCodec<FriendlyByteBuf, WingSkin>() {
         public WingSkin decode(FriendlyByteBuf b) {
            return new WingSkin(b.readResourceLocation(), b.readUUID(), b.readByteArray(524288));
         }

         public void encode(FriendlyByteBuf b, WingSkin p) {
            if (p.blob.length > 524288) throw new IllegalArgumentException("wing skin too large");
            b.writeResourceLocation(p.dimension);
            b.writeUUID(p.ship);
            b.writeByteArray(p.blob);
         }
      };

      public Type<WingSkin> type() {
         return TYPE;
      }
   }

   /** Independent sub-body skins; the client resolves each body's live pose from its UUID. */
   public static record BodySkin(ResourceLocation dimension, UUID ship, List<BodyFrame> bodies) implements CustomPacketPayload {
      public static final Type<BodySkin> TYPE = new Type<>(AeroOverlayPayloads.id("skin_bodies"));
      public static final StreamCodec<FriendlyByteBuf, BodySkin> CODEC = new StreamCodec<FriendlyByteBuf, BodySkin>() {
         public BodySkin decode(FriendlyByteBuf b) {
            ResourceLocation dim = b.readResourceLocation();
            UUID ship = b.readUUID();
            int n = b.readVarInt();
            if (n < 0 || n > 64) throw new IllegalArgumentException("too many sub-bodies");
            ArrayList<BodyFrame> list = new ArrayList<>();
            for (int i = 0; i < n; i++) {
               long msb = b.readLong(), lsb = b.readLong();
               byte[] blob = b.readByteArray(524288);
               list.add(new BodyFrame(new UUID(msb, lsb), blob, b.readInt()));
            }
            return new BodySkin(dim, ship, List.copyOf(list));
         }
         public void encode(FriendlyByteBuf b, BodySkin p) {
            if (p.bodies.size() > 64) throw new IllegalArgumentException("too many sub-bodies");
            b.writeResourceLocation(p.dimension());
            b.writeUUID(p.ship);
            b.writeVarInt(p.bodies.size());
            for (BodyFrame f : p.bodies) {
               if (f.blob().length > 524288) throw new IllegalArgumentException("invalid body skin");
               b.writeLong(f.bodyId().getMostSignificantBits());
               b.writeLong(f.bodyId().getLeastSignificantBits());
               b.writeByteArray(f.blob());
               b.writeInt(f.color());
            }
         }
      };
      public Type<BodySkin> type() { return TYPE; }
   }

   public static record BodyFrame(UUID bodyId, byte[] blob, int color) { }

   /** Per-body block-surface outline for the sub-body planner (world-space AABB + mode). */
   public static record MeshData(ResourceLocation dimension, UUID ship, byte[] blob) implements CustomPacketPayload {
      public static final Type<AeroOverlayPayloads.MeshData> TYPE = new Type(AeroOverlayPayloads.id("skin_mesh"));
      public static final StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.MeshData> CODEC = new StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.MeshData>() {
         public AeroOverlayPayloads.MeshData decode(FriendlyByteBuf b) {
            return new AeroOverlayPayloads.MeshData(b.readResourceLocation(), b.readUUID(), b.readByteArray(524288));
         }

         public void encode(FriendlyByteBuf b, AeroOverlayPayloads.MeshData p) {
            if (p.blob.length > 524288) {
               throw new IllegalArgumentException("skin too large");
            } else {
               b.writeResourceLocation(p.dimension);
               b.writeUUID(p.ship);
               b.writeByteArray(p.blob);
            }
         }
      };

      public Type<AeroOverlayPayloads.MeshData> type() {
         return TYPE;
      }
   }

   public static record OpenPlanner() implements CustomPacketPayload {
      public static final Type<AeroOverlayPayloads.OpenPlanner> TYPE = new Type(AeroOverlayPayloads.id("open_wing_planner"));
      public static final StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.OpenPlanner> CODEC = new StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.OpenPlanner>() {
         public AeroOverlayPayloads.OpenPlanner decode(FriendlyByteBuf b) {
            return new AeroOverlayPayloads.OpenPlanner();
         }

         public void encode(FriendlyByteBuf b, AeroOverlayPayloads.OpenPlanner p) {
         }
      };

      public Type<AeroOverlayPayloads.OpenPlanner> type() {
         return TYPE;
      }
   }

   public static record PublicMach(ResourceLocation dimension, UUID ship, MachCloud.Descriptor cloud, Condensation.Definition volume)
      implements CustomPacketPayload {
      public static final Type<AeroOverlayPayloads.PublicMach> TYPE = new Type(AeroOverlayPayloads.id("public_mach"));
      public static final StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.PublicMach> CODEC = new StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.PublicMach>() {
         public AeroOverlayPayloads.PublicMach decode(FriendlyByteBuf b) {
            ResourceLocation dimension = b.readResourceLocation();
            UUID ship = b.readUUID();
            MachCloud.Descriptor cloud = null;
            if (b.readBoolean()) {
               cloud = new MachCloud.Descriptor(
                  b.readDouble(),
                  b.readDouble(),
                  b.readDouble(),
                  b.readDouble(),
                  b.readDouble(),
                  b.readDouble(),
                  b.readDouble(),
                  b.readDouble(),
                  b.readDouble()
               );
            }

            return new AeroOverlayPayloads.PublicMach(dimension, ship, cloud, CloudCodec.read(b));
         }

         public void encode(FriendlyByteBuf b, AeroOverlayPayloads.PublicMach p) {
            b.writeResourceLocation(p.dimension);
            b.writeUUID(p.ship);
            MachCloud.Descriptor d = p.cloud;
            b.writeBoolean(d != null);
            if (d != null) {
               b.writeDouble(d.ax());
               b.writeDouble(d.ay());
               b.writeDouble(d.az());
               b.writeDouble(d.dx());
               b.writeDouble(d.dy());
               b.writeDouble(d.dz());
               b.writeDouble(d.radius());
               b.writeDouble(d.length());
               b.writeDouble(d.radiusV());
            }

            CloudCodec.write(b, p.volume);
         }
      };

      public PublicMach(ResourceLocation dimension, UUID ship, MachCloud.Descriptor cloud) {
         this(dimension, ship, cloud, null);
      }

      public Type<AeroOverlayPayloads.PublicMach> type() {
         return TYPE;
      }
   }

   public static record State(
      ResourceLocation dimension,
      UUID ship,
      boolean visible,
      int color,
      int edgeColor,
      boolean edges,
      boolean centers,
      boolean axes,
      boolean forces,
      double forceX,
      double forceY,
      double forceZ,
      boolean massValid,
      double cgX,
      double cgY,
      double cgZ,
      boolean focusValid,
      double acX,
      double acY,
      double acZ,
      double forwardX,
      double forwardZ,
      int axisUp,
      boolean leftHanded,
      int wingColor,
      double[] bodyBasis,
      boolean equivalent
   ) implements CustomPacketPayload {
      public static final Type<AeroOverlayPayloads.State> TYPE = new Type(AeroOverlayPayloads.id("skin_state"));
      public static final StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.State> CODEC = new StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.State>() {
         public AeroOverlayPayloads.State decode(FriendlyByteBuf b) {
            return new AeroOverlayPayloads.State(
               b.readResourceLocation(),
               b.readUUID(),
               b.readBoolean(),
               b.readInt(),
               b.readInt(),
               b.readBoolean(),
               b.readBoolean(),
               b.readBoolean(),
               b.readBoolean(),
               b.readDouble(),
               b.readDouble(),
               b.readDouble(),
               b.readBoolean(),
               b.readDouble(),
               b.readDouble(),
               b.readDouble(),
               b.readBoolean(),
               b.readDouble(),
               b.readDouble(),
               b.readDouble(),
               b.readDouble(),
               b.readDouble(),
               b.readInt(),
               b.readBoolean(),
               b.readInt(),readBasis(b),b.readBoolean()
            );
         }

         public void encode(FriendlyByteBuf b, AeroOverlayPayloads.State p) {
            b.writeResourceLocation(p.dimension);
            b.writeUUID(p.ship);
            b.writeBoolean(p.visible);
            b.writeInt(p.color);
            b.writeInt(p.edgeColor);
            b.writeBoolean(p.edges);
            b.writeBoolean(p.centers);
            b.writeBoolean(p.axes);
            b.writeBoolean(p.forces);
            b.writeDouble(p.forceX);
            b.writeDouble(p.forceY);
            b.writeDouble(p.forceZ);
            b.writeBoolean(p.massValid);
            b.writeDouble(p.cgX);
            b.writeDouble(p.cgY);
            b.writeDouble(p.cgZ);
            b.writeBoolean(p.focusValid);
            b.writeDouble(p.acX);
            b.writeDouble(p.acY);
            b.writeDouble(p.acZ);
            b.writeDouble(p.forwardX);
            b.writeDouble(p.forwardZ);
            b.writeInt(p.axisUp);
            b.writeBoolean(p.leftHanded);
            b.writeInt(p.wingColor);if(p.bodyBasis.length!=0&&p.bodyBasis.length!=9)throw new IllegalArgumentException("body basis length");b.writeBoolean(p.bodyBasis.length==9);for(double value:p.bodyBasis){if(!Double.isFinite(value))throw new IllegalArgumentException("body basis finite");b.writeDouble(value);}b.writeBoolean(p.equivalent);
         }
      };

      private static double[] readBasis(FriendlyByteBuf b){if(!b.readBoolean())return new double[0];double[] out=new double[9];for(int i=0;i<9;i++){out[i]=b.readDouble();if(!Double.isFinite(out[i])||Math.abs(out[i])>1.001)throw new IllegalArgumentException("invalid body basis");}for(int axis=0;axis<3;axis++){double n=0;for(int k=0;k<3;k++)n+=out[axis*3+k]*out[axis*3+k];if(n<.98||n>1.02)throw new IllegalArgumentException("invalid basis length");for(int other=0;other<axis;other++){double d=0;for(int k=0;k<3;k++)d+=out[axis*3+k]*out[other*3+k];if(Math.abs(d)>.02)throw new IllegalArgumentException("nonorthogonal basis");}}return out;}
      public State(ResourceLocation dimension,UUID ship,boolean visible,int color,int edgeColor,boolean edges,boolean centers,boolean axes,boolean forces,double fx,double fy,double fz,boolean massValid,double cgX,double cgY,double cgZ,boolean focusValid,double acX,double acY,double acZ,double forwardX,double forwardZ,int axisUp,boolean leftHanded,int wingColor){this(dimension,ship,visible,color,edgeColor,edges,centers,axes,forces,fx,fy,fz,massValid,cgX,cgY,cgZ,focusValid,acX,acY,acZ,forwardX,forwardZ,axisUp,leftHanded,wingColor,new double[0],false);}
      public State(ResourceLocation dimension,UUID ship,boolean visible,int color,int edgeColor,boolean edges,boolean centers,boolean axes,boolean forces,double fx,double fy,double fz,boolean massValid,double cgX,double cgY,double cgZ,boolean focusValid,double acX,double acY,double acZ,double forwardX,double forwardZ,int axisUp,boolean leftHanded) {
         this(dimension,ship,visible,color,edgeColor,edges,centers,axes,forces,fx,fy,fz,massValid,cgX,cgY,cgZ,focusValid,acX,acY,acZ,forwardX,forwardZ,axisUp,leftHanded,visible?0x5A8FE6EF:0);
      }

      public State(
         ResourceLocation dimension,
         UUID ship,
         boolean visible,
         int color,
         int edgeColor,
         boolean edges,
         boolean centers,
         boolean axes,
         boolean forces,
         double fx,
         double fy,
         double fz,
         boolean massValid,
         double cgX,
         double cgY,
         double cgZ,
         boolean focusValid,
         double acX,
         double acY,
         double acZ
      ) {
         this(
            dimension,
            ship,
            visible,
            color,
            edgeColor,
            edges,
            centers,
            axes,
            forces,
            fx,
            fy,
            fz,
            massValid,
            cgX,
            cgY,
            cgZ,
            focusValid,
            acX,
            acY,
            acZ,
            1.0,
            0.0,
            1,
            false,
            0
         );
      }

      @Override public boolean equals(Object object){if(this==object)return true;if(!(object instanceof AeroOverlayPayloads.State other))return false;return dimension.equals(other.dimension)&&ship.equals(other.ship)&&visible==other.visible&&color==other.color&&edgeColor==other.edgeColor&&edges==other.edges&&centers==other.centers&&axes==other.axes&&forces==other.forces&&Double.compare(forceX,other.forceX)==0&&Double.compare(forceY,other.forceY)==0&&Double.compare(forceZ,other.forceZ)==0&&massValid==other.massValid&&Double.compare(cgX,other.cgX)==0&&Double.compare(cgY,other.cgY)==0&&Double.compare(cgZ,other.cgZ)==0&&focusValid==other.focusValid&&Double.compare(acX,other.acX)==0&&Double.compare(acY,other.acY)==0&&Double.compare(acZ,other.acZ)==0&&Double.compare(forwardX,other.forwardX)==0&&Double.compare(forwardZ,other.forwardZ)==0&&axisUp==other.axisUp&&leftHanded==other.leftHanded&&wingColor==other.wingColor&&equivalent==other.equivalent&&java.util.Arrays.equals(bodyBasis,other.bodyBasis);}
      @Override public int hashCode(){int h=java.util.Objects.hash(dimension,ship,visible,color,edgeColor,edges,centers,axes,forces,forceX,forceY,forceZ,massValid,cgX,cgY,cgZ,focusValid,acX,acY,acZ,forwardX,forwardZ,axisUp,leftHanded,wingColor,equivalent);return 31*h+java.util.Arrays.hashCode(bodyBasis);}
      public Type<AeroOverlayPayloads.State> type() {
         return TYPE;
      }

      public static AeroOverlayPayloads.State hidden(ResourceLocation dimension, UUID ship) {
         return new AeroOverlayPayloads.State(
            dimension, ship, false, 0, 0, false, false, false, false, 0.0, 0.0, 0.0, false, 0.0, 0.0, 0.0, false, 0.0, 0.0, 0.0
         );
      }
   }

   public static record WingFrame(byte[] blob,double[] pose,long generation) {
      public WingFrame(byte[] blob,double[] pose){this(blob,pose,0);}
   }

   public static record WingMotion(ResourceLocation dimension, UUID ship, List<AeroOverlayPayloads.WingFrame> frames) implements CustomPacketPayload {
      public static final Type<AeroOverlayPayloads.WingMotion> TYPE = new Type(AeroOverlayPayloads.id("wing_motion"));
      public static final StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.WingMotion> CODEC = new StreamCodec<FriendlyByteBuf, AeroOverlayPayloads.WingMotion>() {
         public AeroOverlayPayloads.WingMotion decode(FriendlyByteBuf b) {
            ResourceLocation dimension = b.readResourceLocation();
            UUID id = b.readUUID();
            int count = b.readVarInt();
            if (count >= 0 && count <= 128) {
               ArrayList<AeroOverlayPayloads.WingFrame> frames = new ArrayList<>();

               for (int i = 0; i < count; i++) {
                  long generation=b.readLong();
                  byte[] mesh = b.readByteArray(65536);
                  double[] pose = new double[13];

                  for (int j = 0; j < 13; j++) {
                     pose[j] = b.readDouble();
                     if (!Double.isFinite(pose[j])) {
                        throw new IllegalArgumentException("invalid wing pose");
                     }
                  }

                  frames.add(new AeroOverlayPayloads.WingFrame(mesh,pose,generation));
               }

               return new AeroOverlayPayloads.WingMotion(dimension, id, List.copyOf(frames));
            } else {
               throw new IllegalArgumentException("too many moving wings");
            }
         }

         public void encode(FriendlyByteBuf b, AeroOverlayPayloads.WingMotion p) {
            if (p.frames.size() > 128) {
               throw new IllegalArgumentException("too many moving wings");
            } else {
               b.writeResourceLocation(p.dimension);
               b.writeUUID(p.ship);
               b.writeVarInt(p.frames.size());

               for (AeroOverlayPayloads.WingFrame frame : p.frames) {
                  if (frame.blob.length > 65536 || frame.pose.length != 13) {
                     throw new IllegalArgumentException("invalid wing frame");
                  }

                  b.writeLong(frame.generation);
                  b.writeByteArray(frame.blob);

                  for (double value : frame.pose) {
                     if (!Double.isFinite(value)) {
                        throw new IllegalArgumentException("invalid wing pose");
                     }

                     b.writeDouble(value);
                  }
               }
            }
         }
      };

      public Type<AeroOverlayPayloads.WingMotion> type() {
         return TYPE;
      }
   }
}
