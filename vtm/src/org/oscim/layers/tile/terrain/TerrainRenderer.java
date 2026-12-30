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

import org.oscim.backend.CanvasAdapter;
import org.oscim.backend.GL;
import org.oscim.backend.GL30;
import org.oscim.backend.canvas.Bitmap;
import org.oscim.backend.canvas.Canvas;
import org.oscim.core.MapPosition;
import org.oscim.core.Tile;
import org.oscim.layers.tile.MapTile;
import org.oscim.layers.tile.TileRenderer;
import org.oscim.map.Globe;
import org.oscim.map.Map;
import org.oscim.renderer.BufferObject;
import org.oscim.renderer.GLMatrix;
import org.oscim.renderer.GLShader;
import org.oscim.renderer.GLState;
import org.oscim.renderer.GLUtils;
import org.oscim.renderer.GLViewport;
import org.oscim.renderer.LayerRenderer;
import org.oscim.renderer.MapRenderer;
import org.oscim.utils.FastMath;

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
     * Color around the globe.
     */
    public static int SPACE_COLOR = 0xff0b1026;

    /**
     * Textures that are kept for other tiles.
     */
    private static final int MAX_FREE = 16;

    /**
     * The border is repeated lower, to hide gaps between tiles. At the ends of the world it reaches to
     * the poles instead.
     */
    private static final int SIDE = TerrainGrid.POINTS + 2;

    /**
     * Range of the ground must change by this until tiles are selected again, in meters. Less than the
     * margin of the viewport.
     */
    private static final float RANGE_STEP = 50;

    /**
     * Of the cursor where it is behind a mountain.
     */
    private static final float HIDDEN_ALPHA = 0.3f;

    private static class Shader extends GLShader {
        final int uMVP, uGround, uSkirt, uTex, aPos, aHeight;
        final int uViewProj, uGlobe, uAmount, uTile, uPoles;

        Shader(String directives) {
            createDirective("terrain", directives);
            uMVP = getUniform("u_mvp");
            uGround = getUniform("u_ground");
            uSkirt = getUniform("u_skirt");
            uViewProj = getUniform("u_viewproj");
            uGlobe = getUniform("u_globe");
            uAmount = getUniform("u_amount");
            uTile = getUniform("u_tile");
            uPoles = getUniform("u_poles");
            uTex = getUniform("u_tex");
            aPos = getAttrib("a_pos");
            aHeight = getAttrib("a_height");
        }
    }

    private static class CursorShader extends Shader {
        final int uPlace, uCursor, uAlpha;

        CursorShader() {
            super("#define CURSOR 1");
            uPlace = getUniform("u_place");
            uCursor = getUniform("u_cursor");
            uAlpha = getUniform("u_alpha");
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
    private final boolean mGlobe;
    /**
     * Like the position of the map, with the scale for drawing textures.
     */
    private final MapPosition mDetail = new MapPosition();
    private final TerrainSurroundings mSurroundings;
    private final DrapeViewport mDrape = new DrapeViewport();
    private final HashMap<Long, Texture> mTextures = new HashMap<>();
    private final ArrayDeque<Integer> mFree = new ArrayDeque<>();
    private final GLMatrix mMvp = new GLMatrix();
    private final float[] mMatrix = new float[16];

    private Shader mShader;
    private int mGridVbo, mGridIbo, mIndices;
    private int mFbo, mDepthBuffer;
    private int mFrame;
    private int mTextureCount, mDrawnTextures;

    /**
     * Grids of tiles that are not loaded yet, by {@link #key}.
     */
    private final HashMap<Long, TerrainGrid> mProvisional = new HashMap<>();
    private TerrainGround mGround;
    private float mMin, mMax;
    private volatile float mExaggeration = 1;

    private volatile Bitmap mCursor;
    /**
     * The picture that is in the texture.
     */
    private Bitmap mUploadedCursor;
    private CursorShader mCursorShader;
    private int mCursorTexture, mCursorTextureSize;

    TerrainRenderer(Map map, ElevationSource source, boolean globe) {
        mMap = map;
        mGlobe = globe;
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

    void setExaggeration(float exaggeration) {
        mExaggeration = exaggeration;
    }

    void setCursor(Bitmap cursor) {
        mCursor = cursor;
    }

    /**
     * Free all textures. They are drawn again with the next frame, so this is for a map that is not
     * visible. To be called on the GL thread.
     */
    public synchronized void releaseTextures() {
        for (Texture t : mTextures.values())
            mFree.push(t.id);
        mTextures.clear();
        deleteFreeTextures(0);
    }

    /**
     * Free everything on the GPU after the layer was removed. When it is added again, it starts from
     * the beginning. To be called on the GL thread.
     */
    public synchronized void dispose() {
        if (mShader == null)
            return;
        mShader = null;
        deleteCursorTexture();
        setReady(false);
        releaseTextures();
        for (TerrainGrid grid : mProvisional.values())
            grid.dispose();
        mProvisional.clear();
        mGround = null;
        GLState.bindVertexBuffer(GLState.UNBIND);
        GLState.bindElementBuffer(GLState.UNBIND);
        GLUtils.glDeleteBuffers(2, new int[]{mGridVbo, mGridIbo});
        GLUtils.glDeleteFrameBuffers(1, new int[]{mFbo});
        GLUtils.glDeleteRenderBuffers(1, new int[]{mDepthBuffer});
    }

    @Override
    public boolean setup() {
        mShader = new Shader(DEBUG_HEIGHT ? "#define DEBUG_HEIGHT 1" : null);
        mCursorShader = null;
        createGrid();
        createFramebuffer();
        /* ids of a lost context */
        mTextures.clear();
        mFree.clear();
        mTextureCount = 0;
        mCursorTexture = 0;
        mUploadedCursor = null;
        return true;
    }

    private void createGrid() {
        FloatBuffer pos = MapRenderer.getFloatBuffer(SIDE * SIDE * 2);
        for (int row = 0; row < SIDE; row++)
            for (int col = 0; col < SIDE; col++) {
                /* less than 0 and more than 1 at the lowered border */
                pos.put((col - 1) / (float) TerrainGrid.CELLS);
                pos.put((row - 1) / (float) TerrainGrid.CELLS);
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
        int buffer = mDepthBuffer = GLUtils.glGenRenderBuffers(1)[0];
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
        float exaggeration = mExaggeration;
        boolean stretched = last != null && last.exaggeration != exaggeration;
        /* labels and markers check again what is hidden when the ground is a new object */
        if (mSurroundings.pollChanged() || last == null || last.base != base || stretched || !last.hasGrids(zoom, grids))
            mGround = new TerrainGround(zoom, grids, base, min, max, mSurroundings, mGlobe, exaggeration);
        mSurroundings.update(zoom, v.pos.x, v.pos.y);
        v.setGround(mGround);
        mMap.viewport().setGround(mGround);

        if (last == null || stretched || Math.abs(min - base - mMin) > RANGE_STEP || Math.abs(max - base - mMax) > RANGE_STEP) {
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
        mDetail.copy(v.pos);
        mDetail.scale = v.getDetailScale();
        mDetail.zoomLevel = FastMath.log2((int) mDetail.scale);
        drawTextures(v, layers, background);
        drawGround(v, background);
        reuseTextures();
    }

    private void drawTextures(GLViewport v, LayerRenderer[] layers, float[] background) {
        int framebuffer = GLState.getFramebuffer();
        int width = GLState.getViewportWidth(), height = GLState.getViewportHeight();
        boolean animating = MapRenderer.isAnimating();
        boolean bound = false;
        int rescaled = 0;

        try {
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
                    if (layer != null && layer.isDraped() && layer.isReady()) {
                        int content = layer.getContentStamp(tile);
                        if (content != 0)
                            stamp = 31 * stamp + 31L * System.identityHashCode(layer) + content;
                    }

                if (!create && t.complete && t.stamp == stamp) {
                    /* while a globe is turned, it varies a little */
                    if (Math.abs(t.scale / mDetail.scale - 1) < 1e-3)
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
                drawTexture(t, tile, mDetail, layers, background);
                /* while layers fade in, the content changes without a new stamp */
                t.complete = !MapRenderer.isAnimating();
                animating |= !t.complete;
                t.stamp = stamp;
                t.scale = mDetail.scale;
            }
        } finally {
            /* also when a layer fails: otherwise the next frames would go into the texture */
            if (bound) {
                GLState.bindFramebuffer(framebuffer);
                GLState.viewport(width, height);
            }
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

    private void drawGround(GLViewport v, float[] background) {
        Globe globe = v.getGlobe();
        gl.colorMask(true, true, true, true);
        gl.depthMask(true);
        if (globe != null) {
            float[] space = GLUtils.colorToFloat(SPACE_COLOR), color = new float[4];
            for (int i = 0; i < 4; i++)
                color[i] = background[i] + globe.amount * (space[i] - background[i]);
            GLState.setClearColor(color);
        }
        gl.clear(globe == null ? GL.DEPTH_BUFFER_BIT : GL.COLOR_BUFFER_BIT | GL.DEPTH_BUFFER_BIT);
        gl.depthFunc(GL.LEQUAL);
        GLState.test(true, false);
        GLState.blend(false);

        useShader(mShader, v);
        double mapSize = Tile.SIZE * v.pos.scale;

        for (int i = 0; i < mDrawTiles.cnt; i++) {
            MapTile tile = mDrawTiles.tiles[i];
            TerrainGrid grid = getGrid(tile);
            if (grid == null)
                continue;

            setTile(mShader, v, tile, grid);
            /* a twentieth of the width of the tile */
            gl.uniform1f(mShader.uSkirt, (float) (mapSize / (1L << tile.zoomLevel)) / 20);
            GLState.bindTex2D(mTextures.get(key(tile)).id);
            gl.drawElements(GL.TRIANGLES, mIndices, GL.UNSIGNED_SHORT, 0);
        }

        gl.depthMask(false);
        gl.depthFunc(GL.LESS);
        GLState.test(false, false);
    }

    /**
     * Sets what is the same for all tiles.
     */
    private void useShader(Shader shader, GLViewport v) {
        Globe globe = v.getGlobe();
        shader.useProgram();
        gl.uniform1i(shader.uTex, 0);
        gl.uniform2f(shader.uGround, v.getPixelPerMeter(), mGround.base);
        gl.uniform1f(shader.uAmount, globe == null ? 0 : globe.amount);
        if (globe != null) {
            gl.uniform3f(shader.uGlobe, (float) globe.radius, (float) globe.sinLatitude, (float) globe.cosLatitude);
            v.viewproj.setAsUniform(shader.uViewProj);
        }
        GLState.enableVertexArrays(shader.aPos, shader.aHeight);
        GLState.bindElementBuffer(mGridIbo);
    }

    /**
     * @return left side of a tile, relative to the center of the map on the shortest way around the world
     */
    private static double getLeft(GLViewport v, Tile tile) {
        double tiles = 1L << tile.zoomLevel;
        return Globe.wrap((tile.tileX + 0.5) / tiles - v.pos.x) - 0.5 / tiles;
    }

    /**
     * Sets where a tile is, and its heights.
     */
    private void setTile(Shader shader, GLViewport v, Tile tile, TerrainGrid grid) {
        double mapSize = Tile.SIZE * v.pos.scale;
        double tiles = 1L << tile.zoomLevel;
        float size = (float) (mapSize / tiles);
        double x = getLeft(v, tile);
        Arrays.fill(mMatrix, 0);
        mMatrix[0] = size;
        mMatrix[5] = size;
        mMatrix[10] = 1;
        mMatrix[12] = (float) (x * mapSize);
        mMatrix[13] = (float) ((tile.tileY / tiles - v.pos.y) * mapSize);
        mMatrix[15] = 1;
        mMvp.set(mMatrix);
        mMvp.multiplyLhs(v.viewproj);
        mMvp.setAsUniform(shader.uMVP);
        if (v.getGlobe() != null) {
            /* longitude and Mercator latitude in radians */
            gl.uniform4f(shader.uTile, (float) (2 * Math.PI * x), (float) (2 * Math.PI / tiles),
                    (float) (Math.PI * (1 - 2 * tile.tileY / tiles)), (float) (2 * Math.PI / tiles));
            gl.uniform2f(shader.uPoles, tile.tileY == 0 ? 1 : 0, tile.tileY == tiles - 1 ? 1 : 0);
        }

        GLState.bindVertexBuffer(mGridVbo);
        gl.vertexAttribPointer(shader.aPos, 2, GL.FLOAT, false, 0, 0);
        if (grid.vbo == null)
            upload(grid);
        grid.vbo.bind();
        gl.vertexAttribPointer(shader.aHeight, 1, GL.FLOAT, false, 0, 0);
    }

    /**
     * Draws the ground below the cursor once more, with the picture of the cursor. To be called after
     * all layers, with the depth of the ground still in the depth buffer.
     */
    public synchronized void renderCursor(GLViewport v) {
        Bitmap cursor = mCursor;
        if (cursor != mUploadedCursor)
            uploadCursor(cursor);
        if (cursor == null)
            return;
        if (mCursorShader == null)
            mCursorShader = new CursorShader();

        useShader(mCursorShader, v);
        /* without the lowered border */
        gl.uniform1f(mCursorShader.uSkirt, 0);
        double bearing = Math.toRadians(v.pos.bearing);
        int width = cursor.getWidth(), height = cursor.getHeight();
        gl.uniform4f(mCursorShader.uCursor,
                (float) (Math.cos(bearing) / mCursorTextureSize), (float) (Math.sin(bearing) / mCursorTextureSize),
                ((mCursorTextureSize - width) / 2 + width / 2f) / mCursorTextureSize,
                ((mCursorTextureSize - height) / 2 + height / 2f) / mCursorTextureSize);
        GLState.bindTex2D(mCursorTexture);
        GLState.test(true, false);
        GLState.blend(true);
        /* it has the depth of the ground, but another shader may round differently */
        gl.enable(GL.POLYGON_OFFSET_FILL);
        gl.polygonOffset(-1, -1);

        double reach = getCursorReach(v.getGlobe(), Math.hypot(width, height) / 2);
        double mapSize = Tile.SIZE * v.pos.scale;
        for (int i = 0; i < mDrawTiles.cnt; i++) {
            MapTile tile = mDrawTiles.tiles[i];
            TerrainGrid grid = getGrid(tile);
            if (grid == null)
                continue;
            double tiles = 1L << tile.zoomLevel, size = mapSize / tiles;
            double x = getLeft(v, tile) * mapSize, y = (tile.tileY / tiles - v.pos.y) * mapSize;
            if (x > reach || y > reach || x + size < -reach || y + size < -reach)
                continue;
            setTile(mCursorShader, v, tile, grid);
            gl.uniform3f(mCursorShader.uPlace, (float) x, (float) y, (float) size);

            gl.depthFunc(GL.LEQUAL);
            gl.uniform1f(mCursorShader.uAlpha, 1);
            gl.drawElements(GL.TRIANGLES, mIndices, GL.UNSIGNED_SHORT, 0);
            gl.depthFunc(GL.GREATER);
            gl.uniform1f(mCursorShader.uAlpha, HIDDEN_ALPHA);
            gl.drawElements(GL.TRIANGLES, mIndices, GL.UNSIGNED_SHORT, 0);
        }

        gl.polygonOffset(0, 0);
        gl.disable(GL.POLYGON_OFFSET_FILL);
        gl.depthFunc(GL.LESS);
        GLState.test(false, false);
    }

    /**
     * @param radius of the cursor in pixels
     * @return how far it reaches on the flat map. On the globe that is more towards the poles.
     */
    private static double getCursorReach(Globe globe, double radius) {
        if (globe == null)
            return radius;
        double farthest = Math.acos(globe.cosLatitude) + radius / globe.radius;
        if (farthest > Math.toRadians(89))
            return Double.MAX_VALUE;
        return radius * Math.max(1, globe.cosLatitude / Math.cos(farthest));
    }

    /**
     * The texture is larger than the picture: its sides are a power of two, for the smaller copies, and
     * it has a transparent border.
     */
    private void uploadCursor(Bitmap cursor) {
        deleteCursorTexture();
        mUploadedCursor = cursor;
        if (cursor == null)
            return;
        int size = Integer.highestOneBit(Math.max(cursor.getWidth(), cursor.getHeight()) + 1) * 2;
        Bitmap bitmap = CanvasAdapter.newBitmap(size, size, 0);
        Canvas canvas = CanvasAdapter.newCanvas();
        canvas.setBitmap(bitmap);
        canvas.drawBitmap(cursor, (size - cursor.getWidth()) / 2, (size - cursor.getHeight()) / 2);

        mCursorTextureSize = size;
        mCursorTexture = GLUtils.glGenTextures(1)[0];
        GLState.bindTex2D(mCursorTexture);
        GLUtils.setTextureParameter(GL.LINEAR_MIPMAP_LINEAR, GL.LINEAR, GL.CLAMP_TO_EDGE, GL.CLAMP_TO_EDGE);
        bitmap.uploadToTexture(false);
        gl.generateMipmap(GL.TEXTURE_2D);
        bitmap.recycle();
    }

    private void deleteCursorTexture() {
        if (mCursorTexture == 0)
            return;
        /* the state must not remember a deleted id */
        GLState.bindTex2D(GLState.DISABLED);
        GLUtils.glDeleteTextures(1, new int[]{mCursorTexture});
        mCursorTexture = 0;
        mUploadedCursor = null;
    }

    private static void upload(TerrainGrid grid) {
        FloatBuffer buf = MapRenderer.getFloatBuffer(SIDE * SIDE);
        for (int row = 0; row < SIDE; row++)
            for (int col = 0; col < SIDE; col++)
                buf.put(grid.heights[inner(row) * TerrainGrid.POINTS + inner(col)]);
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
    private void reuseTextures() {
        for (Iterator<Texture> it = mTextures.values().iterator(); it.hasNext(); ) {
            Texture t = it.next();
            if (t.frame != mFrame) {
                mFree.push(t.id);
                it.remove();
            }
        }
        deleteFreeTextures(MAX_FREE);
    }

    private void deleteFreeTextures(int keep) {
        if (mFree.size() <= keep)
            return;
        int[] ids = new int[mFree.size() - keep];
        for (int i = 0; i < ids.length; i++)
            ids[i] = mFree.pop();
        /* the state must not remember a deleted id */
        GLState.bindTex2D(GLState.DISABLED);
        GLUtils.glDeleteTextures(ids.length, ids);
        mTextureCount -= ids.length;
    }

    private static long key(Tile tile) {
        return key(tile.zoomLevel, tile.tileX, tile.tileY);
    }

    static long key(int zoomLevel, int tileX, int tileY) {
        return (long) zoomLevel << 48 | (long) tileX << 24 | tileY;
    }
}
