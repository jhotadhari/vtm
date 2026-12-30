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
package org.oscim.test;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;

import org.oscim.backend.CanvasAdapter;
import org.oscim.backend.GL;
import org.oscim.backend.canvas.Bitmap;
import org.oscim.backend.canvas.Canvas;
import org.oscim.backend.canvas.Color;
import org.oscim.core.MapPosition;
import org.oscim.core.Tile;
import org.oscim.gdx.GdxMapApp;
import org.oscim.layers.tile.MapTile;
import org.oscim.layers.tile.bitmap.BitmapTileLayer;
import org.oscim.renderer.MapRenderer;
import org.oscim.tiling.ITileDataSink;
import org.oscim.tiling.ITileDataSource;
import org.oscim.tiling.QueryResult;
import org.oscim.tiling.TileSource;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import javax.imageio.ImageIO;

import static org.oscim.backend.GLAdapter.gl;

/**
 * Shows raster tiles that exist up to zoom 8 at higher zoom levels, many times, and counts how
 * often a part of the screen stays empty after everything is loaded. Then it exits.
 * <p>
 * -Ddeclared=true: the tile source knows its last zoom level, otherwise it claims the default range<br>
 * -Druns, -Dseed, -Ddelay=&lt;max ms per tile&gt;<br>
 * -Dfirst, -Dlast: only these series, five for each mode<br>
 * -Dmbtiles=&lt;file with zoom 1 to 8&gt;: needs an SQLite JDBC driver, otherwise tiles are generated<br>
 * -Dout=&lt;folder&gt;: save a picture of the first hole of each series
 */
public class BitmapTileHolesTest extends GdxMapApp {

    private static final int DATA_ZOOM = 8;
    private static final int BACKGROUND = 0xffff00ff;
    private static final int IDLE_FRAMES = 6;

    private static final boolean DECLARED = Boolean.getBoolean("declared");
    private static final int RUNS = Integer.getInteger("runs", 40);
    private static final long SEED = Long.getLong("seed", 1);
    private static final int DELAY = Integer.getInteger("delay", 60);
    private static final String MBTILES = System.getProperty("mbtiles");
    private static final String OUT = System.getProperty("out");

    /**
     * START: new layer at the position.
     * CLEAR: the same, and the map is cleared while it loads.
     * ZOOM: new layer at zoom 8.2, zoom in when it is loaded.
     * FAST: like ZOOM, but zoom in while the first tiles are still loading.
     * MOVE: like START, then the map is moved by one and a half screens in small steps.
     * ZOOM_MOVE: like ZOOM, then like MOVE.
     */
    private enum Mode {START, CLEAR, ZOOM, FAST, MOVE, ZOOM_MOVE}

    private static final double[][] ZOOMS = {{8, 9}, {9, 9.58}, {9.59, 10}, {10, 11}, {11, 12}};

    private static final int LAST = Integer.getInteger("last", ZOOMS.length * Mode.values().length);

    private final AtomicInteger mQueries = new AtomicInteger();
    private final AtomicInteger mMissing = new AtomicInteger();

    private Random mRandom;
    private BitmapTileLayer mLayer;
    private int mSeries = Integer.getInteger("first", 0), mRun, mStep, mIdle, mHoles;
    private double mZoom, mShare;
    private long mClearAt;
    private ByteBuffer mPixels;

    @Override
    public void createLayers() {
        MapRenderer.setBackgroundColor(BACKGROUND);
        System.out.println("RESULT declared=" + DECLARED + " runs=" + RUNS + " seed=" + SEED + " delay=" + DELAY
                + " data=" + (MBTILES == null ? "generated" : "file"));
        mRandom = new Random(SEED);
        startRun();
    }

    private Mode mode() {
        return Mode.values()[mSeries / ZOOMS.length];
    }

    private void startRun() {
        if (mLayer != null) {
            mMap.layers().remove(mLayer);
            mLayer.clearTileMemoryCache();
            mLayer.onDetach();
        }
        mLayer = new BitmapTileLayer(mMap, DECLARED ? new Source(1, DATA_ZOOM) : new Source());

        double[] range = ZOOMS[mSeries % ZOOMS.length];
        mZoom = range[0] + mRandom.nextDouble() * (range[1] - range[0]);
        double lat = -55 + mRandom.nextDouble() * 115, lon = -170 + mRandom.nextDouble() * 340;
        double zoom = mode() == Mode.ZOOM || mode() == Mode.FAST || mode() == Mode.ZOOM_MOVE ? 8.2 : mZoom;
        mMap.layers().add(mLayer);
        mMap.setMapPosition(new MapPosition(lat, lon, Math.pow(2, zoom)));
        mMap.clearMap();
        mClearAt = mode() == Mode.CLEAR ? System.currentTimeMillis() + mRandom.nextInt(DELAY * 4 + 1) : 0;
        mStep = mode() == Mode.FAST ? 1 : 0;
        mIdle = 0;
    }

    @Override
    public void render() {
        super.render();
        Gdx.graphics.requestRendering();

        if (mClearAt > 0) {
            if (System.currentTimeMillis() < mClearAt)
                return;
            mClearAt = 0;
            mMap.clearMap();
            mIdle = 0;
            return;
        }

        /* while zooming and moving, tiles are requested faster than they are loaded */
        if ((mode() == Mode.MOVE && mStep > 0 || mode() == Mode.ZOOM_MOVE && mStep > 20) && mStep < 50) {
            mStep++;
            mMap.viewport().moveMap(-40, -20);
            mMap.updateMap(true);
            mIdle = 0;
            return;
        }
        if ((mode() == Mode.ZOOM || mode() == Mode.FAST || mode() == Mode.ZOOM_MOVE) && mStep > 0 && mStep <= 20) {
            MapPosition pos = mMap.getMapPosition();
            pos.setScale(Math.pow(2, 8.2 + (mZoom - 8.2) * mStep++ / 20));
            mMap.setMapPosition(pos);
            mIdle = 0;
            return;
        }

        if (mLayer.getManager().hasTileJobs() || mQueries.get() > 0)
            mIdle = 0;
        if (++mIdle < IDLE_FRAMES)
            return;

        if (mStep == 0 && mode() != Mode.START && mode() != Mode.CLEAR) {
            /* MOVE does not zoom */
            mStep = mode() == Mode.MOVE ? 21 : 1;
            return;
        }
        endRun();
    }

    private void endRun() {
        double share = countBackground();
        if (share > 0.001) {
            if (mHoles++ == 0 && OUT != null)
                save(new File(OUT, mode() + "-" + ZOOMS[mSeries % ZOOMS.length][0] + (DECLARED ? "-declared" : "") + ".png"));
            mShare += share;
        }
        if (++mRun == RUNS) {
            double[] range = ZOOMS[mSeries % ZOOMS.length];
            System.out.printf("RESULT %-9s zoom %5.2f-%5.2f: holes in %2d of %d runs, empty %3.0f%% of the screen on average, %d queries without data%n",
                    mode(), range[0], range[1], mHoles, RUNS, mHoles == 0 ? 0 : 100 * mShare / mHoles, mMissing.getAndSet(0));
            mRun = mHoles = 0;
            mShare = 0;
            if (++mSeries == LAST) {
                Gdx.app.exit();
                return;
            }
        }
        startRun();
    }

    /**
     * @return share of the screen from 0 to 1
     */
    private double countBackground() {
        int w = Gdx.graphics.getWidth(), h = Gdx.graphics.getHeight();
        if (mPixels == null)
            mPixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        mPixels.clear();
        gl.readPixels(0, 0, w, h, GL.RGBA, GL.UNSIGNED_BYTE, mPixels);
        int count = 0;
        for (int i = 0; i < w * h * 4; i += 4)
            if ((mPixels.get(i) & 0xff) > 250 && (mPixels.get(i + 1) & 0xff) < 5 && (mPixels.get(i + 2) & 0xff) > 250)
                count++;
        return count / (double) (w * h);
    }

    private void save(File file) {
        int w = Gdx.graphics.getWidth(), h = Gdx.graphics.getHeight();
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = ((h - 1 - y) * w + x) * 4;
                img.setRGB(x, y, (mPixels.get(i) & 0xff) << 16 | (mPixels.get(i + 1) & 0xff) << 8
                        | mPixels.get(i + 2) & 0xff);
            }
        try {
            ImageIO.write(img, "png", file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private class Source extends TileSource {

        /**
         * With the default zoom range.
         */
        Source() {
        }

        Source(int zoomMin, int zoomMax) {
            super(zoomMin, zoomMax);
        }

        @Override
        public ITileDataSource getDataSource() {
            return new DataSource();
        }

        @Override
        public OpenResult open() {
            return OpenResult.SUCCESS;
        }

        @Override
        public void close() {
        }
    }

    /**
     * Each loader thread has its own.
     */
    private class DataSource implements ITileDataSource {

        private Connection mConnection;

        @Override
        public synchronized void query(MapTile tile, ITileDataSink sink) {
            mQueries.incrementAndGet();
            QueryResult result = QueryResult.FAILED;
            try {
                if (DELAY > 0)
                    Thread.sleep(new Random(SEED + 31L * (31L * tile.tileX + tile.tileY) + tile.zoomLevel).nextInt(DELAY));
                Bitmap bitmap = tile.zoomLevel > DATA_ZOOM ? null : MBTILES == null ? generate(tile) : read(tile);
                if (bitmap == null) {
                    mMissing.incrementAndGet();
                } else {
                    sink.setTileImage(bitmap);
                    result = QueryResult.SUCCESS;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (SQLException | IOException e) {
                e.printStackTrace();
            } finally {
                sink.completed(result);
                mQueries.decrementAndGet();
            }
        }

        private Bitmap generate(MapTile tile) {
            Bitmap bitmap = CanvasAdapter.newBitmap(Tile.SIZE, Tile.SIZE, 0);
            Canvas canvas = CanvasAdapter.newCanvas();
            canvas.setBitmap(bitmap);
            canvas.fillRectangle(0, 0, Tile.SIZE, Tile.SIZE,
                    Color.get(40 * (tile.tileX % 4), 100 + 40 * (tile.tileY % 4), 25 * tile.zoomLevel));
            return bitmap;
        }

        private Bitmap read(MapTile tile) throws SQLException, IOException {
            if (mConnection == null)
                mConnection = DriverManager.getConnection("jdbc:sqlite:" + MBTILES);
            try (PreparedStatement statement = mConnection.prepareStatement(
                    "SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?")) {
                statement.setInt(1, tile.zoomLevel);
                statement.setInt(2, tile.tileX);
                /* rows are counted from the south */
                statement.setInt(3, (1 << tile.zoomLevel) - 1 - tile.tileY);
                try (ResultSet rows = statement.executeQuery()) {
                    return rows.next() ? CanvasAdapter.decodeBitmap(new ByteArrayInputStream(rows.getBytes(1))) : null;
                }
            }
        }

        @Override
        public void dispose() {
        }

        @Override
        public void cancel() {
        }
    }

    public static void main(String[] args) {
        GdxMapApp.init();
        Lwjgl3ApplicationConfiguration config = getConfig("BitmapTileHolesTest");
        config.setForegroundFPS(60);
        config.useVsync(false);
        GdxMapApp.run(new BitmapTileHolesTest(), config, Tile.SIZE);
    }
}
