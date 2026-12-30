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

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;

public class TerrainGridTest {

    private static final int POINTS = TerrainGrid.POINTS;

    @Test
    public void voidsGetTheClosestHeight() {
        float[] heights = new float[POINTS * POINTS];
        Arrays.fill(heights, Float.NaN);
        /* the right half of one row */
        for (int col = 32; col < POINTS; col++)
            heights[10 * POINTS + col] = 3000 + col;
        TerrainGrid.fillVoids(heights);
        assertEquals(3032, heights[10 * POINTS], 0);
        assertEquals(3040, heights[10 * POINTS + 40], 0);
        assertEquals(3040, heights[40], 0);
        assertEquals(3040, heights[64 * POINTS + 40], 0);
    }

    @Test
    public void withoutDataTheGroundIsEven() {
        float[] heights = new float[POINTS * POINTS];
        Arrays.fill(heights, Float.NaN);
        TerrainGrid.fillVoids(heights);
        for (float height : heights)
            assertEquals(0, height, 0);
    }
}
