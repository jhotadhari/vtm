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

import org.oscim.map.Ground;

import java.util.HashMap;

/**
 * The tiles that are drawn in one frame.
 */
class TerrainGround extends Ground {

    private final int mZoom;
    private final double mTiles;
    private final HashMap<Long, TerrainGrid> mGrids;
    private final TerrainSurroundings mSurroundings;

    /**
     * @param grids by {@link TerrainRenderer#key}, not changed any more
     */
    TerrainGround(int zoom, HashMap<Long, TerrainGrid> grids, float base, float min, float max,
                  TerrainSurroundings surroundings, boolean globe, float exaggeration) {
        super(base, min, max, 1.0 / (1L << zoom) / TerrainGrid.CELLS, globe, exaggeration);
        mZoom = zoom;
        mTiles = 1L << zoom;
        mGrids = grids;
        mSurroundings = surroundings;
    }

    boolean hasGrids(int zoom, HashMap<Long, TerrainGrid> grids) {
        return zoom == mZoom && grids.equals(mGrids);
    }

    @Override
    public float getSurroundingElevation(double x, double y) {
        return mSurroundings.getElevation(x, y);
    }

    @Override
    public float getElevation(double x, double y) {
        /* across the date line */
        x -= Math.floor(x);
        double tx = x * mTiles, ty = y * mTiles;
        int tileX = (int) Math.floor(tx), tileY = (int) Math.floor(ty);
        TerrainGrid grid = mGrids.get(TerrainRenderer.key(mZoom, tileX, tileY));
        return grid == null ? Float.NaN : grid.getHeight(tx - tileX, ty - tileY);
    }
}
