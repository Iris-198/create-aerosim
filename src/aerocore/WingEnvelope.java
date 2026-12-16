// SPDX-License-Identifier: MPL-2.0

package aerocore;

import aerocore.skin.Mesh;

/** 与翼型极曲线独立的局部厚度蒙皮，复制网格防止显示编辑改变物理输入。 */
public final class WingEnvelope {
    private final Mesh mesh;
    public WingEnvelope(Mesh source){mesh=copy(source);}
    public Mesh mesh(){return copy(mesh);}
    private static Mesh copy(Mesh source){var next=new Mesh();next.append(source);return next;}
}
