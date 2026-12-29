/*
 * Copyright 2012, 2013 Hannes Janetzek
 * Copyright 2016 devemux86
 *
 * This file is part of the OpenScienceMap project (http://www.opensciencemap.org).
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Lesser General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License along with
 * this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.oscim.renderer.bucket;

import org.oscim.backend.GL;
import org.oscim.core.Tile;
import org.oscim.map.Globe;
import org.oscim.map.Ground;
import org.oscim.renderer.GLShader;
import org.oscim.renderer.GLState;
import org.oscim.renderer.GLViewport;
import org.oscim.renderer.MapRenderer;
import org.oscim.renderer.bucket.TextureItem.TexturePool;

import java.nio.ShortBuffer;

import static org.oscim.backend.GLAdapter.gl;
import static org.oscim.renderer.MapRenderer.COORD_SCALE;
import static org.oscim.renderer.MapRenderer.MAX_INDICES;

public class TextureBucket extends RenderBucket {

    public static final int INDICES_PER_SPRITE = 6;
    static final int VERTICES_PER_SPRITE = 4;
    static final int SHORTS_PER_VERTICE = 8;

    /**
     * Vertex value for items at the height of the center of the map.
     */
    static final short NO_ELEVATION = Short.MIN_VALUE;

    /**
     * @param elevation in meters, or NaN
     * @return vertex value, in half meters
     */
    static short elevation(float elevation) {
        if (Float.isNaN(elevation))
            return NO_ELEVATION;
        return (short) Math.max(NO_ELEVATION + 1, Math.min(Short.MAX_VALUE, Math.round(elevation * 2)));
    }

    public static final int TEXTURE_HEIGHT = 256;
    public static final int TEXTURE_WIDTH = 1024;
    static final int POOL_FILL = 4;

    /**
     * pool shared by TextLayers
     */
    public static final TexturePool pool = new TexturePool(POOL_FILL,
            TEXTURE_WIDTH,
            TEXTURE_HEIGHT,
            false);

    public TextureBucket(byte type) {
        super(type, false, true);
    }

    /**
     * holds textures and offset in vbo
     */
    public TextureItem textures;

    /**
     * scale mode
     */
    public boolean fixed;

    @Override
    protected void compile(ShortBuffer vboData, ShortBuffer iboData) {

        for (TextureItem t = textures; t != null; t = t.next)
            t.upload();

        /* add vertices to vbo */
        compileVertexItems(vboData);
    }

    @Override
    protected void clear() {
        while (textures != null)
            textures = textures.dispose();
        super.clear();
    }

    static class Shader extends GLShader {
        int uMV, uProj, uScale, uCoordScale, uTexSize, uGround, aPos, aTexCoord;
        int uAmount, uGlobe, uView, uShift, uMercator;

        Shader() {
            if (!create("texture_layer"))
                return;

            uMV = getUniform("u_mv");
            uProj = getUniform("u_proj");
            uScale = getUniform("u_scale");
            uCoordScale = getUniform("u_coord_scale");
            uTexSize = getUniform("u_div");
            uGround = getUniform("u_ground");
            uAmount = getUniform("u_amount");
            uGlobe = getUniform("u_globe");
            uView = getUniform("u_view");
            uShift = getUniform("u_shift");
            uMercator = getUniform("u_mercator");
            aPos = getAttrib("a_pos");
            aTexCoord = getAttrib("a_tex_coord");
        }

        @Override
        public boolean useProgram() {
            if (super.useProgram()) {
                GLState.enableVertexArrays(aPos, aTexCoord);
                return true;
            }
            return false;
        }
    }

    static Shader shader;

    public static final class Renderer {

        static void init() {
            shader = new Shader();

            /* FIXME pool should be disposed on exit... */
            pool.init(0);
        }

        public static RenderBucket draw(RenderBucket b, GLViewport v, float scale) {

            GLState.test(false, false);
            GLState.blend(true);

            shader.useProgram();

            TextureBucket tb = (TextureBucket) b;
            gl.uniform1f(shader.uScale, tb.fixed ? 1 / scale : 1);
            gl.uniform1f(shader.uCoordScale, COORD_SCALE);

            Ground ground = v.getGround();
            if (ground == null)
                gl.uniform2f(shader.uGround, 0, 0);
            else
                gl.uniform2f(shader.uGround, v.getPixelPerMeter(), ground.base);

            Globe globe = v.getGlobe();
            gl.uniform1f(shader.uAmount, globe == null ? 0 : globe.amount);
            if (globe != null)
                setGlobe(globe, v);

            v.proj.setAsUniform(shader.uProj);
            v.mvp.setAsUniform(shader.uMV);

            MapRenderer.bindQuadIndicesVBO();

            for (TextureItem t = tb.textures; t != null; t = t.next) {
                gl.uniform2f(shader.uTexSize,
                        1f / (t.width * COORD_SCALE),
                        1f / (t.height * COORD_SCALE));
                t.bind();

                /* draw up to maxVertices in each iteration */
                for (int i = 0; i < t.indices; i += MAX_INDICES) {
                    int off = (t.offset + i) / INDICES_PER_SPRITE * VERTICES_PER_SPRITE
                            * SHORTS_PER_VERTICE * RenderBuckets.SHORT_BYTES + tb.vertexOffset;

                    int numIndices = t.indices - i;
                    if (numIndices > MAX_INDICES)
                        numIndices = MAX_INDICES;

                    tb.render(off, numIndices);
                }
            }

            return b.next;
        }

        private static void setGlobe(Globe globe, GLViewport v) {
            gl.uniform3f(shader.uGlobe, (float) globe.radius, (float) globe.sinLatitude, (float) globe.cosLatitude);
            v.view.setAsUniform(shader.uView);

            /* the matrix has the view applied already: find the move and the scale on the map before that */
            float[] mv = new float[16], view = new float[16];
            v.mvp.get(mv);
            v.view.get(view);
            float x = mv[12] - view[12], y = mv[13] - view[13], z = mv[14] - view[14];
            gl.uniform3f(shader.uShift,
                    view[0] * x + view[1] * y + view[2] * z,
                    view[4] * x + view[5] * y + view[6] * z,
                    (float) Math.sqrt(mv[0] * mv[0] + mv[1] * mv[1] + mv[2] * mv[2]));
            /* radians per pixel, Mercator latitude of the center in radians */
            gl.uniform2f(shader.uMercator, (float) (2 * Math.PI / (Tile.SIZE * v.pos.scale)),
                    (float) (Math.PI * (1 - 2 * v.pos.y)));
        }
    }

    public TextureItem getTextures() {
        return textures;
    }

    public void render(int offset, int numIndices) {
        gl.vertexAttribPointer(shader.aPos, 4, GL.SHORT,
                false, RenderBuckets.SHORT_BYTES * SHORTS_PER_VERTICE, offset);

        gl.vertexAttribPointer(shader.aTexCoord, 3, GL.SHORT,
                false, RenderBuckets.SHORT_BYTES * SHORTS_PER_VERTICE, offset + RenderBuckets.SHORT_BYTES * 4);

        gl.drawElements(GL.TRIANGLES, numIndices,
                GL.UNSIGNED_SHORT, 0);
    }
}
