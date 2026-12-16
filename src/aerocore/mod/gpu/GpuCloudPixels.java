// SPDX-License-Identifier: MPL-2.0

package aerocore.mod.gpu;

import org.joml.Matrix4f;
import java.nio.FloatBuffer;
import org.lwjgl.BufferUtils;
import static org.lwjgl.opengl.GL33C.*;

/** Bounded, depth-tested screen pixels batched into the cloud overlay. */
final class GpuCloudPixels implements AutoCloseable {
    static final int MAX_PIXELS = 256;
    private static final int STRIDE = 6 * Float.BYTES;
    private final GpuProgram[] programs = new GpuProgram[2];
    private final int vao = glGenVertexArrays();
    private final int vbo = glGenBuffers();
    private int warmed;

    GpuCloudPixels() {
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, (long)MAX_PIXELS * STRIDE, GL_STREAM_DRAW);
        for (int i = 0; i < 2; i++) {
            glEnableVertexAttribArray(i);
            glVertexAttribPointer(i, 3, GL_FLOAT, false, STRIDE, (long)i * 3 * Float.BYTES);
            glVertexAttribDivisor(i, 1);
        }
    }

    void warm(int target, int depth) {
        if (warmed == programs.length) return;
        var shader = new GpuProgram(warmed == 1, "cloud_pixel.vert", null, "cloud_pixel.frag");
        boolean iris = warmed == 1;
        programs[warmed++] = shader;
        glBindFramebuffer(GL_FRAMEBUFFER, target);
        glViewport(0, 0, 1, 1);
        var point = BufferUtils.createFloatBuffer(6).put(new float[]{0, 0, -.9f, 1, .85f, .4f}).flip();
        draw(point, new Matrix4f(), 1, 1, depth, iris);
    }

    void draw(FloatBuffer points, Matrix4f mvp, int width, int height, int depth, boolean iris) {
        var program = programs[iris ? 1 : 0];
        int count = Math.min(points.remaining() / 6, MAX_PIXELS);
        if (program == null || count == 0) return;
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferSubData(GL_ARRAY_BUFFER, 0, points.slice().limit(count * 6));
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, depth);
        program.use();
        program.integer("SceneDepth", 1);
        program.matrix("MVP", mvp);
        program.vec3("Viewport", width, height, 0);
        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, count);
    }

    @Override public void close() {
        for (var program : programs) if (program != null) program.close();
        glDeleteBuffers(vbo);
        glDeleteVertexArrays(vao);
    }
}
