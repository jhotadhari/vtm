/*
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
package org.oscim.layers.tile.terrain;

import org.oscim.backend.GL;
import org.oscim.backend.GL30;
import org.oscim.core.MapPosition;
import org.oscim.core.MercatorProjection;
import org.oscim.core.Tile;
import org.oscim.layers.tile.MapTile;
import org.oscim.layers.tile.TileRenderer;
import org.oscim.map.Map;
import org.oscim.renderer.BufferObject;
import org.oscim.renderer.GLMatrix;
import org.oscim.renderer.GLShader;
import org.oscim.renderer.GLState;
import org.oscim.renderer.GLUtils;
import org.oscim.renderer.GLViewport;
import org.oscim.renderer.LayerRenderer;
import org.oscim.renderer.MapRenderer;

import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.logging.Logger;

import static org.oscim.backend.GLAdapter.gl;

/**
 * Draws the {@link LayerRenderer#isDraped() draped} layers into one texture per tile and lays these
 * textures over the ground. A texture is kept until the content of its tile changes.
 * <p>
 * The ground below the center of the map is at height 0 of the view.
 */
public class TerrainRenderer extends TileRenderer {

    private static final Logger log = Logger.getLogger(TerrainRenderer.class.getName());

    /**
     * Width and height of the textures. 1024 is slightly sharper, but takes four times the memory, which
     * is about 5 MB for each of up to 50 tiles on a phone.
     */
    public static int TEXTURE_SIZE = 512;

    /**
     * Shows the height as color: meters = 256 * red + green.
     */
    public static boolean DEBUG_HEIGHT = false;

    /**
     * Textures per frame that are drawn again only because the scale has changed.
     */
    private static final int MAX_RESCALE = 1;

    /**
     * The border is repeated lower, to hide gaps between tiles.
     */
    private static final int SIDE = TerrainGrid.POINTS + 2;

    /**
     * Range of the ground must change by this until tiles are selected again, in meters. Less than the
     * margin of the viewport.
     */
    private static final float RANGE_STEP = 50;

    private static class Shader extends GLShader {
        final int uMVP, uBase, uTex, aPos, aHeight;

        Shader() {
            createDirective("terrain", DEBUG_HEIGHT ? "#define DEBUG_HEIGHT 1" : null);
            uMVP = getUniform("u_mvp");
            uBase = getUniform("u_base");
            uTex = getUniform("u_tex");
            aPos = getAttrib("a_pos");
            aHeight = getAttrib("a_height");
        }
    }

    private static class Texture {
        int id;
        long stamp;
        double scale;
        boolean complete;
        int frame;
    }

    private final Map mMap;
    private final TerrainSurroundings mSurroundings;
    private final DrapeViewport mDrape = new DrapeViewport();
    private final HashMap<Long, Texture> mTextures = new HashMap<>();
    private final ArrayDeque<Integer> mFree = new ArrayDeque<>();
    private final GLMatrix mMvp = new GLMatrix();
    private final float[] mMatrix = new float[16];

    private Shader mShader;
    private int mGridVbo, mGridIbo, mIndices;
    private int mFbo;
    private int mFrame;
    private int mTextureCount, mDrawnTextures;

    /**
     * Grids of tiles that are not loaded yet, by {@link #key}.
     */
    private final HashMap<Long, TerrainGrid> mProvisional = new HashMap<>();
    private TerrainGround mGround;
    private float mMin, mMax;

    TerrainRenderer(Map map, ElevationSource source) {
        mMap = map;
        mSurroundings = new TerrainSurroundings(map, source);
    }

    /**
     * @return textures that exist, each takes 4/3 * 4 * {@link #TEXTURE_SIZE}² bytes
     */
    public int getTextureCount() {
        return mTextureCount;
    }

    /**
     * @return how often a texture was drawn since the start
     */
    public int getDrawnTextures() {
        return mDrawnTextures;
    }

    /**
     * @return elevation in meters that is at height 0 of the view
     */
    public float getBase() {
        return mGround == null ? 0 : mGround.base;
    }

    @Override
    public boolean setup() {
        mShader = new Shader();
        createGrid();
        createFramebuffer();
        /* ids of a lost context */
        mTextures.clear();
        mFree.clear();
        mTextureCount = 0;
        return true;
    }

    private void createGrid() {
        FloatBuffer pos = MapRenderer.getFloatBuffer(SIDE * SIDE * 2);
        for (int row = 0; row < SIDE; row++)
            for (int col = 0; col < SIDE; col++) {
                pos.put(inner(col) / (float) TerrainGrid.CELLS);
                pos.put(inner(row) / (float) TerrainGrid.CELLS);
            }
        pos.flip();

        mIndices = (SIDE - 1) * (SIDE - 1) * 6;
        ShortBuffer idx = MapRenderer.getShortBuffer(mIndices);
        for (int row = 0; row < SIDE - 1; row++)
            for (int col = 0; col < SIDE - 1; col++) {
                int nw = row * SIDE + col, ne = nw + 1, sw = nw + SIDE, se = sw + 1;
                idx.put((short) nw).put((short) ne).put((short) sw);
                idx.put((short) ne).put((short) se).put((short) sw);
            }
        idx.flip();

        int[] ids = GLUtils.glGenBuffers(2);
        mGridVbo = ids[0];
        mGridIbo = ids[1];
        GLState.bindVertexBuffer(mGridVbo);
        gl.bufferData(GL.ARRAY_BUFFER, SIDE * SIDE * 8, pos, GL.STATIC_DRAW);
        GLState.bindElementBuffer(mGridIbo);
        gl.bufferData(GL.ELEMENT_ARRAY_BUFFER, mIndices * 2, idx, GL.STATIC_DRAW);
    }

    /**
     * Index in the grid of a point that may be on the lowered border.
     */
    private static int inner(int i) {
        return Math.max(0, Math.min(TerrainGrid.CELLS, i - 1));
    }

    private void createFramebuffer() {
        mFbo = GLUtils.glGenFrameBuffers(1)[0];
        int buffer = GLUtils.glGenRenderBuffers(1)[0];
        int previous = GLState.getFramebuffer();
        GLState.bindFramebuffer(mFbo);
        gl.bindRenderbuffer(GL.RENDERBUFFER, buffer);
        /* vtm clips tiles and fills polygons with the stencil buffer */
        gl.renderbufferStorage(GL.RENDERBUFFER, GL30.DEPTH24_STENCIL8, TEXTURE_SIZE, TEXTURE_SIZE);
        gl.framebufferRenderbuffer(GL.FRAMEBUFFER, GL.DEPTH_ATTACHMENT, GL.RENDERBUFFER, buffer);
        gl.framebufferRenderbuffer(GL.FRAMEBUFFER, GL.STENCIL_ATTACHMENT, GL.RENDERBUFFER, buffer);
        GLState.bindFramebuffer(previous);
    }

    @Override
    public synchronized void update(GLViewport v) {
        super.update(v);
        if (!isReady())
            return;

        updateProvisional();

        boolean found = false;
        int zoom = 0;
        float base = mGround == null ? 0 : mGround.base;
        HashMap<Long, TerrainGrid> grids = new HashMap<>();
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < mDrawTiles.cnt; i++) {
            MapTile tile = mDrawTiles.tiles[i];
            TerrainGrid grid = getGrid(tile);
            if (grid == null)
                continue;
            found = true;
            min = Math.min(min, grid.min);
            max = Math.max(max, grid.max);
            grids.put(key(tile), grid);
            zoom = tile.zoomLevel;

            double tiles = 1L << zoom;
            double x = v.pos.x * tiles - tile.tileX, y = v.pos.y * tiles - tile.tileY;
            if (x >= 0 && x < 1 && y >= 0 && y < 1)
                base = grid.getHeight(x, y);
        }
        setReady(found);
        if (!found)
            return;

        TerrainGround last = mGround;
        if (last == null || last.base != base || !last.hasGrids(zoom, grids))
            mGround = new TerrainGround(zoom, grids, base, min, max, mSurroundings);
        mSurroundings.update(zoom, v.pos.x, v.pos.y);
        v.setGround(mGround);
        mMap.viewport().setGround(mGround);

        if (Math.abs(min - base - mMin) > RANGE_STEP || Math.abs(max - base - mMax) > RANGE_STEP) {
            mMin = min - base;
            mMax = max - base;
            mMap.post(new Runnable() {
                @Override
                public void run() {
                    mMap.events.fire(Map.POSITION_EVENT, mMap.getMapPosition());
                    mMap.updateMap(true);
                }
            });
        }
    }

    /**
     * @return null if the tile is not visible, or if no ground at all is loaded yet
     */
    private TerrainGrid getGrid(MapTile tile) {
        if (!tile.isVisible)
            return null;
        TerrainGrid grid = tile.state(MapTile.State.READY) ? (TerrainGrid) tile.getData(TerrainLayer.class) : null;
        return grid != null ? grid : mProvisional.get(key(tile));
    }

    /**
     * After a change of the zoom level all tiles are new. Without a replacement the ground would be
     * missing until they are loaded.
     */
    private void updateProvisional() {
        HashMap<Long, TerrainGrid> last = new HashMap<>(mProvisional);
        mProvisional.clear();
        if (mGround != null)
            for (int i = 0; i < mDrawTiles.cnt; i++) {
                MapTile tile = mDrawTiles.tiles[i];
                if (!tile.isVisible || getGrid(tile) != null)
                    continue;
                TerrainGrid grid = last.remove(key(tile));
                if (grid == null)
                    grid = new TerrainGrid(tile.tileX, tile.tileY, tile.zoomLevel, mGround);
                mProvisional.put(key(tile), grid);
            }
        for (TerrainGrid grid : last.values())
            grid.dispose();
    }

    @Override
    public void render(GLViewport v) {
        throw new UnsupportedOperationException("drawn by MapRenderer");
    }

    /**
     * @param layers     all layers, of which the draped ones are drawn
     * @param background color where no layer draws
     */
    public synchronized void render(GLViewport v, LayerRenderer[] layers, float[] background) {
        mFrame++;
        drawTextures(v, layers, background);
        drawGround(v);
        releaseTextures();
    }

    private void drawTextures(GLViewport v, LayerRenderer[] layers, float[] background) {
        int framebuffer = GLState.getFramebuffer();
        int width = GLState.getViewportWidth(), height = GLState.getViewportHeight();
        boolean animating = MapRenderer.isAnimating();
        boolean bound = false;
        int rescaled = 0;

        for (int i = 0; i < mDrawTiles.cnt; i++) {
            MapTile tile = mDrawTiles.tiles[i];
            if (getGrid(tile) == null)
                continue;

            Texture t = mTextures.get(key(tile));
            boolean create = t == null;
            if (create) {
                t = new Texture();
                t.id = mFree.isEmpty() ? createTexture() : mFree.pop();
                mTextures.put(key(tile), t);
            }
            t.frame = mFrame;

            long stamp = 1;
            for (LayerRenderer layer : layers)
                if (layer != null && layer.isDraped() && layer.isReady())
                    stamp = 31 * stamp + 31L * System.identityHashCode(layer) + layer.getContentStamp(tile);

            if (!create && t.complete && t.stamp == stamp) {
                if (t.scale == v.pos.scale)
                    continue;
                if (v.changed() || rescaled >= MAX_RESCALE) {
                    animating = true;
                    continue;
                }
                rescaled++;
            }

            if (!bound) {
                bound = true;
                GLState.bindFramebuffer(mFbo);
                GLState.viewport(TEXTURE_SIZE, TEXTURE_SIZE);
            }
            MapRenderer.resetAnimate();
            drawTexture(t, tile, v.pos, layers, background);
            /* while layers fade in, the content changes without a new stamp */
            t.complete = !MapRenderer.isAnimating();
            animating |= !t.complete;
            t.stamp = stamp;
            t.scale = v.pos.scale;
        }

        if (bound) {
            GLState.bindFramebuffer(framebuffer);
            GLState.viewport(width, height);
        }
        MapRenderer.resetAnimate();
        if (animating)
            MapRenderer.animate();
    }

    private void drawTexture(Texture t, Tile tile, MapPosition pos, LayerRenderer[] layers, float[] background) {
        gl.framebufferTexture2D(GL.FRAMEBUFFER, GL.COLOR_ATTACHMENT0, GL.TEXTURE_2D, t.id, 0);
        if (mDrawnTextures++ == 0)
            log.fine("framebuffer: " + GLUtils.getFramebufferStatusString(GLUtils.checkFramebufferStatus("terrain")));

        GLState.setClearColor(background);
        gl.colorMask(true, true, true, true);
        gl.depthMask(true);
        gl.stencilMask(0xFF);
        gl.clear(GL.COLOR_BUFFER_BIT | GL.DEPTH_BUFFER_BIT | GL.STENCIL_BUFFER_BIT);
        gl.depthMask(false);
        gl.stencilMask(0);
        GLState.test(false, false);

        mDrape.set(tile, pos);
        for (LayerRenderer layer : layers)
            if (layer != null && layer.isDraped() && layer.isReady())
                layer.render(mDrape);

        GLState.bindTex2D(t.id);
        gl.generateMipmap(GL.TEXTURE_2D);
    }

    private void drawGround(GLViewport v) {
        gl.colorMask(true, true, true, true);
        gl.depthMask(true);
        gl.clear(GL.DEPTH_BUFFER_BIT);
        gl.depthFunc(GL.LEQUAL);
        GLState.test(true, false);
        GLState.blend(false);

        mShader.useProgram();
        gl.uniform1i(mShader.uTex, 0);
        gl.uniform1f(mShader.uBase, mGround.base);
        GLState.enableVertexArrays(mShader.aPos, mShader.aHeight);
        GLState.bindElementBuffer(mGridIbo);

        double mapSize = Tile.SIZE * v.pos.scale;
        float pixelPerMeter = v.getPixelPerMeter();

        for (int i = 0; i < mDrawTiles.cnt; i++) {
            MapTile tile = mDrawTiles.tiles[i];
            TerrainGrid grid = getGrid(tile);
            if (grid == null)
                continue;

            double tiles = 1L << tile.zoomLevel;
            float size = (float) (mapSize / tiles);
            Arrays.fill(mMatrix, 0);
            mMatrix[0] = size;
            mMatrix[5] = size;
            mMatrix[10] = pixelPerMeter;
            mMatrix[12] = (float) ((tile.tileX / tiles - v.pos.x) * mapSize);
            mMatrix[13] = (float) ((tile.tileY / tiles - v.pos.y) * mapSize);
            mMatrix[15] = 1;
            mMvp.set(mMatrix);
            mMvp.multiplyLhs(v.viewproj);
            mMvp.setAsUniform(mShader.uMVP);

            GLState.bindVertexBuffer(mGridVbo);
            gl.vertexAttribPointer(mShader.aPos, 2, GL.FLOAT, false, 0, 0);
            if (grid.vbo == null)
                upload(grid, tile);
            grid.vbo.bind();
            gl.vertexAttribPointer(mShader.aHeight, 1, GL.FLOAT, false, 0, 0);

            GLState.bindTex2D(mTextures.get(key(tile)).id);
            gl.drawElements(GL.TRIANGLES, mIndices, GL.UNSIGNED_SHORT, 0);
        }

        gl.depthMask(false);
        gl.depthFunc(GL.LESS);
        GLState.test(false, false);
    }

    private static void upload(TerrainGrid grid, MapTile tile) {
        double lat = MercatorProjection.toLatitude(tile.y);
        /* a twentieth of the width of the tile */
        float skirt = (float) (MercatorProjection.groundResolutionWithScale(lat, 1L << tile.zoomLevel)
                * Tile.SIZE / 20);
        FloatBuffer buf = MapRenderer.getFloatBuffer(SIDE * SIDE);
        for (int row = 0; row < SIDE; row++)
            for (int col = 0; col < SIDE; col++) {
                boolean border = row == 0 || col == 0 || row == SIDE - 1 || col == SIDE - 1;
                float h = grid.heights[inner(row) * TerrainGrid.POINTS + inner(col)];
                buf.put(border ? h - skirt : h);
            }
        buf.flip();
        grid.vbo = BufferObject.get(GL.ARRAY_BUFFER, SIDE * SIDE * 4);
        grid.vbo.loadBufferData(buf, SIDE * SIDE * 4);
    }

    private int createTexture() {
        int id = GLUtils.glGenTextures(1)[0];
        GLState.bindTex2D(id);
        GLUtils.setTextureParameter(GL.LINEAR_MIPMAP_LINEAR, GL.LINEAR, GL.CLAMP_TO_EDGE, GL.CLAMP_TO_EDGE);
        gl.texImage2D(GL.TEXTURE_2D, 0, GL.RGBA, TEXTURE_SIZE, TEXTURE_SIZE, 0, GL.RGBA, GL.UNSIGNED_BYTE, null);
        mTextureCount++;
        return id;
    }

    /**
     * Textures of tiles that are out of view are used for other tiles.
     */
    private void releaseTextures() {
        for (Iterator<Texture> it = mTextures.values().iterator(); it.hasNext(); ) {
            Texture t = it.next();
            if (t.frame != mFrame) {
                mFree.push(t.id);
                it.remove();
            }
        }
    }

    private static long key(Tile tile) {
        return key(tile.zoomLevel, tile.tileX, tile.tileY);
    }

    static long key(int zoomLevel, int tileX, int tileY) {
        return (long) zoomLevel << 48 | (long) tileX << 24 | tileY;
    }
}
