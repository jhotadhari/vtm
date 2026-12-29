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
package org.oscim.map;

/**
 * Elevation of the ground that is currently drawn. Without it the map is a plane. Immutable.
 */
public abstract class Ground {

    /**
     * Elevation in meters that is at height 0 of the view: the ground below the center of the map.
     */
    public final float base;

    /**
     * Lowest and highest elevation in view, in meters.
     */
    public final float min, max;

    /**
     * Distance of the points between which the ground is even, as a part of the width of the world.
     */
    public final double resolution;

    /**
     * Whether the map becomes a globe when it is zoomed out.
     */
    public final boolean globe;

    /**
     * Mountains are drawn this many times as high as they are. All elevations stay true.
     */
    public final float exaggeration;

    /**
     * At this zoom the ground is still even, one zoom level later it has its full height. At lower
     * zooms mountains would hardly be visible.
     */
    public static final int MIN_ZOOM = 9;

    protected Ground(float base, float min, float max, double resolution, boolean globe, float exaggeration) {
        this.base = base;
        this.min = min;
        this.max = max;
        this.resolution = resolution;
        this.globe = globe;
        this.exaggeration = exaggeration;
    }

    /**
     * @param x map position, 0 to 1
     * @param y map position, 0 to 1
     * @return meters, or NaN where no ground is drawn
     */
    public abstract float getElevation(double x, double y);

    /**
     * Less exact, but also where no ground is drawn: around the viewer.
     *
     * @param x map position, 0 to 1
     * @param y map position, 0 to 1
     * @return meters, or NaN where it is not known
     */
    public float getSurroundingElevation(double x, double y) {
        return getElevation(x, y);
    }
}
