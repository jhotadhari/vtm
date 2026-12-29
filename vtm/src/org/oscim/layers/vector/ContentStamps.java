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
package org.oscim.layers.vector;

import org.oscim.core.Box;
import org.oscim.core.Tile;

import java.util.Arrays;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What a layer draws in which part of the map. When something changes, only the tiles of the ground
 * where it is have to be drawn again. Coordinates are Mercator, 0 to 1.
 */
public class ContentStamps {

    private static final AtomicInteger sSerial = new AtomicInteger();

    private final Box mArea;
    private final int mUnique = sSerial.incrementAndGet() | 1 << 30;

    private double[] mBoxes = new double[4 * 64];
    private int[] mStamps = new int[64];
    private int mSize;

    private final HashMap<Long, Integer> mTiles = new HashMap<>();

    /**
     * @param area the part of the map for which the layer was prepared
     */
    public ContentStamps(Box area) {
        mArea = area;
    }

    /**
     * @param stamp differs when the same place would look different
     */
    public void add(double xmin, double ymin, double xmax, double ymax, int stamp) {
        if (mSize == mStamps.length) {
            mStamps = Arrays.copyOf(mStamps, 2 * mSize);
            mBoxes = Arrays.copyOf(mBoxes, 8 * mSize);
        }
        int i = 4 * mSize;
        mBoxes[i] = xmin;
        mBoxes[i + 1] = ymin;
        mBoxes[i + 2] = xmax;
        mBoxes[i + 3] = ymax;
        /* the sum of similar numbers must not be the same by chance */
        int h = stamp * 0x9e3779b1;
        mStamps[mSize++] = h ^ h >>> 15;
    }

    /**
     * @return 0 where nothing is drawn
     */
    public synchronized int get(Tile tile) {
        long key = (long) tile.zoomLevel << 48 | (long) tile.tileX << 24 | tile.tileY;
        Integer stamp = mTiles.get(key);
        if (stamp == null) {
            stamp = calculate(tile);
            mTiles.put(key, stamp);
        }
        return stamp;
    }

    private int calculate(Tile tile) {
        double size = 1.0 / (1L << tile.zoomLevel);
        double xmin = tile.tileX * size, ymin = tile.tileY * size;
        double xmax = xmin + size, ymax = ymin + size;
        /* not complete there: draw it again as soon as the layer is prepared for another part */
        if (xmin < mArea.xmin || ymin < mArea.ymin || xmax > mArea.xmax || ymax > mArea.ymax)
            return mUnique;

        int sum = 0, count = 0;
        for (int i = 0, b = 0; i < mSize; i++, b += 4)
            if (mBoxes[b] <= xmax && mBoxes[b + 2] >= xmin && mBoxes[b + 1] <= ymax && mBoxes[b + 3] >= ymin) {
                sum += mStamps[i];
                count++;
            }
        return count == 0 ? 0 : sum == 0 ? 1 : sum;
    }
}
