// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.VisorAnimation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** Shares the item mesh and material palettes, with the worn lens retracting into its ear supports. */
public final class AeroGogglesModel extends HumanoidModel<LivingEntity> {
    public static final ModelLayerLocation LAYER = new ModelLayerLocation(ResourceLocation.fromNamespaceAndPath("aerodynamics","goggles"),"main");
    public static final ResourceLocation TEXTURE = AeroGogglesItem.ORANGE_ARMOR;
    private static final float FIT_SCALE = 1.14f;
    private static final float FIT_CENTER_Y = -4.5f/16f;
    private static final Map<LivingEntity,VisorAnimation> ANIMATIONS = Collections.synchronizedMap(new WeakHashMap<>());
    private double deployment = 1;
    private double verticalOffset;
    private ResourceLocation texture = TEXTURE;

    public AeroGogglesModel(ModelPart root) { super(root); }

    public static LayerDefinition layer() {
        var mesh = new MeshDefinition();
        for (String name : new String[]{"head","hat","body","right_arm","left_arm","right_leg","left_leg"})
            mesh.getRoot().addOrReplaceChild(name,CubeListBuilder.create(),PartPose.ZERO);
        return LayerDefinition.create(mesh,16,16);
    }

    public void setDeployed(boolean enabled) { deployment = enabled ? 1 : 0; }

    public void prepareWorn(LivingEntity entity,float partial) {
        prepareWorn(entity,entity.getItemBySlot(EquipmentSlot.HEAD),partial);
    }

    public void prepareWorn(LivingEntity entity,ItemStack stack,float partial) {
        prepare(entity,stack,(entity.tickCount+partial)/20.0);
    }

    @Override public void setupAnim(LivingEntity entity,float limbSwing,float limbSwingAmount,float ageInTicks,float netHeadYaw,float headPitch) {
        super.setupAnim(entity,limbSwing,limbSwingAmount,ageInTicks,netHeadYaw,headPitch);
        prepare(entity,entity.getItemBySlot(EquipmentSlot.HEAD),ageInTicks/20.0);
    }

    private void prepare(LivingEntity entity,ItemStack stack,double time) {
        texture = AeroGogglesItem.armorTexture(stack);
        verticalOffset = AeroGogglesItem.verticalOffset(stack);
        boolean deployed = AeroVisorState.deployed(entity);
        var state = ANIMATIONS.computeIfAbsent(entity,e -> new VisorAnimation(deployed,time));
        deployment = state.update(deployed,time);
    }

    @Override public void renderToBuffer(PoseStack pose,VertexConsumer supplied,int light,int overlay,int colour) {
        var mc = Minecraft.getInstance();
        var consumer = mc==null ? supplied : mc.renderBuffers().bufferSource().getBuffer(RenderType.entityTranslucent(texture));
        renderVisorProgress(pose,consumer,light,overlay,colour,deployment);
    }

    public void renderVisor(PoseStack pose,VertexConsumer consumer,int light,int overlay,int colour) {
        renderVisor(pose,consumer,light,overlay,colour,true);
    }

    public void renderVisor(PoseStack pose,VertexConsumer consumer,int light,int overlay,int colour,boolean deployed) {
        renderVisorProgress(pose,consumer,light,overlay,colour,deployed?1:0);
    }

    public void renderAnimatedVisor(PoseStack pose,VertexConsumer consumer,int light,int overlay,int colour,double progress,double time,int seed) {
        renderVisorProgress(pose,consumer,light,overlay,colour,progress);
    }

    public void renderVisorProgress(PoseStack pose,VertexConsumer consumer,int light,int overlay,int colour,double progress) {
        if (!head.visible) return;
        pose.pushPose();
        if (young) { pose.scale(.75f,.75f,.75f); pose.translate(0,1,0); }
        head.translateAndRotate(pose);
        pose.translate(0,FIT_CENTER_Y-verticalOffset/16,0);
        pose.scale(FIT_SCALE,FIT_SCALE,FIT_SCALE);
        pose.translate(0,-FIT_CENTER_Y,0);
        var mesh = VisorMesh.get();
        float edge = (float) VisorAnimation.edge(progress,VisorMesh.lensHalfWidth());
        for (int quad=0;quad<mesh.quadCount();quad++) {
            if (VisorGeometry.oldLightOverlay(mesh,quad)) continue;
            boolean structure = mesh.structuralQuad(quad);
            if (!structure && progress<=0) continue;
            var polygon = new ArrayList<float[]>(4);
            for (int corner=0;corner<4;corner++) {
                int index = mesh.quadIndex(quad,corner);
                var vertex = new float[8];
                for (int i=0;i<vertex.length;i++) vertex[i]=mesh.vertex(index,i);
                polygon.add(vertex);
            }
            if (structure || progress>=1) emit(polygon,pose,consumer,light,overlay,colour,false,progress);
            else {
                emit(clip(polygon,edge,true),pose,consumer,light,overlay,colour,true,progress);
                emit(clip(polygon,-edge,false),pose,consumer,light,overlay,colour,true,progress);
            }
        }
        pose.popPose();
    }

    private static List<float[]> clip(List<float[]> polygon,float edge,boolean positive) {
        var result = new ArrayList<float[]>();
        for (int i=0;i<polygon.size();i++) {
            var a=polygon.get(i);
            var b=polygon.get((i+1)%polygon.size());
            float da=positive?a[0]-edge:edge-a[0],db=positive?b[0]-edge:edge-b[0];
            if (da>=0) result.add(a);
            if ((da>=0)!=(db>=0)) {
                float fraction=da/(da-db);
                var vertex=new float[a.length];
                for (int j=0;j<vertex.length;j++) vertex[j]=a[j]+fraction*(b[j]-a[j]);
                result.add(vertex);
            }
        }
        return result;
    }

    private static void emit(List<float[]> polygon,PoseStack pose,VertexConsumer consumer,int light,int overlay,int colour,
                             boolean fade,double progress) {
        if (polygon.size()==4) {
            for (var v : polygon) vertex(v,pose,consumer,light,overlay,colour,fade,progress);
        } else {
            for (int i=1;i+1<polygon.size();i++) {
                vertex(polygon.getFirst(),pose,consumer,light,overlay,colour,fade,progress);
                vertex(polygon.get(i),pose,consumer,light,overlay,colour,fade,progress);
                vertex(polygon.get(i+1),pose,consumer,light,overlay,colour,fade,progress);
                vertex(polygon.get(i+1),pose,consumer,light,overlay,colour,fade,progress);
            }
        }
    }

    private static void vertex(float[] v,PoseStack pose,VertexConsumer consumer,int light,int overlay,int colour,
                               boolean fade,double progress) {
        int alpha=colour>>>24;
        if (fade) alpha=(int)Math.round(alpha*VisorAnimation.opacity(v[0],progress,VisorMesh.lensHalfWidth()));
        consumer.addVertex(pose.last().pose(),v[0]/16,v[1]/16,v[2]/16)
            .setColor((alpha<<24)|(colour&0xffffff)).setUv(v[3],v[4]).setOverlay(overlay)
            .setLight(light).setNormal(pose.last(),v[5],v[6],v[7]);
    }
}
