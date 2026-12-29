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
package org.oscim.android.test;

import android.content.Intent;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.Toast;

import org.mapsforge.map.android.graphics.AndroidGraphicFactory;
import org.mapsforge.map.elevation.ElevationAPI;
import org.mapsforge.map.layer.hills.AdaptiveClasyHillShading;
import org.mapsforge.map.layer.hills.DemFolderFS;
import org.oscim.android.canvas.AndroidBitmap;
import org.oscim.android.tiling.source.mbtiles.MBTilesBitmapTileSource;
import org.oscim.core.GeoPoint;
import org.oscim.core.MapPosition;
import org.oscim.core.Tile;
import org.oscim.layers.GenericLayer;
import org.oscim.layers.PathLayer;
import org.oscim.layers.marker.ItemizedLayer;
import org.oscim.layers.marker.MarkerInterface;
import org.oscim.layers.marker.MarkerItem;
import org.oscim.layers.marker.MarkerSymbol;
import org.oscim.layers.tile.bitmap.BitmapTileLayer;
import org.oscim.layers.tile.terrain.ElevationSource;
import org.oscim.layers.tile.terrain.TerrainLayer;
import org.oscim.layers.tile.terrain.TerrainRenderer;
import org.oscim.layers.tile.vector.OsmTileLayer;
import org.oscim.layers.tile.vector.VectorTileLayer;
import org.oscim.layers.tile.vector.labeling.LabelLayer;
import org.oscim.map.Viewport;
import org.oscim.renderer.GLViewport;
import org.oscim.renderer.LayerRenderer;
import org.oscim.theme.ThemeLoader;
import org.oscim.theme.internal.VtmThemes;
import org.oscim.tiling.source.hills.HillshadingTileSource;
import org.oscim.tiling.source.mapfile.MapFileTileSource;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.oscim.backend.GLAdapter.gl;

/**
 * 3D terrain. Needs a map and elevation data of Andorra in the assets: terrain/andorra.map and
 * terrain/N42E001.hgt.
 * <p>
 * Extras: "flat" (boolean) without terrain, "texture" (int) size of the textures, "flight" (boolean)
 * moves the map and logs the time per frame, "labels" (boolean) false for none.
 * <p>
 * With raster tiles of the whole world, zoom 1 to 8, in world.mbtiles in the external files folder of
 * the app it becomes a globe when it is zoomed out. Extras: "globe" (boolean) false for none, "dive"
 * (boolean) the flight goes from the globe to the mountains and back, "turn" (boolean) it turns the
 * globe, "zoom", "lat", "lon", "tilt" (float) where to start.
 */
public class TerrainActivity extends MapActivity {

    private static final double FLIGHT_SECONDS = 20;

    private TerrainRenderer mTerrain;
    private boolean mFlat;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        mFlat = intent.getBooleanExtra("flat", false);
        TerrainRenderer.TEXTURE_SIZE = intent.getIntExtra("texture", TerrainRenderer.TEXTURE_SIZE);

        final DemFolderFS hgt = new DemFolderFS(new File(getFilesDir(), "terrain"));
        File map;
        try {
            copy("N42E001.hgt");
            map = copy("andorra.map");
        } catch (IOException e) {
            Toast.makeText(this, "No test data in the assets: " + e.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        File world = new File(getExternalFilesDir(null), "world.mbtiles");
        boolean globe = world.exists() && intent.getBooleanExtra("globe", true);
        /* the details of Andorra only from close by */
        int minZoom = globe ? 10 : Viewport.MIN_ZOOM_LEVEL;
        MapFileTileSource source = new MapFileTileSource(minZoom, Viewport.MAX_ZOOM_LEVEL);
        source.setMapFile(map.getAbsolutePath());
        VectorTileLayer base;
        if (globe) {
            mMap.setBaseMap(new BitmapTileLayer(mMap, new MBTilesBitmapTileSource(world.getAbsolutePath(), 17)));
            base = new OsmTileLayer(mMap);
            base.setTileSource(source);
            base.setTheme(ThemeLoader.load(VtmThemes.MOTORIDER));
            mMap.layers().add(base);
        } else {
            base = mMap.setBaseMap(source);
            mMap.setTheme(VtmThemes.MOTORIDER);
        }

        HillshadingTileSource hillshading = new HillshadingTileSource(minZoom, Viewport.MAX_ZOOM_LEVEL,
                hgt, new AdaptiveClasyHillShading(), 128, Color.BLACK, AndroidGraphicFactory.INSTANCE);
        mMap.layers().add(new BitmapTileLayer(mMap, hillshading, 150));

        PathLayer track = new PathLayer(mMap, Color.RED, 6);
        track.setPoints(Arrays.asList(
                new GeoPoint(42.5720, 1.4840), new GeoPoint(42.5765, 1.4760), new GeoPoint(42.5790, 1.4690),
                new GeoPoint(42.5830, 1.4640), new GeoPoint(42.5850, 1.4560), new GeoPoint(42.5890, 1.4510),
                new GeoPoint(42.5917, 1.4444)));
        mMap.layers().add(track);

        if (intent.getBooleanExtra("labels", true))
            mMap.layers().add(new LabelLayer(mMap, base));

        if (globe && intent.getBooleanExtra("labels", true))
            addCities();

        if (!mFlat) {
            final ElevationAPI elevation = new ElevationAPI(hgt);
            TerrainLayer terrain = new TerrainLayer(mMap, new ElevationSource() {
                @Override
                public double getElevation(double latitude, double longitude) {
                    double h = elevation.getElevation(latitude, longitude);
                    return ElevationAPI.isValid(h) ? h : Double.NaN;
                }
            }, globe);
            mTerrain = (TerrainRenderer) terrain.tileRenderer();
            mMap.layers().add(terrain);
        }

        if (intent.getBooleanExtra("flight", false)) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            Flight flight = new Flight();
            mMap.layers().add(1, new GenericLayer(mMap, flight.start));
            mMap.layers().add(new GenericLayer(mMap, flight.end));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Intent intent = getIntent();
        MapPosition pos = new MapPosition(intent.getFloatExtra("lat", 42.580f), intent.getFloatExtra("lon", 1.465f),
                Math.pow(2, intent.getFloatExtra("zoom", 14)));
        pos.setTilt(intent.getFloatExtra("tilt", 60));
        mMap.setMapPosition(pos);
    }

    private void addCities() {
        final String[] names = {"London", "Oslo", "Reykjavik", "Cairo", "Cape Town", "New York", "Rio", "Suva",
                "Honolulu", "Tokyo", "Sydney", "Longyearbyen", "Alert", "McMurdo", "Dakar", "Moscow", "Delhi", "Quito"};
        double[] positions = {51.51, -0.13, 59.91, 10.75, 64.15, -21.94, 30.04, 31.24, -33.92, 18.42, 40.71, -74.01,
                -22.91, -43.17, -18.14, 178.44, 21.31, -157.86, 35.68, 139.69, -33.87, 151.21, 78.22, 15.65,
                82.5, -62.35, -77.85, 166.67, 14.69, -17.45, 55.76, 37.62, 28.61, 77.21, -0.18, -78.47};
        List<MarkerInterface> items = new ArrayList<>();
        for (int i = 0; i < names.length; i++)
            items.add(new MarkerItem(names[i], "", new GeoPoint(positions[2 * i], positions[2 * i + 1])));
        MarkerSymbol symbol = new MarkerSymbol(new AndroidBitmap(BitmapFactory.decodeResource(getResources(),
                R.drawable.marker_poi)), MarkerSymbol.HotspotPlace.BOTTOM_CENTER);
        mMap.layers().add(new ItemizedLayer(mMap, items, symbol,
                new ItemizedLayer.OnItemGestureListener<MarkerInterface>() {
                    @Override
                    public boolean onItemSingleTapUp(int index, MarkerInterface item) {
                        System.out.println("TAPPED " + names[index]);
                        Toast.makeText(TerrainActivity.this, names[index], Toast.LENGTH_SHORT).show();
                        return true;
                    }

                    @Override
                    public boolean onItemLongPress(int index, MarkerInterface item) {
                        return false;
                    }
                }));
    }

    private File copy(String name) throws IOException {
        File dir = new File(getFilesDir(), "terrain");
        dir.mkdirs();
        File file = new File(dir, name);
        if (file.exists())
            return file;
        File part = new File(getFilesDir(), name + ".part");
        InputStream in = getAssets().open("terrain/" + name);
        try {
            OutputStream out = new FileOutputStream(part);
            try {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; )
                    out.write(buf, 0, n);
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
        if (!part.renameTo(file))
            throw new IOException("cannot create " + file);
        return file;
    }

    /**
     * Two rounds, the first one fills the caches.
     */
    private class Flight {
        private final List<Double> mWork = new ArrayList<>(), mInterval = new ArrayList<>();
        private long mBegin, mLastEnd, mFrameStart;
        private int mRound = 1;

        final LayerRenderer start = new LayerRenderer() {
            {
                setReady(true);
            }

            /* called before the other layers, also with terrain */
            @Override
            public boolean isDraped() {
                return true;
            }

            @Override
            public void update(GLViewport viewport) {
                mFrameStart = System.nanoTime();
            }

            @Override
            public void render(GLViewport viewport) {
            }
        };

        final LayerRenderer end = new LayerRenderer() {
            {
                setReady(true);
            }

            @Override
            public void update(GLViewport viewport) {
            }

            @Override
            public void render(GLViewport viewport) {
                if (mRound > 2)
                    return;
                gl.finish();
                long now = System.nanoTime();
                if (mBegin == 0)
                    mBegin = now;
                mWork.add((now - mFrameStart) / 1e6);
                if (mLastEnd != 0)
                    mInterval.add((now - mLastEnd) / 1e6);
                mLastEnd = now;

                final double t = (now - mBegin) / 1e9 / FLIGHT_SECONDS;
                if (t > 1) {
                    log();
                    mBegin = mLastEnd = 0;
                    mWork.clear();
                    mInterval.clear();
                    mRound++;
                }
                mMap.post(new Runnable() {
                    @Override
                    public void run() {
                        move(t);
                    }
                });
            }
        };

        private void move(double t) {
            double a = 2 * Math.PI * t;
            if (getIntent().getBooleanExtra("dive", false)) {
                double part = (1 - Math.cos(a)) / 2;
                MapPosition pos = new MapPosition(42.580, 1.465, Math.pow(2, 2 + 12 * part));
                pos.setTilt((float) (55 * part));
                mMap.setMapPosition(pos);
                return;
            }
            if (getIntent().getBooleanExtra("turn", false)) {
                mMap.setMapPosition(new MapPosition(50 * Math.sin(a), 360 * t - 180, Math.pow(2, 3 + Math.sin(2 * a))));
                return;
            }
            MapPosition pos = new MapPosition(42.56 + 0.03 * Math.sin(a), 1.50 + 0.04 * Math.cos(a),
                    Math.pow(2, 14 + 0.9 * Math.sin(2 * a)));
            pos.setBearing((float) (60 * Math.sin(a)));
            pos.setTilt(55);
            mMap.setMapPosition(pos);
        }

        private void log() {
            System.out.println("FLIGHT " + (mFlat ? "flat" : "terrain " + TerrainRenderer.TEXTURE_SIZE)
                    + " round " + mRound + " tile " + Tile.SIZE + " | work " + stats(mWork)
                    + " | interval " + stats(mInterval)
                    + (mTerrain == null ? "" : " | textures " + mTerrain.getTextureCount()));
        }

        private String stats(List<Double> list) {
            Collections.sort(list);
            int n = list.size();
            return String.format(java.util.Locale.ROOT, "n %d median %.1f 95%% %.1f 99%% %.1f max %.1f", n,
                    list.get(n / 2), list.get(n * 95 / 100), list.get(n * 99 / 100), list.get(n - 1));
        }
    }
}
