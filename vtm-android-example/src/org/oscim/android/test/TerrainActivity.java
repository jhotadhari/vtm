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
import android.graphics.Color;
import android.os.Bundle;
import android.widget.Toast;

import org.mapsforge.map.android.graphics.AndroidGraphicFactory;
import org.mapsforge.map.elevation.ElevationAPI;
import org.mapsforge.map.layer.hills.AdaptiveClasyHillShading;
import org.mapsforge.map.layer.hills.DemFolderFS;
import org.oscim.core.GeoPoint;
import org.oscim.core.MapPosition;
import org.oscim.core.Tile;
import org.oscim.layers.GenericLayer;
import org.oscim.layers.PathLayer;
import org.oscim.layers.tile.bitmap.BitmapTileLayer;
import org.oscim.layers.tile.terrain.ElevationSource;
import org.oscim.layers.tile.terrain.TerrainLayer;
import org.oscim.layers.tile.terrain.TerrainRenderer;
import org.oscim.layers.tile.vector.VectorTileLayer;
import org.oscim.layers.tile.vector.labeling.LabelLayer;
import org.oscim.map.Viewport;
import org.oscim.renderer.GLViewport;
import org.oscim.renderer.LayerRenderer;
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

        MapFileTileSource source = new MapFileTileSource();
        source.setMapFile(map.getAbsolutePath());
        VectorTileLayer base = mMap.setBaseMap(source);
        mMap.setTheme(VtmThemes.MOTORIDER);

        HillshadingTileSource hillshading = new HillshadingTileSource(Viewport.MIN_ZOOM_LEVEL, Viewport.MAX_ZOOM_LEVEL,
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

        if (!mFlat) {
            final ElevationAPI elevation = new ElevationAPI(hgt);
            TerrainLayer terrain = new TerrainLayer(mMap, new ElevationSource() {
                @Override
                public double getElevation(double latitude, double longitude) {
                    double h = elevation.getElevation(latitude, longitude);
                    return ElevationAPI.isValid(h) ? h : Double.NaN;
                }
            });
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
        MapPosition pos = new MapPosition(42.580, 1.465, 1 << 14);
        pos.setTilt(60);
        mMap.setMapPosition(pos);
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
