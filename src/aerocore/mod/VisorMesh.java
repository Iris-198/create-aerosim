// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.io.*;

/**
 * Validated pixel visor inspired by the supplied reference. Positions are head-local pixels.
 *
 * Each vertex is 10 floats: position(3), uv(2), normal(3), fullbright(1), part(1).
 * {@code part==1} marks structural pieces (ear hooks and their supports) that stay worn
 * even when aerodynamics is off; {@code part==0} is the lens and data overlay.
 */
public final class VisorMesh {
    private static final int STRIDE=10;
    public static final int PART_LENS=0,PART_STRUCTURE=1;
    private static final VisorMesh INSTANCE=load();private final float[] vertices;private final int[] triangles;
    private VisorMesh(float[] vertices,int[] triangles){this.vertices=vertices;this.triangles=triangles;}
    public static VisorMesh get(){return INSTANCE;}
    private static final double HALF_WIDTH=width();
    private static double width(){double width=0;for(int i=0;i<INSTANCE.vertexCount();i++)if(INSTANCE.part(i)!=PART_STRUCTURE)width=Math.max(width,Math.abs(INSTANCE.vertex(i,0)));return width;}
    public static double lensHalfWidth(){return HALF_WIDTH;}
    public int vertexCount(){return vertices.length/STRIDE;}public int triangleCount(){return triangles.length/3;}
    public int quadCount(){return triangleCount()/2;}
    public int quadIndex(int quad,int corner){return corner<3?index(quad*2,corner):index(quad*2+1,2);}
    public float vertex(int index,int component){return vertices[index*STRIDE+component];}
    public int part(int index){return Math.round(vertices[index*STRIDE+9]);}
    /** True when every corner of the quad belongs to the structural ear pieces. */
    public boolean structuralQuad(int quad){for(int corner=0;corner<4;corner++)if(part(quadIndex(quad,corner))!=PART_STRUCTURE)return false;return true;}
    public int index(int triangle,int corner){return triangles[triangle*3+corner];}
    private static VisorMesh load(){
        try(var raw=VisorMesh.class.getResourceAsStream("/assets/aerodynamics/models/item/aero_goggles.mesh")){
            if(raw==null)throw new IOException("missing visor mesh");var in=new DataInputStream(new BufferedInputStream(raw));
            if(in.readInt()!=0x56495332)throw new IOException("invalid visor mesh header");int count=in.readInt(),faces=in.readInt();
            if(count<3||count>32768||faces<1||faces>32768)throw new IOException("visor mesh budget exceeded");float[] vertices=new float[count*STRIDE];
            for(int i=0;i<vertices.length;i++){float v=in.readFloat();if(!Float.isFinite(v)||Math.abs(v)>64)throw new IOException("invalid visor vertex");vertices[i]=v;}
            int[] triangles=new int[faces*3];for(int i=0;i<triangles.length;i++){int index=in.readInt();if(index<0||index>=count)throw new IOException("invalid visor index");triangles[i]=index;}
            if(faces%2!=0)throw new IOException("unpaired visor triangles");for(int i=0;i<triangles.length;i+=6)if(triangles[i]!=triangles[i+3]||triangles[i+2]!=triangles[i+4])throw new IOException("invalid quad pairing");
            if(in.read()!=-1)throw new IOException("trailing visor data");return new VisorMesh(vertices,triangles);
        }catch(IOException e){throw new IllegalStateException("Unable to read supplied visor model",e);}
    }
}
