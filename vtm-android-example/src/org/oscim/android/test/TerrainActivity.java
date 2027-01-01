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

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.Toast;

import org.mapsforge.map.android.graphics.AndroidGraphicFactory;
import org.mapsforge.map.android.hills.DemFolderAndroidContent;
import org.mapsforge.map.elevation.ElevationAPI;
import org.mapsforge.map.layer.hills.AdaptiveClasyHillShading;
import org.mapsforge.map.layer.hills.DemFolder;
import org.oscim.core.MapPosition;
import org.oscim.core.Tile;
import org.oscim.layers.tile.bitmap.BitmapTileLayer;
import org.oscim.layers.tile.terrain.ElevationSource;
import org.oscim.layers.tile.terrain.TerrainLayer;
import org.oscim.layers.tile.terrain.TerrainRenderer;
import org.oscim.layers.tile.vector.OsmTileLayer;
import org.oscim.layers.tile.vector.VectorTileLayer;
import org.oscim.layers.tile.vector.labeling.LabelLayer;
import org.oscim.map.Viewport;
import org.oscim.theme.internal.VtmThemes;
import org.oscim.tiling.source.OkHttpEngine;
import org.oscim.tiling.source.bitmap.BitmapTileSource;
import org.oscim.tiling.source.hills.HillshadingTileSource;
import org.oscim.tiling.source.mapfile.MapFileTileSource;

import java.io.FileInputStream;
import java.util.Collections;
import java.util.logging.Logger;

/**
 * 3D terrain with hill shading, and a globe when zoomed out.
 * <p>
 * Select a mapsforge map file, then a folder with elevation data (HGT files) of the same area. The
 * globe needs a map of the whole world: online tiles of OpenStreetMap, so an internet connection.
 * Read their <a href="https://operations.osmfoundation.org/policies/tiles/">usage policy</a> before
 * using them in an app.
 */
public class TerrainActivity extends MapActivity {

    private static final Logger log = Logger.getLogger(TerrainActivity.class.getName());

    private static final int SELECT_MAP_FILE = 0;
    private static final int SELECT_DEM_DIR = 1;

    private static final int MENU_TERRAIN = Menu.FIRST;
    private static final int MENU_GLOBE = Menu.FIRST + 1;

    /* the map file and hill shading would be slow to load for large parts of the world */
    private static final int DETAIL_ZOOM = 10;

    private ElevationSource mElevation;
    private TerrainLayer mTerrain;
    private boolean mShowTerrain = true;
    private boolean mShowGlobe = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Toast.makeText(this, "Select map file", Toast.LENGTH_SHORT).show();
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, SELECT_MAP_FILE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            finish();
            return;
        }

        if (requestCode == SELECT_MAP_FILE) {
            try {
                MapFileTileSource source = new MapFileTileSource(DETAIL_ZOOM, Viewport.MAX_ZOOM_LEVEL);
                source.setMapFileInputStream((FileInputStream) getContentResolver().openInputStream(data.getData()));
                addMap(source);
            } catch (Exception e) {
                log.severe(e.toString());
                finish();
                return;
            }

            Toast.makeText(this, "Select DEM folder", Toast.LENGTH_SHORT).show();
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), SELECT_DEM_DIR);
        } else if (requestCode == SELECT_DEM_DIR) {
            addElevation(new DemFolderAndroidContent(data.getData(), this, getContentResolver()));
        }
    }

    private void addMap(MapFileTileSource source) {
        BitmapTileSource world = BitmapTileSource.builder()
                .url("https://tile.openstreetmap.org")
                .zoomMax(DETAIL_ZOOM - 1)
                .httpFactory(new OkHttpEngine.OkHttpFactory())
                .build();
        world.setHttpRequestHeaders(Collections.singletonMap("User-Agent", "vtm-android-example"));
        mMap.setBaseMap(new BitmapTileLayer(mMap, world));

        VectorTileLayer base = new OsmTileLayer(mMap);
        base.setTileSource(source);
        mMap.layers().add(base);
        mMap.setTheme(VtmThemes.MOTORIDER);
        mMap.layers().add(new LabelLayer(mMap, base));

        if (!source.getMapInfo().boundingBox.contains(mMap.getMapPosition().getGeoPoint())) {
            MapPosition pos = new MapPosition();
            pos.setByBoundingBox(source.getMapInfo().boundingBox, Tile.SIZE * 4, Tile.SIZE * 4);
            /* close enough to see the map file and the mountains */
            pos.scale = Math.max(pos.scale, 1 << (DETAIL_ZOOM + 2));
            pos.setTilt(60);
            mMap.setMapPosition(pos);
            mPrefs.clear();
        }
    }

    private void addElevation(DemFolder demFolder) {
        HillshadingTileSource hillshading = new HillshadingTileSource(DETAIL_ZOOM, Viewport.MAX_ZOOM_LEVEL,
                demFolder, new AdaptiveClasyHillShading(), 128, Color.BLACK, AndroidGraphicFactory.INSTANCE);
        mMap.layers().add(new BitmapTileLayer(mMap, hillshading, 150));

        final ElevationAPI elevation = new ElevationAPI(demFolder);
        mElevation = new ElevationSource() {
            @Override
            public double getElevation(double latitude, double longitude) {
                double meters = elevation.getElevation(latitude, longitude);
                return ElevationAPI.isValid(meters) ? meters : Double.NaN;
            }
        };
        updateTerrain();
    }

    /**
     * Terrain and globe are one layer.
     */
    private void updateTerrain() {
        if (mElevation == null)
            return;
        if (mTerrain != null) {
            mMap.layers().remove(mTerrain);
            mTerrain.clearTileMemoryCache();
            /* removing a layer doesn't stop its loader threads */
            mTerrain.onDetach();
            mTerrain = null;
        }
        if (mShowTerrain || mShowGlobe) {
            /* without elevation the ground is even */
            mTerrain = new TerrainLayer(mMap, mShowTerrain ? mElevation : null, mShowGlobe);
            mMap.layers().add(mTerrain);
        }
        /* the new layer loads its tiles */
        mMap.clearMap();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_TERRAIN, 0, "Terrain").setCheckable(true).setChecked(mShowTerrain);
        menu.add(0, MENU_GLOBE, 0, "Globe").setCheckable(true).setChecked(mShowGlobe);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_TERRAIN)
            mShowTerrain = !mShowTerrain;
        else if (item.getItemId() == MENU_GLOBE)
            mShowGlobe = !mShowGlobe;
        else
            return false;
        item.setChecked(!item.isChecked());
        updateTerrain();
        return true;
    }

    @Override
    protected void onPause() {
        if (mTerrain != null) {
            /* the textures take much graphics memory, they are drawn again when needed */
            final TerrainRenderer renderer = (TerrainRenderer) mTerrain.tileRenderer();
            mMapView.queueEvent(new Runnable() {
                @Override
                public void run() {
                    renderer.releaseTextures();
                }
            });
        }
        super.onPause();
    }
}
