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

import org.oscim.core.MercatorProjection;
import org.oscim.layers.tile.MapTile;
import org.oscim.map.Ground;
import org.oscim.renderer.BufferObject;

/**
 * Ground elevation in meters on a regular grid that covers one tile, borders included. Neighbour
 * tiles of the same zoom level sample their common border at the same positions.
 */
public class TerrainGrid extends MapTile.TileData {

    /**
     * Number of cells per side.
     */
    public static final int CELLS = 64;
    /**
     * Number of points per side.
     */
    public static final int POINTS = CELLS + 1;

    final float[] heights = new float[POINTS * POINTS];
    float min = Float.MAX_VALUE;
    float max = -Float.MAX_VALUE;

    /**
     * Heights on the GPU, managed by {@link TerrainRenderer}.
     */
    BufferObject vbo;

    /**
     * @param source null if the ground is even everywhere
     */
    TerrainGrid(int tileX, int tileY, int zoomLevel, ElevationSource source) {
        /* far out a tile covers too many elevation files, and heights are not drawn */
        if (source == null || zoomLevel < Ground.MIN_ZOOM) {
            min = max = 0;
            return;
        }
        double cells = (double) (1L << zoomLevel) * CELLS;
        boolean complete = true;
        for (int row = 0, i = 0; row < POINTS; row++) {
            double lat = MercatorProjection.toLatitude(((long) tileY * CELLS + row) / cells);
            for (int col = 0; col < POINTS; col++, i++) {
                double lon = MercatorProjection.toLongitude(((long) tileX * CELLS + col) / cells);
                heights[i] = (float) source.getElevation(lat, lon);
                complete &= !Float.isNaN(heights[i]);
            }
        }
        if (!complete)
            fillVoids(heights);
        for (float height : heights) {
            min = Math.min(min, height);
            max = Math.max(max, height);
        }
    }

    /**
     * Points without data get the height of the closest one in their row, or else of the closest row.
     * At height 0 they would be holes in the mountains.
     */
    static void fillVoids(float[] heights) {
        for (int row = 0; row < POINTS; row++)
            fillVoids(heights, row * POINTS, 1);
        for (int col = 0; col < POINTS; col++)
            fillVoids(heights, col, POINTS);
        /* no data at all */
        for (int i = 0; i < heights.length; i++)
            if (Float.isNaN(heights[i]))
                heights[i] = 0;
    }

    private static void fillVoids(float[] heights, int start, int step) {
        int last = -1;
        for (int i = 0; i < POINTS; i++) {
            float height = heights[start + i * step];
            if (Float.isNaN(height))
                continue;
            for (int j = last + 1; j < i; j++) {
                boolean isCloserToLast = last >= 0 && j - last <= i - j;
                heights[start + j * step] = isCloserToLast ? heights[start + last * step] : height;
            }
            last = i;
        }
        if (last >= 0)
            for (int j = last + 1; j < POINTS; j++)
                heights[start + j * step] = heights[start + last * step];
    }

    /**
     * To be drawn until the elevation of this tile is loaded.
     *
     * @param last the ground that was drawn before
     */
    TerrainGrid(int tileX, int tileY, int zoomLevel, Ground last) {
        double cells = (double) (1L << zoomLevel) * CELLS;
        for (int row = 0, i = 0; row < POINTS; row++) {
            double y = ((long) tileY * CELLS + row) / cells;
            for (int col = 0; col < POINTS; col++, i++) {
                double x = ((long) tileX * CELLS + col) / cells;
                float height = last.getElevation(x, y);
                if (Float.isNaN(height))
                    height = last.getSurroundingElevation(x, y);
                if (Float.isNaN(height))
                    height = last.min;
                heights[i] = height;
                min = Math.min(min, height);
                max = Math.max(max, height);
            }
        }
    }

    /**
     * Interpolated like the triangles that are drawn.
     *
     * @param x position in the tile, 0 to 1
     * @param y position in the tile, 0 to 1
     */
    float getHeight(double x, double y) {
        double gx = Math.max(0, Math.min(1, x)) * CELLS;
        double gy = Math.max(0, Math.min(1, y)) * CELLS;
        int col = Math.min((int) gx, CELLS - 1);
        int row = Math.min((int) gy, CELLS - 1);
        double fx = gx - col, fy = gy - row;
        int i = row * POINTS + col;
        float nw = heights[i], ne = heights[i + 1], sw = heights[i + POINTS], se = heights[i + POINTS + 1];
        if (fx + fy <= 1)
            return (float) (nw + fx * (ne - nw) + fy * (sw - nw));
        return (float) (se + (1 - fx) * (sw - se) + (1 - fy) * (ne - se));
    }

    @Override
    protected void dispose() {
        vbo = BufferObject.release(vbo);
    }
}
