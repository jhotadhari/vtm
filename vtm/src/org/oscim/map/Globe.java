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

import org.oscim.core.MapPosition;
import org.oscim.core.Tile;

/**
 * The map bent to a sphere, for one position and one view. Immutable.
 * <p>
 * Positions are in pixels relative to the center of the map: x to the east, y to the south, z up. The
 * center of the map is on top of the sphere, and there the scale is the same as on the flat map. In
 * between {@link #GLOBE_ZOOM} and {@link #FLAT_ZOOM} the flat map and the sphere are mixed.
 */
public final class Globe {

    /**
     * Up to this zoom the map is a complete sphere. Zoom levels count as on the equator: what matters
     * is the size of the sphere, which is larger at the same scale when the center is farther north.
     */
    public static final double GLOBE_ZOOM = 5;
    /**
     * From this zoom on the map is flat.
     */
    public static final double FLAT_ZOOM = 6;

    /**
     * Mercator y that is practically the pole.
     */
    public static final double NORTH_POLE = -1, SOUTH_POLE = 2;

    /**
     * Points per side of a tile that are checked by {@link #isOutside}, less one.
     */
    private static final int CHECKS = 4;

    /**
     * Tiles of this zoom level are small enough for {@link #isOutside}.
     */
    public static final int CHECK_ZOOM = 3;

    /**
     * Sine of the angle by which something must be behind the horizon to be left out: more than the
     * half distance of two checked points.
     */
    private static final double HORIZON_MARGIN = 0.2;

    /**
     * 1 for a sphere, towards 0 for a flat map.
     */
    public final float amount;

    /**
     * In pixels.
     */
    public final double radius;

    /**
     * Of the latitude of the center.
     */
    public final double sinLatitude, cosLatitude;

    private final double mX, mY, mSize;
    private final float[] mMatrix = new float[16];
    private final double mEyeX, mEyeY, mEyeZ;

    /**
     * @param matrix view and projection
     * @param eye    position of the viewer
     */
    Globe(MapPosition pos, float amount, float[] matrix, double[] eye) {
        this.amount = amount;
        mX = pos.x;
        mY = pos.y;
        mSize = Tile.SIZE * pos.scale;
        cosLatitude = cosLatitude(pos.y);
        sinLatitude = Math.tanh(Math.PI * (1 - 2 * pos.y));
        radius = mSize / (2 * Math.PI * cosLatitude);
        System.arraycopy(matrix, 0, mMatrix, 0, 16);
        mEyeX = eye[0];
        mEyeY = eye[1];
        mEyeZ = eye[2];
    }

    /**
     * @param y map position, 0 to 1
     */
    static double cosLatitude(double y) {
        return 1 / Math.cosh(Math.PI * (1 - 2 * y));
    }

    /**
     * @return 0 when the map is flat at this position
     */
    static float getAmount(MapPosition pos) {
        double zoom = Math.log(pos.scale / cosLatitude(pos.y)) / Math.log(2);
        double part = Math.max(0, Math.min(1, (FLAT_ZOOM - zoom) / (FLAT_ZOOM - GLOBE_ZOOM)));
        return (float) (part * part * (3 - 2 * part));
    }

    /**
     * Shortest way around the world.
     *
     * @param dx difference of two map positions
     * @return -0.5 to 0.5
     */
    public static double wrap(double dx) {
        return dx - Math.rint(dx);
    }

    /**
     * @param x   map position
     * @param y   map position, or a pole
     * @param out set to the position in pixels
     */
    void project(double x, double y, double[] out) {
        double m = Math.PI * (1 - 2 * y);
        double lon = 2 * Math.PI * wrap(x - mX);
        project(lon, 1 / Math.cosh(m), Math.tanh(m), Math.sin(lon), Math.cos(lon), y, out);
    }

    /**
     * @param out set to the position in pixels and the direction that is up there, which has not
     *            length 1
     */
    private void project(double lon, double cos, double sin, double sinLon, double cosLon, double y, double[] out) {
        double nx = cos * sinLon;
        double ny = sinLatitude * cos * cosLon - cosLatitude * sin;
        double nz = sinLatitude * sin + cosLatitude * cos * cosLon;
        double flat = 1 - amount;
        out[0] = flat * lon / (2 * Math.PI) * mSize + amount * radius * nx;
        out[1] = flat * (Math.max(0, Math.min(1, y)) - mY) * mSize + amount * radius * ny;
        out[2] = amount * radius * (nz - 1);
        if (out.length > 3) {
            out[3] = amount * nx;
            out[4] = amount * ny;
            out[5] = amount * nz + flat;
        }
    }

    /**
     * @param p position and direction from {@link #project}
     * @return sine of the angle between the line to the viewer and the ground, negative behind the
     * horizon
     */
    private double getFacing(double[] p) {
        double dx = mEyeX - p[0], dy = mEyeY - p[1], dz = mEyeZ - p[2];
        return (dx * p[3] + dy * p[4] + dz * p[5])
                / Math.sqrt((dx * dx + dy * dy + dz * dz) * (p[3] * p[3] + p[4] * p[4] + p[5] * p[5]));
    }

    /**
     * Matrix for something flat that lies on the globe: x to the east, y to the south, in pixels.
     *
     * @param out 16 values, to be multiplied by the view
     */
    public void getMatrix(double x, double y, float[] out) {
        double lon = 2 * Math.PI * wrap(x - mX), m = Math.PI * (1 - 2 * y);
        double cos = 1 / Math.cosh(m), sin = Math.tanh(m), sinLon = Math.sin(lon), cosLon = Math.cos(lon);
        double[] p = new double[6];
        project(lon, cos, sin, sinLon, cosLon, y, p);
        double flat = 1 - amount;
        out[0] = (float) (flat + amount * cosLon);
        out[1] = (float) (-amount * sinLatitude * sinLon);
        out[2] = (float) (-amount * cosLatitude * sinLon);
        out[4] = (float) (amount * sin * sinLon);
        out[5] = (float) (flat + amount * (sinLatitude * sin * cosLon + cosLatitude * cos));
        out[6] = (float) (amount * (cosLatitude * sin * cosLon - sinLatitude * cos));
        for (int i = 0; i < 3; i++) {
            out[8 + i] = (float) p[3 + i];
            out[12 + i] = (float) p[i];
        }
        out[3] = out[7] = out[11] = 0;
        out[15] = 1;
    }

    /**
     * Whether a point is behind the horizon.
     */
    public boolean isHidden(double x, double y) {
        double[] p = new double[6];
        project(x, y, p);
        return getFacing(p) < 0;
    }

    /**
     * Whether nothing of a tile can be seen. Not exact, for tiles from {@link #CHECK_ZOOM} on.
     *
     * @param margin 1 for the size of the screen
     */
    public boolean isOutside(int tileX, int tileY, int zoomLevel, float margin) {
        int tiles = 1 << zoomLevel;
        double center = 2 * Math.PI * wrap((tileX + 0.5) / tiles - mX);
        double[] p = new double[6];
        double[] lon = new double[CHECKS + 1], sinLon = new double[CHECKS + 1], cosLon = new double[CHECKS + 1];
        for (int i = 0; i <= CHECKS; i++) {
            lon[i] = center + 2 * Math.PI * ((double) i / CHECKS - 0.5) / tiles;
            sinLon[i] = Math.sin(lon[i]);
            cosLon[i] = Math.cos(lon[i]);
        }

        boolean left = true, right = true, above = true, below = true;
        for (int j = 0; j <= CHECKS; j++) {
            double y = (tileY + (double) j / CHECKS) / tiles;
            /* the outermost tiles reach to the poles */
            if (y == 0)
                y = NORTH_POLE;
            else if (y == 1)
                y = SOUTH_POLE;
            double m = Math.PI * (1 - 2 * y);
            double cos = 1 / Math.cosh(m), sin = Math.tanh(m);
            for (int i = 0; i <= CHECKS; i++) {
                project(lon[i], cos, sin, sinLon[i], cosLon[i], y, p);
                if (getFacing(p) < -HORIZON_MARGIN)
                    continue;
                double w = clip(3, p) * margin;
                double cx = clip(0, p), cy = clip(1, p);
                left &= cx < -w;
                right &= cx > w;
                above &= cy > w;
                below &= cy < -w;
                if (!left && !right && !above && !below)
                    return false;
            }
        }
        /* also when all points are behind the horizon */
        return true;
    }

    private double clip(int row, double[] p) {
        return mMatrix[row] * p[0] + mMatrix[row + 4] * p[1] + mMatrix[row + 8] * p[2] + mMatrix[row + 12];
    }

    /**
     * Whether a point is on the screen and not behind the horizon.
     *
     * @param margin 1 for the size of the screen
     */
    public boolean isOnScreen(double x, double y, float margin) {
        double[] p = new double[6];
        project(x, y, p);
        double w = clip(3, p) * margin;
        return getFacing(p) >= 0 && Math.abs(clip(0, p)) <= w && Math.abs(clip(1, p)) <= w;
    }

    /**
     * Follow a line to the globe. If it misses, the closest point of the globe is used: that is on the
     * horizon.
     *
     * @param sx   position on the screen where the line starts, -1 to 1
     * @param sy   position on the screen where the line starts, -1 to 1
     * @param from start of the line
     * @param to   end of the line
     * @param out  set to the distance from the center to the east, -0.5 to 0.5, and to the map position y
     * @return false if the line misses the globe
     */
    boolean hit(double sx, double sy, double[] from, double[] to, double[] out) {
        double dx = to[0] - from[0], dy = to[1] - from[1], dz = to[2] - from[2];
        /* from the center of the sphere */
        double ox = from[0], oy = from[1], oz = from[2] + radius;
        double a = dx * dx + dy * dy + dz * dz;
        double b = ox * dx + oy * dy + oz * dz;
        double root = b * b - a * (ox * ox + oy * oy + oz * oz - radius * radius);
        double t = (-b - Math.sqrt(Math.max(0, root))) / a;
        double nx = ox + t * dx, ny = oy + t * dy, nz = oz + t * dz;
        double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
        nx /= length;
        ny /= length;
        nz /= length;

        double sin = sinLatitude * nz - cosLatitude * ny;
        double lon = Math.atan2(nx, cosLatitude * nz + sinLatitude * ny);
        sin = Math.max(-0.9999999, Math.min(0.9999999, sin));
        out[0] = lon / (2 * Math.PI);
        out[1] = 0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI);
        if (amount == 1)
            return root >= 0;

        return refine(sx, sy, out) || root >= 0;
    }

    /**
     * Between flat and sphere: search the point that appears at a position on the screen.
     *
     * @param out start of the search, only changed when the point is found
     */
    private boolean refine(double sx, double sy, double[] out) {
        double dx = out[0], y = out[1];
        double[] p = new double[3], s = new double[2], e = new double[2];
        final double step = 1e-5;
        for (int i = 0; i < 20; i++) {
            screen(dx, y, p, s);
            double fx = sx - s[0], fy = sy - s[1];
            if (Math.abs(fx) + Math.abs(fy) < 1e-5) {
                out[0] = dx;
                out[1] = y;
                return true;
            }
            screen(dx + step, y, p, e);
            double xx = (e[0] - s[0]) / step, xy = (e[1] - s[1]) / step;
            screen(dx, y + step, p, e);
            double yx = (e[0] - s[0]) / step, yy = (e[1] - s[1]) / step;
            double det = xx * yy - xy * yx;
            if (det == 0)
                return false;
            double mx = (fx * yy - fy * yx) / det, my = (fy * xx - fx * xy) / det;
            double limit = Math.max(1, Math.max(Math.abs(mx), Math.abs(my)) / 0.05);
            dx = Math.max(-0.4999, Math.min(0.4999, dx + mx / limit));
            y = Math.max(0, Math.min(1, y + my / limit));
        }
        return false;
    }

    private void screen(double dx, double y, double[] p, double[] out) {
        project(mX + dx, y, p);
        double w = clip(3, p);
        out[0] = clip(0, p) / w;
        out[1] = clip(1, p) / w;
    }
}
