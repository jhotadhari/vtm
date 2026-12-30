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

import org.oscim.map.Map;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coarse elevation around the center of the map, also where nothing is drawn: below and behind the
 * viewer.
 */
class TerrainSurroundings {

    /**
     * One grid covers 8 x 8 tiles. With the neighbours that is farther than the viewer can be away.
     */
    private static final int ZOOM_DIFF = 3;

    /**
     * Below this the viewer is higher than any mountain, and a grid covers too many elevation files.
     */
    private static final int MIN_ZOOM = 13;

    private final Map mMap;
    private final ElevationSource mSource;
    private final java.util.Map<Long, TerrainGrid> mGrids = Collections.synchronizedMap(new HashMap<Long, TerrainGrid>());
    private final Set<Long> mLoading = Collections.synchronizedSet(new HashSet<Long>());
    /**
     * Of the grids that are used, -1 for none.
     */
    private volatile int mZoom = -1;
    private final AtomicBoolean mChanged = new AtomicBoolean();

    TerrainSurroundings(Map map, ElevationSource source) {
        mMap = map;
        mSource = source;
    }

    /**
     * Load what is missing in the background and drop what is far away.
     *
     * @param zoom zoom level of the drawn tiles
     */
    void update(int zoom, double x, double y) {
        if (zoom < MIN_ZOOM || mSource == null) {
            mZoom = -1;
            return;
        }

        final int z = zoom - ZOOM_DIFF;
        int tiles = 1 << z;
        int tileX = (int) (x * tiles), tileY = (int) (y * tiles);

        Set<Long> keep = new HashSet<>();
        for (int dy = -1; dy <= 1; dy++)
            for (int dx = -1; dx <= 1; dx++) {
                final int tx = tileX + dx, ty = tileY + dy;
                if (tx < 0 || ty < 0 || tx >= tiles || ty >= tiles)
                    continue;
                final long key = TerrainRenderer.key(z, tx, ty);
                keep.add(key);
                if (mGrids.containsKey(key) || !mLoading.add(key))
                    continue;
                mMap.addTask(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            mGrids.put(key, new TerrainGrid(tx, ty, z, mSource));
                            mChanged.set(true);
                        } finally {
                            mLoading.remove(key);
                        }
                        mMap.render();
                    }
                });
            }
        /* use the grids of the last zoom level until the one around the center is there */
        if (mGrids.containsKey(TerrainRenderer.key(z, tileX, tileY)) || mGrids.isEmpty())
            mZoom = z;
        synchronized (mGrids) {
            for (Iterator<Long> it = mGrids.keySet().iterator(); it.hasNext(); ) {
                long key = it.next();
                if (!keep.contains(key) && key >>> 48 != mZoom || mGrids.size() > 40 && !keep.contains(key))
                    it.remove();
            }
        }
    }

    /**
     * @return whether something was loaded since the last call
     */
    boolean pollChanged() {
        return mChanged.getAndSet(false);
    }

    /**
     * @return meters, or NaN where it is not loaded
     */
    float getElevation(double x, double y) {
        int zoom = mZoom;
        if (zoom < 0)
            return Float.NaN;

        double tx = x * (1 << zoom), ty = y * (1 << zoom);
        int tileX = (int) Math.floor(tx), tileY = (int) Math.floor(ty);
        TerrainGrid grid = mGrids.get(TerrainRenderer.key(zoom, tileX, tileY));
        return grid == null ? Float.NaN : grid.getHeight(tx - tileX, ty - tileY);
    }
}
