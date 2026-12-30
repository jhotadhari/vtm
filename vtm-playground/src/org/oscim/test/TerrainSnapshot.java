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
import com.badlogic.gdx.graphics.glutils.GLVersion;
import org.mapsforge.map.awt.graphics.AwtGraphicFactory;
import org.mapsforge.map.elevation.ElevationAPI;
import org.mapsforge.map.layer.hills.AdaptiveClasyHillShading;
import org.mapsforge.map.layer.hills.DemFolderFS;
import org.oscim.backend.GL;
import org.oscim.backend.CanvasAdapter;
import org.oscim.backend.canvas.Bitmap;
import org.oscim.backend.canvas.Canvas;
import org.oscim.backend.canvas.Color;
import org.oscim.core.GeoPoint;
import org.oscim.core.MapPosition;
import org.oscim.core.MercatorProjection;
import org.oscim.core.Point;
import org.oscim.core.Tile;
import org.oscim.gdx.GdxMapApp;
import org.oscim.layers.LocationLayer;
import org.oscim.layers.PathLayer;
import org.oscim.layers.tile.bitmap.BitmapTileLayer;
import org.oscim.layers.tile.terrain.ElevationSource;
import org.oscim.layers.tile.terrain.TerrainLayer;
import org.oscim.layers.tile.terrain.TerrainRenderer;
import org.oscim.layers.tile.vector.VectorTileLayer;
import org.oscim.layers.tile.vector.labeling.LabelLayer;
import org.oscim.layers.marker.ItemizedLayer;
import org.oscim.layers.marker.MarkerInterface;
import org.oscim.layers.marker.MarkerItem;
import org.oscim.layers.marker.MarkerSymbol;
import org.oscim.layers.vector.VectorLayer;
import org.oscim.layers.vector.geometries.CircleDrawable;
import org.oscim.layers.vector.geometries.LineDrawable;
import org.oscim.layers.vector.geometries.PolygonDrawable;
import org.oscim.layers.vector.geometries.Style;
import org.oscim.map.Ground;
import org.oscim.map.ViewController;
import org.oscim.map.Viewport;
import org.oscim.theme.ExternalRenderTheme;
import org.oscim.theme.ThemeLoader;
import org.oscim.theme.internal.VtmThemes;
import org.oscim.tiling.source.hills.HillshadingTileSource;
import org.oscim.tiling.source.mapfile.MapFileTileSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.oscim.backend.GLAdapter.gl;

/**
 * Renders fixed map positions without user input, saves each as PNG when the picture has
 * stopped changing, and exits.
 * <p>
 * Arguments: output folder, HGT folder, map file. The positions are made for Andorra (N42E001.hgt).
 * With "-" instead of the output folder it stays open and can be used with mouse and keyboard.
 * <p>
 * With -Dtheme=&lt;XML file&gt; it uses that theme.
 * <p>
 * With -Dvector it also shows lines and shapes of a VectorLayer, and with -Dsegments=&lt;number&gt; a long
 * line of as many drawables.
 * <p>
 * With -Dcursor=&lt;size&gt; it shows a cursor on the ground, at positions made for that,
 * and with -Dnocursor the same positions without it.
 * <p>
 * With -Dworld=&lt;MBTiles file with zoom 1 to 8&gt; it shows raster tiles and becomes a globe.
 */
public class TerrainSnapshot extends GdxMapApp {

    /**
     * A picture is complete when it stays the same for this time.
     */
    private static final long STABLE_MS = Integer.getInteger("stable", 8000);
    private static final long MIN_MS = 5000;
    private static final long TIMEOUT_MS = 60000;

    static final double SUMMIT_LAT = 42.5917, SUMMIT_LON = 1.4444;

    private static class Shot {
        final String name;
        final double lat, lon, zoom;
        final float bearing, tilt;

        Shot(String name, double lat, double lon, double zoom, float bearing, float tilt) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            this.zoom = zoom;
            this.bearing = bearing;
            this.tilt = tilt;
        }
    }

    private static final String WORLD = System.getProperty("world");

    private static final Shot[] GLOBE_SHOTS = {
            new Shot("g01-z2", 20, 10, 2, 0, 0),
            new Shot("g02-z2-andorra", 42.5, 1.5, 2, 0, 0),
            new Shot("g03-z2-north", 80, 10, 2, 0, 0),
            new Shot("g04-z2-south", -80, 10, 2, 0, 0),
            new Shot("g05-z3-date-line", 0, 179.5, 3, 0, 0),
            new Shot("g06-z3-tilt60", 42.5, 1.5, 3, 30, 60),
            new Shot("g07-z4.5-tilt65", 42.5, 1.5, 4.5, 0, 65),
            /* the change to the flat map, for the latitude of Andorra */
            new Shot("g08-z4.5", 42.5, 1.5, 4.5, 0, 0),
            new Shot("g09-z5.1", 42.5, 1.5, 5.1, 0, 0),
            new Shot("g10-z5.1-tilt65", 42.5, 1.5, 5.1, 0, 65),
            new Shot("g11-z5.6", 42.5, 1.5, 5.6, 0, 0),
            new Shot("g12-z5.6-tilt65", 42.5, 1.5, 5.6, 0, 65),
            new Shot("g13-z6-date-line", -17, 179.9, 6, 0, 0),
            new Shot("g14-z10-tilt60", 42.55, 1.5, 10, 0, 60),
            new Shot("g15-z13-tilt60", SUMMIT_LAT, SUMMIT_LON, 13, 0, 60),
    };

    private static final int CURSOR = Integer.getInteger("cursor", 0);

    private static final Shot[] CURSOR_SHOTS = {
            new Shot("c01-top", 42.580, 1.465, 14, 0, 0),
            new Shot("c02-top-turned", 42.580, 1.465, 14, 70, 0),
            new Shot("c03-slope-tilt60", 42.580, 1.465, 14, 0, 60),
            new Shot("c04-slope-tilt60-turned", 42.580, 1.465, 14, 70, 60),
            /* a marker stands there */
            new Shot("c05-summit-tilt65", SUMMIT_LAT, SUMMIT_LON, 15, 0, 65),
            /* partly and completely behind the summit */
            new Shot("c06-behind-100m", SUMMIT_LAT + 0.0009, SUMMIT_LON, 15, 0, 65),
            new Shot("c07-behind-300m", SUMMIT_LAT + 0.0027, SUMMIT_LON, 15, 0, 65),
            new Shot("c08-wall-tilt65", 42.476, 1.474, 17, 0, 65),
            new Shot("c09-z18-tilt65", 42.5880, 1.4490, 18, 160, 65),
    };

    private static final Shot[] CURSOR_GLOBE_SHOTS = {
            new Shot("d01-z2", 20, 10, 2, 0, 0),
            new Shot("d02-z2-north", 84, 10, 2, 0, 0),
            new Shot("d03-z2-north-tilt60", 84, 10, 2, 40, 60),
            new Shot("d04-z3-date-line-tilt60", 0, 179.9, 3, 0, 60),
            new Shot("d05-z5.6-tilt65", 42.5, 1.5, 5.6, 30, 65),
            new Shot("d06-z7-tilt65", 42.5, 1.5, 7, 0, 65),
    };

    private static final String ONLY = System.getProperty("only", "");

    private static final Shot[] SHOTS = CURSOR > 0 ? WORLD != null ? CURSOR_GLOBE_SHOTS : CURSOR_SHOTS
            : WORLD != null ? GLOBE_SHOTS : new Shot[]{
            new Shot("1-top-z14", 42.580, 1.465, 14, 0, 0),
            new Shot("2-tilt60-z14", 42.580, 1.465, 14, 0, 60),
            new Shot("3-tilt60-z14.6-turned", 42.580, 1.465, 14.6, 70, 60),
            new Shot("4-tilt45-z12", 42.550, 1.520, 12, 0, 45),
            new Shot("5-tilt65-z15-summit", SUMMIT_LAT, SUMMIT_LON, 15, -45, 65),
            new Shot("6-tilt65-z18-slope", 42.5880, 1.4490, 18, 160, 65),
            /* where the ground behind the center is higher than the viewer */
            new Shot("7-tilt65-z17-wall", 42.476, 1.474, 17, 0, 65),
            new Shot("8-tilt65-z17-wall", 42.632, 1.682, 17, 0, 65),
            new Shot("9-tilt60-z16-wall", 42.476, 1.474, 16, 0, 60),
    };

    private static final boolean TERRAIN = !Boolean.getBoolean("flat");
    private static final boolean LABELS = !Boolean.getBoolean("nolabels");
    private static final boolean DEBUG_HEIGHT = Boolean.getBoolean("heights");

    private static final boolean SLOW = Boolean.getBoolean("slow");
    private volatile int mCalls;
    private static final boolean FLIGHT = Boolean.getBoolean("flight");
    private static final double FLIGHT_SECONDS = 15;

    private long mFlightStart;
    private int mFlight;
    private final List<Double> mTimes = new ArrayList<>();

    private final File mOut, mHgt, mMapFile;
    private TerrainLayer mTerrain;
    private VectorLayer mVector;
    private Style mStyle;

    private int mShot = -1;
    private long mShotStart, mStableSince;
    private int mFrames;
    private int[] mReference;
    private ByteBuffer mPixels;

    private TerrainSnapshot(File out, File hgt, File mapFile) {
        mOut = out;
        mHgt = hgt;
        mMapFile = mapFile;
    }

    @Override
    protected void initGLAdapter(GLVersion version) {
        /* the size on a phone depends on the density of its display */
        Tile.SIZE = Integer.getInteger("tile", Tile.SIZE);
        super.initGLAdapter(version);
    }

    @Override
    public void createLayers() {
        VectorTileLayer base = null;
        if (WORLD != null) {
            mMap.setBaseMap(new BitmapTileLayer(mMap, new MbtilesTileSource(new File(WORLD), 1, 8)));
            if (LABELS) {
                base = new VectorTileLayer(mMap, new WorldLabels());
                base.setTheme(ThemeLoader.load(WorldLabels.getTheme()));
                mMap.layers().add(base);
            }
        } else {
            MapFileTileSource source = new MapFileTileSource();
            source.setMapFile(mMapFile.getAbsolutePath());
            base = mMap.setBaseMap(source);
            String theme = System.getProperty("theme");
            if (theme == null)
                mMap.setTheme(VtmThemes.MOTORIDER);
            else
                mMap.setTheme(new ExternalRenderTheme(theme));
        }

        HillshadingTileSource hillshading = new HillshadingTileSource(Viewport.MIN_ZOOM_LEVEL, Viewport.MAX_ZOOM_LEVEL,
                new DemFolderFS(mHgt), new AdaptiveClasyHillShading(), 128, Color.BLACK, AwtGraphicFactory.INSTANCE);
        mMap.layers().add(new BitmapTileLayer(mMap, hillshading, 150));

        PathLayer track = new PathLayer(mMap, Color.RED, 6);
        track.setPoints(Arrays.asList(
                new GeoPoint(42.5720, 1.4840), new GeoPoint(42.5765, 1.4760), new GeoPoint(42.5790, 1.4690),
                new GeoPoint(42.5830, 1.4640), new GeoPoint(42.5850, 1.4560), new GeoPoint(42.5890, 1.4510),
                new GeoPoint(SUMMIT_LAT, SUMMIT_LON)));
        if (Boolean.getBoolean("vector"))
            mMap.layers().add(createVectorLayer(track.getPoints()));
        else
            mMap.layers().add(track);

        if (LABELS && base != null)
            mMap.layers().add(new LabelLayer(mMap, base));

        if (LABELS) {
            Bitmap pin = CanvasAdapter.newBitmap(24, 24, 0);
            Canvas canvas = CanvasAdapter.newCanvas();
            canvas.setBitmap(pin);
            canvas.fillRectangle(0, 0, 24, 24, Color.BLUE);
            ItemizedLayer markers = new ItemizedLayer(mMap, new ArrayList<MarkerInterface>(),
                    new MarkerSymbol(pin, MarkerSymbol.HotspotPlace.BOTTOM_CENTER), null);
            for (GeoPoint p : track.getPoints())
                markers.addItem(new MarkerItem("", "", p));
            if (WORLD != null) {
                /* every second one lies on the map instead of standing upright */
                Bitmap flat = CanvasAdapter.newBitmap(24, 24, 0);
                canvas = CanvasAdapter.newCanvas();
                canvas.setBitmap(flat);
                canvas.fillRectangle(0, 0, 24, 24, Color.GREEN);
                MarkerSymbol lying = new MarkerSymbol(flat, MarkerSymbol.HotspotPlace.CENTER, false);
                for (int i = 0; i < WorldLabels.NAMES.length; i++) {
                    MarkerItem item = new MarkerItem("", "", new GeoPoint(WorldLabels.POSITIONS[2 * i],
                            WorldLabels.POSITIONS[2 * i + 1]));
                    if (i % 2 == 1)
                        item.setMarker(lying);
                    markers.addItem(item);
                }
            }
            mMap.layers().add(markers);

            LocationLayer location = new LocationLayer(mMap);
            if (WORLD != null)
                location.setPosition(48.0, 7.8, 150);
            else
                location.setPosition(42.5810, 1.4590, 150);
            mMap.layers().add(location);
        }

        if (TERRAIN) {
            final ElevationAPI elevation = new ElevationAPI(new DemFolderFS(mHgt));
            TerrainRenderer.DEBUG_HEIGHT = DEBUG_HEIGHT;
            TerrainRenderer.TEXTURE_SIZE = Integer.getInteger("texture", TerrainRenderer.TEXTURE_SIZE);
            mTerrain = new TerrainLayer(mMap, new ElevationSource() {
                @Override
                public double getElevation(double latitude, double longitude) {
                    /* about 0.4 seconds per tile */
                    if (SLOW && ++mCalls % 1000 == 0)
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    double h = elevation.getElevation(latitude, longitude);
                    return ElevationAPI.isValid(h) ? h : Double.NaN;
                }
            }, WORLD != null);
            mTerrain.setExaggeration(Float.parseFloat(System.getProperty("exaggeration", "1")));
            if (CURSOR > 0 && !Boolean.getBoolean("nocursor"))
                mTerrain.setCursor(createCursor());
            mMap.layers().add(mTerrain);
        }

        Gdx.graphics.setContinuousRendering(!interactive());
        next();
    }

    /**
     * A frame with a cross, and a filled square in the upper right corner to see how it is turned.
     */
    private static Bitmap createCursor() {
        Bitmap bitmap = CanvasAdapter.newBitmap(CURSOR, CURSOR, 0);
        Canvas canvas = CanvasAdapter.newCanvas();
        canvas.setBitmap(bitmap);
        int line = Math.max(2, CURSOR / 12), end = CURSOR - line, middle = end / 2;
        canvas.fillRectangle(0, 0, CURSOR, line, Color.RED);
        canvas.fillRectangle(0, end, CURSOR, line, Color.RED);
        canvas.fillRectangle(0, 0, line, CURSOR, Color.RED);
        canvas.fillRectangle(end, 0, line, CURSOR, Color.RED);
        canvas.fillRectangle(0, middle, CURSOR, line, Color.RED);
        canvas.fillRectangle(middle, 0, line, CURSOR, Color.RED);
        canvas.fillRectangle(CURSOR * 2 / 3, line, end - CURSOR * 2 / 3, CURSOR / 3 - line, Color.BLUE);
        return bitmap;
    }

    private VectorLayer createVectorLayer(List<GeoPoint> track) {
        VectorLayer layer = new VectorLayer(mMap);
        Style line = Style.builder().fixed(true).strokeColor(Color.RED).strokeWidth(6).build();
        for (int i = 1; i < track.size(); i++)
            layer.add(new LineDrawable(Arrays.asList(track.get(i - 1), track.get(i)), line));
        layer.add(new LineDrawable(Arrays.asList(new GeoPoint(42.565, 1.440), new GeoPoint(42.600, 1.475),
                new GeoPoint(42.565, 1.500)), Style.builder().fixed(true).strokeColor(Color.MAGENTA).strokeWidth(6)
                .stipple(24).stippleColor(Color.WHITE).stippleWidth(1).build()));
        Style area = Style.builder().fixed(true).strokeColor(Color.BLUE).strokeWidth(3).fillColor(Color.BLUE)
                .fillAlpha(0.4f).build();
        layer.add(new PolygonDrawable(Arrays.asList(new GeoPoint(42.584, 1.470), new GeoPoint(42.584, 1.485),
                new GeoPoint(42.575, 1.485), new GeoPoint(42.575, 1.470)), area));
        layer.add(new CircleDrawable(new GeoPoint(SUMMIT_LAT, SUMMIT_LON), 0.5, area));

        /* across the world, and at both sides of the date line */
        layer.add(new LineDrawable(Arrays.asList(new GeoPoint(51.5, -0.1), new GeoPoint(28.6, 77.2)), line));
        layer.add(new LineDrawable(Arrays.asList(new GeoPoint(-17.0, 170.0), new GeoPoint(-17.0, 180.0)), line));
        layer.add(new LineDrawable(Arrays.asList(new GeoPoint(-17.0, -180.0), new GeoPoint(-17.0, -170.0)), line));
        layer.add(new PolygonDrawable(Arrays.asList(new GeoPoint(30.0, 0.0), new GeoPoint(30.0, 25.0),
                new GeoPoint(10.0, 25.0), new GeoPoint(10.0, 0.0)), area));

        int n = Integer.getInteger("segments", 0);
        GeoPoint last = null;
        for (int i = 0; i <= n && n > 0; i++) {
            double a = i * 2 * Math.PI / 5000, radius = 0.02 + 0.015 * i / n + 0.0005 * Math.sin(20 * a);
            GeoPoint p = new GeoPoint(42.56 + radius * Math.sin(a), 1.50 + 1.3 * radius * Math.cos(a));
            if (last != null)
                layer.add(new LineDrawable(Arrays.asList(last, p), line));
            last = p;
        }
        mVector = layer;
        mStyle = line;
        return layer;
    }

    private boolean interactive() {
        return "-".equals(mOut.getPath());
    }

    private void next() {
        if (interactive())
            mShot = 0;
        if (++mShot == SHOTS.length) {
            Gdx.app.exit();
            return;
        }
        Shot s = SHOTS[mShot];
        if (!interactive() && !s.name.matches(ONLY + ".*")) {
            next();
            return;
        }
        MapPosition pos = new MapPosition(s.lat, s.lon, Math.pow(2, s.zoom));
        pos.setBearing(s.bearing);
        pos.setTilt(s.tilt);
        mMap.setMapPosition(pos);
        mShotStart = mStableSince = System.currentTimeMillis();
        mFrames = 0;
    }

    /**
     * Moves the map for some seconds, once to fill the caches and once more to measure.
     */
    private void fly() {
        long now = System.nanoTime();
        if (mFlightStart == 0) {
            mFlightStart = now;
            mTimes.clear();
        }
        double t = (now - mFlightStart) / 1e9 / FLIGHT_SECONDS;
        if (t > 1) {
            mFlightStart = 0;
            if (++mFlight == 2) {
                Collections.sort(mTimes);
                double sum = 0;
                for (double ms : mTimes)
                    sum += ms;
                int n = mTimes.size();
                System.out.printf("SHOT flight: %d frames, mean %.1f ms, median %.1f, 95%% %.1f, 99%% %.1f, max %.1f%n",
                        n, sum / n, mTimes.get(n / 2), mTimes.get(n * 95 / 100), mTimes.get(n * 99 / 100), mTimes.get(n - 1));
                if (mTerrain != null)
                    System.out.println("SHOT   textures " + ((TerrainRenderer) mTerrain.tileRenderer()).getTextureCount()
                            + " of " + TerrainRenderer.TEXTURE_SIZE + ", drawn "
                            + ((TerrainRenderer) mTerrain.tileRenderer()).getDrawnTextures() + " times");
                Gdx.app.exit();
            }
            return;
        }
        if (Boolean.getBoolean("append") && mVector != null && mTimes.size() % 30 == 0) {
            /* like a recording */
            double d = mTimes.size() / 30 * 0.0002;
            mVector.add(new LineDrawable(Arrays.asList(new GeoPoint(42.56, 1.50 + d), new GeoPoint(42.56, 1.5002 + d)),
                    mStyle));
            mVector.update();
        }
        double a = 2 * Math.PI * t;
        MapPosition pos = new MapPosition(42.56 + 0.03 * Math.sin(a), 1.50 + 0.04 * Math.cos(a),
                Math.pow(2, 14 + 0.9 * Math.sin(2 * a)));
        pos.setBearing((float) (60 * Math.sin(a)));
        pos.setTilt(55);
        mMap.setMapPosition(pos);

        long start = System.nanoTime();
        super.render();
        gl.finish();
        mTimes.add((System.nanoTime() - start) / 1e6);
    }

    /**
     * Drags the map past a steep slope and prints how evenly the tilt follows.
     */
    private void drag() {
        ViewController v = mMap.viewport();
        long now = System.currentTimeMillis();
        if (mFrames++ == 0) {
            MapPosition pos = new MapPosition(42.490, 1.474, 1 << 17);
            pos.setTilt(65);
            mMap.setMapPosition(pos);
            mShotStart = now;
        }
        super.render();
        if (now - mShotStart < 8000) {
            mStableSince = now;
            return;
        }
        if (now - mShotStart > 33000) {
            float min = 90, down = 0, up = 0;
            for (int i = 1; i < mTimes.size(); i++) {
                float tilt = mTimes.get(i).floatValue(), step = tilt - mTimes.get(i - 1).floatValue();
                min = Math.min(min, tilt);
                down = Math.min(down, step);
                up = Math.max(up, step);
            }
            System.out.println("SHOT drag: " + mTimes.size() + " frames, lowest tilt " + min + ", last "
                    + mTimes.get(mTimes.size() - 1) + ", largest step down " + down + ", up " + up);
            Gdx.app.exit();
            return;
        }
        mTimes.add((double) mMap.getMapPosition().getTilt());
        v.moveMap(0, -(now - mStableSince) * 0.4f);
        mStableSince = now;
        mMap.updateMap(true);
    }

    /**
     * Zooms in and out and saves the brightness of each frame in a coarse raster, to find tiles
     * that flicker, and the frames themselves around the zoom levels.
     */
    private void zoom() {
        long now = System.currentTimeMillis();
        if (mFrames++ == 0) {
            mShotStart = now;
            try {
                mRaster = new PrintWriter(new File(mOut, "zoom.csv"));
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
        /* the same step for each frame, however long it takes */
        double t = now - mShotStart < 10000 ? -1 : mZoomFrames++ / 60.0;
        /* two times in and out, 5 seconds each way, with a rest at the end */
        double phase = Math.max(0, Math.min(20, t)) / 5;
        double part = phase % 2 < 1 ? phase % 2 : 2 - phase % 2;
        MapPosition pos = new MapPosition(42.580, 1.465, Math.pow(2, ZOOM_FROM + (ZOOM_TO - ZOOM_FROM) * part));
        pos.setTilt(Integer.getInteger("tilt", 50));
        mMap.setMapPosition(pos);
        super.render();
        if (t < 0)
            return;
        if (t > 23) {
            mRaster.close();
            Gdx.app.exit();
            return;
        }
        int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
        if (mPixels == null)
            mPixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        mPixels.clear();
        gl.readPixels(0, 0, w, h, GL.RGBA, GL.UNSIGNED_BYTE, mPixels);
        int holes = 0;
        StringBuilder cells = new StringBuilder();
        for (int cy = 0; cy < 48; cy++)
            for (int cx = 0; cx < 64; cx++) {
                int sum = 0, n = 0;
                for (int y = cy * h / 48; y < (cy + 1) * h / 48; y += 4)
                    for (int x = cx * w / 64; x < (cx + 1) * w / 64; x += 4) {
                        int i = (y * w + x) * 4;
                        sum += (mPixels.get(i) & 0xff) + (mPixels.get(i + 1) & 0xff);
                        n++;
                        if (DEBUG_HEIGHT && (mPixels.get(i + 2) & 0xff) > 8)
                            holes++;
                    }
                cells.append(',').append(sum / 2 / n);
            }
        mRaster.println(mFrames + "," + t + "," + pos.getZoom() + "," + holes * 16 + cells);
        if (Boolean.getBoolean("frames") && t < 10)
            save(w, h, new File(mOut, String.format("f%04d.png", mFrames)));
    }

    private static final double ZOOM_FROM = Double.parseDouble(System.getProperty("from", "13.4"));
    private static final double ZOOM_TO = Double.parseDouble(System.getProperty("to", "15.6"));

    private PrintWriter mRaster;
    private int mZoomFrames;

    /**
     * Drags the globe from the equator to the north and back and prints whether it keeps its size.
     */
    private void turn() {
        super.render();
        ViewController v = mMap.viewport();
        if (mFrames++ < 60) {
            mMap.setMapPosition(new MapPosition(0, 0, Math.pow(2, 3.5)));
            return;
        }
        int step = mFrames - 61;
        if (step < 400)
            v.moveMap(0, step < 200 ? 10 : -10);
        mMap.updateMap(true);
        MapPosition pos = mMap.getMapPosition();
        if (step % 50 == 0)
            System.out.println("SHOT turn " + step + ": latitude " + pos.getLatitude() + ", zoom " + pos.getZoom()
                    + ", radius " + (v.getGlobe() == null ? "flat" : v.getGlobe().radius)
                    + ", textures drawn " + ((TerrainRenderer) mTerrain.tileRenderer()).getDrawnTextures());
        if (step == 20 || step == 60 || step == 90) {
            int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
            mPixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            gl.readPixels(0, 0, w, h, GL.RGBA, GL.UNSIGNED_BYTE, mPixels);
            save(w, h, new File(mOut, "turn" + step + ".png"));
        }
        if (step == 400)
            Gdx.app.exit();
    }

    /**
     * Switches the terrain off and on and frees its textures, like an app does. The first and the
     * last two pictures must be the same.
     */
    private void toggle() {
        if (mFrames++ == 0) {
            MapPosition pos = new MapPosition(42.580, 1.465, 1 << 14);
            pos.setTilt(60);
            mMap.setMapPosition(pos);
            mShotStart = System.currentTimeMillis();
        }
        super.render();
        if (System.currentTimeMillis() - mShotStart < 15000)
            return;
        mShotStart = System.currentTimeMillis();
        int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
        mPixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        gl.readPixels(0, 0, w, h, GL.RGBA, GL.UNSIGNED_BYTE, mPixels);
        save(w, h, new File(mOut, "toggle" + mZoomFrames + ".png"));
        TerrainRenderer r = (TerrainRenderer) mTerrain.tileRenderer();
        System.out.println("SHOT toggle " + mZoomFrames + ": textures " + r.getTextureCount() + ", ground "
                + (mMap.viewport().getGround() != null) + ", gl error " + gl.getError());
        switch (mZoomFrames++) {
            case 0:
                mMap.layers().remove(mTerrain);
                break;
            case 1:
                mMap.layers().add(mTerrain);
                break;
            case 2:
                r.releaseTextures();
                System.out.println("SHOT released: textures " + r.getTextureCount());
                break;
            default:
                Gdx.app.exit();
        }
        mMap.updateMap(true);
    }

    @Override
    public void render() {
        if (Boolean.getBoolean("toggle")) {
            toggle();
            return;
        }
        if (Boolean.getBoolean("turn")) {
            turn();
            return;
        }
        if (Boolean.getBoolean("zoom")) {
            zoom();
            return;
        }
        if (Boolean.getBoolean("drag")) {
            drag();
            return;
        }
        if (FLIGHT) {
            fly();
            return;
        }
        super.render();
        if (interactive() || mShot >= SHOTS.length)
            return;

        mFrames++;
        int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
        if (mPixels == null || mPixels.capacity() != w * h * 4)
            mPixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        mPixels.clear();
        gl.readPixels(0, 0, w, h, GL.RGBA, GL.UNSIGNED_BYTE, mPixels);
        mPixels.clear();

        long now = System.currentTimeMillis();
        if (changedPixels() > w * h / 200) {
            mReference = new int[w * h];
            mPixels.asIntBuffer().get(mReference);
            mStableSince = now;
        }
        boolean timeout = now - mShotStart > TIMEOUT_MS;
        if (!timeout && (now - mShotStart < MIN_MS || now - mStableSince < STABLE_MS))
            return;

        System.out.println("SHOT   tilt " + mMap.getMapPosition().getTilt() + " of " + SHOTS[mShot].tilt);
        checkTaps(w, h);
        if (WORLD != null && LABELS)
            checkMarkers(w, h);
        save(w, h, new File(mOut, SHOTS[mShot].name + ".png"));
        Runtime rt = Runtime.getRuntime();
        System.out.println("SHOT " + SHOTS[mShot].name + (timeout ? " TIMEOUT, still changing" : " ok")
                + " after " + (mStableSince - mShotStart) + " ms, " + (now - mShotStart) / mFrames + " ms/frame, heap "
                + (rt.totalMemory() - rt.freeMemory() >> 20) + " MB");
        if (mTerrain != null) {
            TerrainRenderer r = (TerrainRenderer) mTerrain.tileRenderer();
            System.out.println("SHOT   base " + r.getBase() + " m, " + r.getTextureCount() + " textures, drawn "
                    + r.getDrawnTextures() + " times");
        }
        next();
    }

    /**
     * Labels never come to rest completely, so a few pixels may differ.
     */
    private int changedPixels() {
        IntBuffer pixels = mPixels.asIntBuffer();
        if (mReference == null || mReference.length != pixels.capacity())
            return Integer.MAX_VALUE;
        int changed = 0;
        for (int i = 0; i < mReference.length; i++)
            if (mReference[i] != pixels.get(i))
                changed++;
        return changed;
    }

    /**
     * Points of the screen to the map and back. When the heights are shown, also compare them.
     */
    private void checkTaps(int w, int h) {
        Point map = new Point(), screen = new Point();
        int count = 0, off = 0, wrongHeight = 0;
        for (int y = 20; y < h; y += 20)
            for (int x = 20; x < w; x += 20) {
                /* beside the globe */
                int pixel = ((h - 1 - y) * w + x) * 4;
                if (WORLD != null && (mPixels.get(pixel) & 0xff) == 0x0b && (mPixels.get(pixel + 1) & 0xff) == 0x10)
                    continue;
                mMap.viewport().fromScreenPoint(x, y, map);
                mMap.viewport().toScreenPoint(map.x, map.y, false, screen);
                count++;
                if (Math.hypot(screen.x - x, screen.y - y) > 2) {
                    off++;
                    if (Boolean.getBoolean("printtaps"))
                        System.out.println("TAP " + x + " " + y + " -> " + map.x + " " + map.y + " -> " + screen.x + " " + screen.y);
                }
                Ground ground = mMap.viewport().getGround();
                if (DEBUG_HEIGHT && ground != null) {
                    int i = ((h - 1 - y) * w + x) * 4;
                    int shown = (mPixels.get(i) & 0xff) << 8 | mPixels.get(i + 1) & 0xff;
                    if (!(Math.abs(shown - ground.getElevation(map.x, map.y)) < 10))
                        wrongHeight++;
                }
            }
        System.out.println("SHOT   taps: " + count + ", more than 2 pixels off: " + off
                + (DEBUG_HEIGHT ? ", other height than shown: " + wrongHeight : ""));
    }

    /**
     * Whether the markers of the cities are where the viewport says, and only those that can be seen.
     */
    private void checkMarkers(int w, int h) {
        int right = 0, hidden = 0;
        StringBuilder wrong = new StringBuilder();
        Point p = new Point();
        for (int i = 0; i < WorldLabels.NAMES.length; i++) {
            MercatorProjection.project(new GeoPoint(WorldLabels.POSITIONS[2 * i], WorldLabels.POSITIONS[2 * i + 1]), p);
            boolean behind = mMap.viewport().isHidden(p.x, p.y);
            mMap.viewport().toScreenPoint(p.x, p.y, false, p);
            /* the upright ones stand on their position */
            int x = (int) p.x, y = (int) p.y - (i % 2 == 0 ? 12 : 0);
            if (x < 0 || y < 0 || x >= w || y >= h)
                continue;
            int at = ((h - 1 - y) * w + x) * 4;
            int r = mPixels.get(at) & 0xff, g = mPixels.get(at + 1) & 0xff, b = mPixels.get(at + 2) & 0xff;
            boolean shown = i % 2 == 0 ? r < 40 && g < 40 && b > 215 : r < 40 && g > 215 && b < 40;
            if (behind)
                hidden++;
            if (shown == behind)
                wrong.append(' ').append(WorldLabels.NAMES[i]).append(behind ? " (behind)" : "");
            else
                right++;
        }
        System.out.println("SHOT   markers: right " + right + ", of these hidden " + hidden + ", wrong:" + wrong);
    }

    private void save(int w, int h, File file) {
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

    public static void main(String[] args) {
        if (args.length != 3)
            throw new IllegalArgumentException("expected: <output folder> <hgt folder> <map file>");
        GdxMapApp.init();
        Lwjgl3ApplicationConfiguration config = getConfig("TerrainSnapshot");
        config.useVsync(!FLIGHT);
        config.setWindowedMode(Integer.getInteger("width", 1024), Integer.getInteger("height", 768));
        GdxMapApp.run(new TerrainSnapshot(new File(args[0]), new File(args[1]), new File(args[2])), config, Tile.SIZE);
    }
}
