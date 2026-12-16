// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.skin.Mesh;
import aerocore.skin.SkinCodec;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Server-side skin preview.
 *
 * Draws the fitted hull with particles instead of a client renderer: no packet,
 * no render event, works on any client. Sampled so a 2000-panel ship does not
 * spawn 2000 particles.
 */
public final class SkinPreview {

    private static final int MAX_POINTS = 220;

    private SkinPreview() {
    }

    public static int show(net.minecraft.server.level.ServerLevel level,
                           dev.ryanhcode.sable.sublevel.ServerSubLevel sub,
                           byte[] blob) {
        if (blob == null || blob.length == 0) {
            return 0;
        }
        var pose = sub.logicalPose();
        if (pose == null) {
            return 0;
        }
        Mesh mesh;
        try {
            mesh = SkinCodec.decode(blob);
        } catch (RuntimeException e) {
            Aerodynamics.LOGGER.warn("skin preview: bad blob", e);
            return 0;
        }
        if (mesh.tCount == 0) {
            return 0;
        }

        int step = Math.max(1, mesh.tCount / MAX_POINTS);
        int shown = 0;
        org.joml.Vector3d p = new org.joml.Vector3d();
        for (int t = 0; t < mesh.tCount; t += step) {
            int a = mesh.tri[t * 3], b = mesh.tri[t * 3 + 1], c = mesh.tri[t * 3 + 2];
            p.set((mesh.px[a] + mesh.px[b] + mesh.px[c]) / 3.0,
                    (mesh.py[a] + mesh.py[b] + mesh.py[c]) / 3.0,
                    (mesh.pz[a] + mesh.pz[b] + mesh.pz[c]) / 3.0);
            pose.transformPosition(p);
            level.sendParticles(ParticleTypes.END_ROD, p.x, p.y, p.z, 1, 0, 0, 0, 0);
            shown++;
        }
        return shown;
    }

    /** Same, but around a world position (used by the block before it is fitted). */
    public static int showAround(ServerLevel level, Vec3 center, double radius) {
        int shown = 0;
        for (double a = 0; a < Math.PI * 2; a += Math.PI / 12) {
            level.sendParticles(ParticleTypes.END_ROD,
                    center.x + Math.cos(a) * radius, center.y, center.z + Math.sin(a) * radius,
                    1, 0, 0, 0, 0);
            shown++;
        }
        return shown;
    }
}
