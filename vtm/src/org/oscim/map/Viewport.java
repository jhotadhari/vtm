/*
 * Copyright 2012 Hannes Janetzek
 * Copyright 2016-2018 devemux86
 * Copyright 2016 Erik Duisters
 * Copyright 2017 Luca Osten
 * Copyright 2018 Izumi Kawashima
 * Copyright 2019 Gustl22
 *
 * This file is part of the OpenScienceMap project (http://www.opensciencemap.org).
 *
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

import org.oscim.core.*;
import org.oscim.renderer.GLMatrix;
import org.oscim.utils.FastMath;

/**
 * The Viewport class contains a MapPosition and the projection matrices.
 * It provides functions to modify the MapPosition and translate between
 * map and screen coordinates.
 * <p>
 * Public methods are thread safe.
 */
public class Viewport {

    public static final int MAX_ZOOM_LEVEL = 20;
    public static final int MIN_ZOOM_LEVEL = 2;
    public static final float MIN_TILT = 0;

    /**
     * Limited by:
     * <p>
     * - numTiles in {@link org.oscim.layers.tile.TileManager#init() TileManager}
     * <p>
     * - tilt of map when cutting map on near and far plane.
     */
    public static final float MAX_TILT = 65;

    protected double mMaxScale = (1 << MAX_ZOOM_LEVEL);
    protected double mMinScale = (1 << MIN_ZOOM_LEVEL);

    protected float mMinTilt = MIN_TILT;
    protected float mMaxTilt = MAX_TILT;

    protected float mMinBearing = -180;
    protected float mMaxBearing = 180;

    protected float mMinRoll = -180;
    protected float mMaxRoll = 180;

    protected double mMinX = 0;
    protected double mMaxX = 1;
    protected double mMinY = 0;
    protected double mMaxY = 1;

    protected final MapPosition mPos = new MapPosition();

    protected final GLMatrix mProjMatrix = new GLMatrix();
    protected final GLMatrix mProjMatrixUnscaled = new GLMatrix();
    protected final GLMatrix mProjMatrixInverse = new GLMatrix();
    protected final GLMatrix mRotationMatrix = new GLMatrix();
    protected final GLMatrix mViewMatrix = new GLMatrix();
    protected final GLMatrix mViewProjMatrix = new GLMatrix();
    protected final GLMatrix mUnprojMatrix = new GLMatrix();
    protected final GLMatrix mTmpMatrix = new GLMatrix();

    /* temporary vars: only use in synchronized functions! */
    protected final Point mMovePoint = new Point();
    protected final float[] mv = new float[4];
    protected final float[] mu = new float[4];
    protected final float[] mViewCoords = new float[8];

    /**
     * Height and width in pixels
     */
    protected float mHeight, mWidth;

    /**
     * Ground that is not loaded yet may be this much higher or lower, in meters.
     */
    private static final float GROUND_MARGIN = 100;

    /**
     * Distance to keep from the ground, as a part of the width of the view.
     */
    private static final float GROUND_CLEARANCE = 0.03f;

    private volatile Ground mGround;

    public static final float VIEW_DISTANCE = 3.0f;
    public static final float VIEW_NEAR = 1;
    public static final float VIEW_FAR = 8;
    /**
     * scale map plane at VIEW_DISTANCE to near plane
     */
    public static final float VIEW_SCALE = (VIEW_NEAR / VIEW_DISTANCE) * 0.5f;

    public Viewport() {
        mPos.scale = mMinScale;
        mPos.x = 0.5;
        mPos.y = 0.5;
        mPos.zoomLevel = MIN_ZOOM_LEVEL;
        mPos.bearing = 0;
        mPos.tilt = 0;
        mPos.roll = 0;
    }

    public double limitScale(double scale) {
        double min = getMinScale(mPos.y);
        if (scale > mMaxScale)
            return mMaxScale;
        else if (scale < min)
            return min;

        return scale;
    }

    /**
     * The limit applies to the equator. A globe may be equally small everywhere.
     */
    private double getMinScale(double y) {
        Ground ground = mGround;
        return ground != null && ground.globe ? mMinScale * Globe.cosLatitude(y) : mMinScale;
    }

    public float limitTilt(float tilt) {
        if (tilt > mMaxTilt)
            return mMaxTilt;
        else if (tilt < mMinTilt)
            return mMinTilt;

        return tilt;
    }

    public boolean limitPosition(MapPosition pos) {
        boolean changed = false;
        double minScale = getMinScale(Math.max(mMinY, Math.min(mMaxY, pos.y)));
        if (pos.scale > mMaxScale) {
            pos.scale = mMaxScale;
            changed = true;
        } else if (pos.scale < minScale) {
            pos.scale = minScale;
            changed = true;
        }

        if (pos.tilt > mMaxTilt) {
            pos.tilt = mMaxTilt;
            changed = true;
        } else if (pos.tilt < mMinTilt) {
            pos.tilt = mMinTilt;
            changed = true;
        }

        if (pos.bearing > mMaxBearing) {
            pos.bearing = mMaxBearing;
            changed = true;
        } else if (pos.bearing < mMinBearing) {
            pos.bearing = mMinBearing;
            changed = true;
        }

        if (pos.roll > mMaxRoll) {
            pos.roll = mMaxRoll;
            changed = true;
        } else if (pos.roll < mMinRoll) {
            pos.roll = mMinRoll;
            changed = true;
        }

        if (pos.x > mMaxX) {
            pos.x = mMaxX;
            changed = true;
        } else if (pos.x < mMinX) {
            pos.x = mMinX;
            changed = true;
        }

        if (pos.y > mMaxY) {
            pos.y = mMaxY;
            changed = true;
        } else if (pos.y < mMinY) {
            pos.y = mMinY;
            changed = true;
        }

        return changed;
    }

    /**
     * Get the current MapPosition.
     *
     * @param pos MapPosition to be updated.
     * @return true iff current position is different from
     * passed position.
     */
    public boolean getMapPosition(MapPosition pos) {

        boolean changed = (pos.scale != mPos.scale
                || pos.x != mPos.x
                || pos.y != mPos.y
                || pos.bearing != mPos.bearing
                || pos.tilt != mPos.tilt
                || pos.roll != mPos.roll);

        pos.bearing = mPos.bearing;
        pos.tilt = mPos.tilt;
        pos.roll = mPos.roll;

        pos.x = mPos.x;
        pos.y = mPos.y;
        pos.scale = mPos.scale;
        pos.zoomLevel = FastMath.log2((int) mPos.scale);

        return changed;
    }

    /**
     * Get the inverse projection of the viewport, i.e. the
     * coordinates with z==0 that will be projected exactly
     * to screen corners by current view-projection-matrix.
     * <p>
     * Except when screen corners don't hit the map (e.g. on large tilt),
     * then it will return the intersection with near and far plane.
     *
     * @param box float[8] will be set to
     *            0,1 -> x,y bottom-right,
     *            2,3 -> x,y bottom-left,
     *            4,5 -> x,y top-left,
     *            6,7 -> x,y top-right.
     * @param add increase extents of box
     */
    public void getMapExtents(float[] box, float add) {
        Ground ground = mGround;
        Globe globe = getGlobe();
        if (globe != null)
            getGlobeExtents(box, globe);
        else if (ground == null)
            getPlaneExtents(box, 0);
        else
            getGroundExtents(box, ground);

        if (add == 0)
            return;

        for (int i = 0; i < 8; i += 2) {
            float x = box[i];
            float y = box[i + 1];
            float len = (float) Math.sqrt(x * x + y * y);
            box[i + 0] += x / len * add;
            box[i + 1] += y / len * add;
        }
    }

    /**
     * @param z height of the horizontal plane, in pixels
     */
    private void getPlaneExtents(float[] box, float z) {
        /* bottom-right */
        unproject(1, -1, z, box, 0);
        /* bottom-left */
        unproject(-1, -1, z, box, 2);
        /* top-left */
        unproject(-1, 1, z, box, 4);
        /* top-right */
        unproject(1, 1, z, box, 6);
    }

    /**
     * What is visible of all planes between the lowest and the highest ground. The lowest reaches
     * farthest to the sides and to the top of the screen, the highest is closest to the viewer.
     */
    private void getGroundExtents(float[] box, Ground ground) {
        float pixelPerMeter = getPixelPerMeter();
        /* stay well below the camera */
        float limit = mWidth * VIEW_DISTANCE / 2;
        float high = Math.max(0, Math.min(limit, (ground.max + GROUND_MARGIN - ground.base) * pixelPerMeter));
        float low = Math.min(0, Math.max(-limit, (ground.min - GROUND_MARGIN - ground.base) * pixelPerMeter));

        float[] near = new float[8];
        getPlaneExtents(near, high);
        getPlaneExtents(box, low);

        /* direction of view on the map */
        float dx = box[4] + box[6] - box[0] - box[2];
        float dy = box[5] + box[7] - box[1] - box[3];
        /* the sides of the planes are parallel: extend those of the lowest to the bottom of the highest */
        for (int i = 0; i < 4; i += 2) {
            int top = 6 - i;
            float sx = box[i] - box[top], sy = box[i + 1] - box[top + 1];
            float side = sx * dx + sy * dy;
            if (side == 0)
                continue;
            float f = ((near[i] - box[top]) * dx + (near[i + 1] - box[top + 1]) * dy) / side;
            if (f > 1) {
                box[i] = box[top] + f * sx;
                box[i + 1] = box[top + 1] + f * sy;
            }
        }
    }

    /**
     * A box around everything that is visible.
     */
    private synchronized void getGlobeExtents(float[] box, Globe globe) {
        double minX = 0, maxX = 0, minY = mPos.y, maxY = mPos.y;
        double[] from = new double[3], to = new double[3], p = new double[2];
        /* along the border of the screen; where it is beside the globe, this follows the horizon */
        final int n = 12;
        for (int side = 0; side < 4; side++)
            for (int i = 0; i < n; i++) {
                float a = 2f * i / n - 1;
                float x = side == 0 ? a : side == 1 ? 1 : side == 2 ? -a : -1;
                float y = side == 0 ? -1 : side == 1 ? a : side == 2 ? 1 : -a;
                getLine(x, y, from, to);
                globe.hit(x, y, from, to, p);
                minX = Math.min(minX, p[0]);
                maxX = Math.max(maxX, p[0]);
                minY = Math.min(minY, p[1]);
                maxY = Math.max(maxY, p[1]);
            }
        /* all meridians meet there */
        if (globe.isOnScreen(0, Globe.NORTH_POLE, 1)) {
            minX = -0.5;
            maxX = 0.5;
            minY = 0;
        }
        if (globe.isOnScreen(0, Globe.SOUTH_POLE, 1)) {
            minX = -0.5;
            maxX = 0.5;
            maxY = 1;
        }

        double size = mPos.scale * Tile.SIZE;
        box[2] = box[4] = (float) (minX * size);
        box[0] = box[6] = (float) (maxX * size);
        box[5] = box[7] = (float) ((minY - mPos.y) * size);
        box[1] = box[3] = (float) ((maxY - mPos.y) * size);
    }

    /**
     * The line of sight through a point of the screen.
     *
     * @param x    -1 to 1
     * @param y    -1 to 1
     * @param from set to the point on the near plane
     * @param to   set to the point on the far plane
     */
    private void getLine(float x, float y, double[] from, double[] to) {
        for (int end = 0; end < 2; end++) {
            mv[0] = x;
            mv[1] = y;
            mv[2] = end == 0 ? -1 : 1;
            mUnprojMatrix.prj(mv);
            double[] out = end == 0 ? from : to;
            out[0] = mv[0];
            out[1] = mv[1];
            out[2] = mv[2];
        }
    }

    /**
     * @return null when the map is flat at the current position
     */
    public synchronized Globe getGlobe() {
        Ground ground = mGround;
        if (ground == null || !ground.globe)
            return null;
        float amount = Globe.getAmount(mPos);
        if (amount == 0)
            return null;

        double[] eye = new double[3], to = new double[3];
        getLine(0, 0, eye, to);
        double back = VIEW_NEAR / (VIEW_FAR - VIEW_NEAR);
        for (int i = 0; i < 3; i++)
            eye[i] -= (to[i] - eye[i]) * back;
        float[] matrix = new float[16];
        mViewProjMatrix.get(matrix);
        return new Globe(mPos, amount, matrix, eye);
    }

    /**
     * Scale that decides which tiles are loaded and how they are drawn. On a globe it depends on the
     * size of the globe instead of the scale at the center, so that it stays the same while the globe
     * is turned.
     */
    public synchronized double getDetailScale() {
        Ground ground = mGround;
        float amount = ground == null || !ground.globe ? 0 : Globe.getAmount(mPos);
        if (amount == 0)
            return mPos.scale;
        /* close to the poles there would be too many tiles */
        double cos = Math.max(0.5, Globe.cosLatitude(mPos.y));
        return Math.max(mMinScale, mPos.scale * Math.pow(cos, -amount));
    }

    /**
     * Set the ground that is drawn, or null for a flat map. Points on the map are then on the ground
     * for all functions of this class.
     */
    public synchronized void setGround(Ground ground) {
        mGround = ground;
    }

    /**
     * @return null on a flat map
     */
    public Ground getGround() {
        return mGround;
    }

    /**
     * @return pixels per meter of height as it is drawn, 0 where the ground is even because it is zoomed
     * out
     */
    public float getPixelPerMeter() {
        double part = Math.log(mPos.scale) / Math.log(2) - Ground.MIN_ZOOM;
        if (part <= 0)
            return 0;
        Ground ground = mGround;
        float exaggeration = ground == null ? 1 : ground.exaggeration;
        return (float) (exaggeration * Math.min(1, part) / MercatorProjection.groundResolution(mPos));
    }

    /**
     * Height of the ground in pixels relative to the center of the map, 0 on a flat map.
     */
    public float getGroundHeight(double x, double y) {
        Ground ground = mGround;
        if (ground == null)
            return 0;
        float elevation = ground.getElevation(x, y);
        return Float.isNaN(elevation) ? 0 : (elevation - ground.base) * getPixelPerMeter();
    }

    /**
     * Follow the line of sight through a point of the screen from the viewer to the ground.
     *
     * @param x   -1 to 1
     * @param y   -1 to 1
     * @param out set to pixels relative to the center of the map
     * @return false if it doesn't hit the ground
     */
    private boolean hitGround(float x, float y, float[] out) {
        Ground ground = mGround;
        if (ground == null)
            return false;

        mv[0] = x;
        mv[1] = y;
        mv[2] = -1;
        mUnprojMatrix.prj(mv);
        double nx = mv[0], ny = mv[1], nz = mv[2];
        mv[0] = x;
        mv[1] = y;
        mv[2] = 1;
        mUnprojMatrix.prj(mv);
        double dx = mv[0] - nx, dy = mv[1] - ny, dz = mv[2] - nz;
        if (dz >= 0)
            return false;

        float pixelPerMeter = getPixelPerMeter();
        double start = Math.max(0, ((ground.max - ground.base) * pixelPerMeter + 1 - nz) / dz);
        double end = Math.min(1, ((ground.min - ground.base) * pixelPerMeter - 1 - nz) / dz);
        double size = mPos.scale * Tile.SIZE;
        double step = ground.resolution * size / 2 / Math.max(1e-6, Math.sqrt(dx * dx + dy * dy));
        step = Math.max(step, (end - start) / 1000);

        double above = start;
        for (double t = start; t <= end + step; t += step) {
            float elevation = ground.getElevation(mPos.x + (nx + t * dx) / size, mPos.y + (ny + t * dy) / size);
            if (Float.isNaN(elevation) || nz + t * dz > (elevation - ground.base) * pixelPerMeter) {
                above = t;
                continue;
            }
            /* between the last two steps */
            double below = t;
            for (int i = 0; i < 12; i++) {
                double mid = (above + below) / 2;
                elevation = ground.getElevation(mPos.x + (nx + mid * dx) / size, mPos.y + (ny + mid * dy) / size);
                if (Float.isNaN(elevation) || nz + mid * dz > (elevation - ground.base) * pixelPerMeter)
                    above = mid;
                else
                    below = mid;
            }
            out[0] = (float) (nx + below * dx);
            out[1] = (float) (ny + below * dy);
            return true;
        }
        return false;
    }

    /**
     * Whether a point on the ground is behind higher ground or behind the horizon of the globe. Always
     * false on a flat map.
     *
     * @param x map position, 0 to 1
     * @param y map position, 0 to 1
     */
    public synchronized boolean isHidden(double x, double y) {
        Ground ground = mGround;
        if (ground == null)
            return false;

        Globe globe = getGlobe();
        if (globe != null)
            return globe.isHidden(x, y);

        float pixelPerMeter = getPixelPerMeter();
        if (pixelPerMeter == 0)
            return false;
        double size = mPos.scale * Tile.SIZE;
        double px = (x - mPos.x) * size, py = (y - mPos.y) * size;
        double pz = getGroundHeight(x, y);

        /* the line from the point to the viewer */
        mv[0] = (float) px;
        mv[1] = (float) py;
        mv[2] = (float) pz;
        mViewProjMatrix.prj(mv);
        mv[2] = -1;
        mUnprojMatrix.prj(mv);
        double dx = mv[0] - px, dy = mv[1] - py, dz = mv[2] - pz;
        double length = Math.sqrt(dx * dx + dy * dy);
        if (dz <= 0 || length == 0)
            return false;

        double cell = ground.resolution * size;
        double end = Math.min(1, ((ground.max - ground.base) * pixelPerMeter - pz) / dz);
        double step = Math.max(cell / length, end / 500);
        /* the ground around the point itself is only about as high as it seems */
        for (double t = 2 * step; t < end; t += step) {
            float elevation = ground.getElevation(x + t * dx / size, y + t * dy / size);
            if ((elevation - ground.base) * pixelPerMeter > pz + t * dz)
                return true;
        }
        return false;
    }

    /**
     * Whether the viewer and everything that is cut off in front of it are above the ground.
     */
    protected boolean isClearOfGround() {
        Ground ground = mGround;
        if (ground == null)
            return true;

        double size = mPos.scale * Tile.SIZE;
        float pixelPerMeter = getPixelPerMeter();
        /* the center may have moved since the ground was drawn */
        float base = ground.getSurroundingElevation(mPos.x, mPos.y);
        if (Float.isNaN(base))
            base = ground.base;
        float margin = mWidth * GROUND_CLEARANCE;

        /* along the lower edge of the screen */
        for (int i = -2; i <= 2; i++) {
            mv[0] = i / 2f;
            mv[1] = -1;
            mv[2] = -1;
            mUnprojMatrix.prj(mv);
            double nx = mv[0], ny = mv[1], nz = mv[2];
            mv[0] = i / 2f;
            mv[1] = -1;
            mv[2] = 1;
            mUnprojMatrix.prj(mv);
            /* from the viewer (0) to the near plane (1) */
            double scale = VIEW_NEAR / (VIEW_FAR - VIEW_NEAR);
            double dx = (mv[0] - nx) * scale, dy = (mv[1] - ny) * scale, dz = (mv[2] - nz) * scale;
            for (int j = 0; j <= 4; j++) {
                double t = j / 4.0 - 1;
                float elevation = ground.getSurroundingElevation(mPos.x + (nx + t * dx) / size,
                        mPos.y + (ny + t * dy) / size);
                if ((elevation - base) * pixelPerMeter > nz + t * dz - margin)
                    return false;
            }
        }
        return true;
    }

    /**
     * Get the point that appears at the same place of the screen when the map is flat.
     *
     * @param x   map position, 0 to 1
     * @param y   map position, 0 to 1
     * @param out set to pixels relative to the center of the map
     */
    public synchronized void toPlane(double x, double y, float[] out) {
        toView(x, y);
        mViewProjMatrix.prj(mv);
        unproject(mv[0], mv[1], 0, out, 0);
    }

    /**
     * Set the temporary vector to the position in pixels relative to the center of the map, on the
     * ground or the globe.
     */
    private void toView(double x, double y) {
        Globe globe = getGlobe();
        if (globe != null) {
            double[] p = new double[3];
            globe.project(x, y, p);
            mv[0] = (float) p[0];
            mv[1] = (float) p[1];
            mv[2] = (float) p[2];
            return;
        }
        double size = mPos.scale * Tile.SIZE;
        double dx = x - mPos.x;
        /* terrain is drawn across the date line */
        mv[0] = (float) ((mGround == null ? dx : Globe.wrap(dx)) * size);
        mv[1] = (float) ((y - mPos.y) * size);
        mv[2] = getGroundHeight(x, y);
    }

    protected synchronized void unproject(float x, float y, float[] coords, int position) {
        unproject(x, y, 0, coords, position);
    }

    /**
     * @param z height of the horizontal plane to hit, in pixels
     */
    private synchronized void unproject(float x, float y, float z, float[] coords, int position) {
        // Get point for near / opposite plane
        mv[0] = x;
        mv[1] = y;
        mv[2] = -1;
        mUnprojMatrix.prj(mv);
        double nx = mv[0];
        double ny = mv[1];
        double nz = mv[2] - z;

        // Get point for far plane
        mv[0] = x;
        mv[1] = y;
        mv[2] = 1;
        mUnprojMatrix.prj(mv);
        double fx = mv[0];
        double fy = mv[1];
        double fz = mv[2] - z;

        // Calc diffs
        double dx = fx - nx;
        double dy = fy - ny;
        double dz = fz - nz;

        double dist;
        if (y > 0 && nz < dz && fz > dz) {
            /* Keep far distance (y > 0), while world flips between the screen coordinates.
             * Screen coordinates can't be correctly converted to map coordinates
             * as map plane doesn't intersect with top screen corners.
             */
            dist = 1; // Far plane
        } else if (y < 0 && fz < dz && nz > dz) {
            /* Keep near distance (y < 0), while world flips between the screen coordinates.
             * Screen coordinates can't be correctly converted to map coordinates
             * as map plane doesn't intersect with bottom screen corners.
             */
            dist = 0; // Near plane
        } else {
            // Calc factor to get map coordinates on current distance
            dist = Math.abs(-nz / dz);
            if (Double.isNaN(dist) || dist > 1) {
                // Limit distance as it may exceeds to infinity
                dist = 1; // Far plane
            }
        }

        // near + dist * (far - near)
        coords[position + 0] = (float) (nx + dist * dx);
        coords[position + 1] = (float) (ny + dist * dy);
    }

    /**
     * Get the minimal axis-aligned BoundingBox that encloses
     * the visible part of the map. Sets box to map coordinates:
     * xmin,ymin,xmax,ymax
     */
    public synchronized Box getBBox(Box box, int expand) {
        if (box == null)
            box = new Box();

        float[] coords = mViewCoords;
        getMapExtents(coords, expand);

        box.xmin = coords[0];
        box.xmax = coords[0];
        box.ymin = coords[1];
        box.ymax = coords[1];

        for (int i = 2; i < 8; i += 2) {
            box.xmin = Math.min(box.xmin, coords[i]);
            box.xmax = Math.max(box.xmax, coords[i]);
            box.ymin = Math.min(box.ymin, coords[i + 1]);
            box.ymax = Math.max(box.ymax, coords[i + 1]);
        }

        double cs = mPos.scale * Tile.SIZE;
        double cx = mPos.x * cs;
        double cy = mPos.y * cs;

        box.xmin = (cx + box.xmin) / cs;
        box.xmax = (cx + box.xmax) / cs;
        box.ymin = (cy + box.ymin) / cs;
        box.ymax = (cy + box.ymax) / cs;

        return box;
    }

    /**
     * Get the GeoPoint for x,y from screen coordinates.
     *
     * @param x screen coordinate
     * @param y screen coordinate
     * @return the corresponding GeoPoint
     */
    public synchronized GeoPoint fromScreenPoint(float x, float y) {
        fromScreenPoint(x, y, mMovePoint);
        return new GeoPoint(
                MercatorProjection.toLatitude(mMovePoint.y),
                MercatorProjection.toLongitude(mMovePoint.x));
    }

    protected void unprojectScreen(double x, double y, float[] out) {
        /* scale to -1..1 */
        float mx = (float) (1 - (x / mWidth * 2));
        float my = (float) (1 - (y / mHeight * 2));

        Globe globe = getGlobe();
        if (globe != null) {
            double[] from = new double[3], to = new double[3], p = new double[2];
            getLine(-mx, my, from, to);
            globe.hit(-mx, my, from, to, p);
            double size = mPos.scale * Tile.SIZE;
            out[0] = (float) (p[0] * size);
            out[1] = (float) ((p[1] - mPos.y) * size);
            return;
        }

        if (!hitGround(-mx, my, out))
            unproject(-mx, my, out, 0);
    }

    /**
     * Get the map position x,y from screen coordinates. Beside a globe it is the closest point on its
     * horizon.
     *
     * @param x   screen coordinate
     * @param y   screen coordinate
     * @param out map position as Point {@link MapPosition#getX() x} and {@link MapPosition#getY() y}
     */
    public synchronized void fromScreenPoint(double x, double y, Point out) {
        unprojectScreen(x, y, mu);

        double cs = mPos.scale * Tile.SIZE;
        double cx = mPos.x * cs;
        double cy = mPos.y * cs;

        double dx = cx + mu[0];
        double dy = cy + mu[1];

        dx /= cs;
        dy /= cs;

        while (dx > 1)
            dx -= 1;
        while (dx < 0)
            dx += 1;

        if (dy > 1)
            dy = 1;
        else if (dy < 0)
            dy = 0;

        out.x = dx;
        out.y = dy;
    }

    /**
     * Get the screen pixel for a GeoPoint (relative to center)
     *
     * @param geoPoint the GeoPoint
     * @param out      Point projected to screen pixel relative to center
     */
    public void toScreenPoint(GeoPoint geoPoint, Point out) {
        toScreenPoint(geoPoint, true, out);
    }

    /**
     * Get the screen pixel for a GeoPoint
     *
     * @param geoPoint the GeoPoint
     * @param out      Point projected to screen pixel
     */
    public void toScreenPoint(GeoPoint geoPoint, boolean relativeToCenter, Point out) {
        MercatorProjection.project(geoPoint, out);
        toScreenPoint(out.x, out.y, relativeToCenter, out);
    }

    /**
     * Get the screen pixel for map coordinates (relative to center)
     *
     * @param out Point projected to screen coordinate relative to center
     */
    public void toScreenPoint(double x, double y, Point out) {
        toScreenPoint(x, y, true, out);
    }

    /**
     * Get the screen pixel for map coordinates
     *
     * @param out Point projected to screen coordinate
     */
    public synchronized void toScreenPoint(double x, double y, boolean relativeToCenter, Point out) {

        toView(x, y);
        mv[3] = 1;

        mViewProjMatrix.prj(mv);

        out.x = (mv[0] * (mWidth / 2));
        out.y = -(mv[1] * (mHeight / 2));

        if (!relativeToCenter) {
            out.x += mWidth / 2;
            out.y += mHeight / 2;
        }
    }

    boolean sizeChanged(Viewport viewport) {
        return mHeight != viewport.mHeight || mWidth != viewport.mWidth;
    }

    protected boolean copy(Viewport viewport) {
        boolean sizeChanged = sizeChanged(viewport);

        mHeight = viewport.mHeight;
        mWidth = viewport.mWidth;
        mGround = viewport.mGround;
        mMinScale = viewport.mMinScale;
        mProjMatrix.copy(viewport.mProjMatrix);
        mProjMatrixUnscaled.copy(viewport.mProjMatrixUnscaled);
        mProjMatrixInverse.copy(viewport.mProjMatrixInverse);

        mUnprojMatrix.copy(viewport.mUnprojMatrix);
        mRotationMatrix.copy(viewport.mRotationMatrix);
        mViewMatrix.copy(viewport.mViewMatrix);
        mViewProjMatrix.copy(viewport.mViewProjMatrix);
        return viewport.getMapPosition(mPos) || sizeChanged;
    }

    public double getMaxScale() {
        return mMaxScale;
    }

    public void setMaxScale(double maxScale) {
        this.mMaxScale = maxScale;
    }

    public double getMinScale() {
        return mMinScale;
    }

    public void setMinScale(double minScale) {
        this.mMinScale = minScale;
    }

    public int getMaxZoomLevel() {
        return FastMath.log2((int) mMaxScale);
    }

    public void setMaxZoomLevel(int maxZoomLevel) {
        this.mMaxScale = (1 << maxZoomLevel);
    }

    public int getMinZoomLevel() {
        return FastMath.log2((int) mMinScale);
    }

    public void setMinZoomLevel(int minZoomLevel) {
        this.mMinScale = (1 << minZoomLevel);
    }

    public float getMaxTilt() {
        return mMaxTilt;
    }

    public void setMaxTilt(float maxTilt) {
        this.mMaxTilt = maxTilt;
    }

    public float getMinTilt() {
        return mMinTilt;
    }

    public void setMinTilt(float minTilt) {
        this.mMinTilt = minTilt;
    }

    public float getMaxBearing() {
        return mMaxBearing;
    }

    public void setMaxBearing(float maxBearing) {
        this.mMaxBearing = maxBearing;
    }

    public float getMinBearing() {
        return mMinBearing;
    }

    public void setMinBearing(float minBearing) {
        this.mMinBearing = minBearing;
    }

    public float getMaxRoll() {
        return mMaxRoll;
    }

    public void setMaxRoll(float maxRoll) {
        this.mMaxRoll = maxRoll;
    }

    public float getMinRoll() {
        return mMinRoll;
    }

    public void setMinRoll(float minRoll) {
        this.mMinRoll = minRoll;
    }

    public double getMaxX() {
        return mMaxX;
    }

    public void setMaxX(double maxX) {
        this.mMaxX = maxX;
    }

    public double getMinX() {
        return mMinX;
    }

    public void setMinX(double minX) {
        this.mMinX = minX;
    }

    public double getMaxY() {
        return mMaxY;
    }

    public void setMaxY(double maxY) {
        this.mMaxY = maxY;
    }

    public double getMinY() {
        return mMinY;
    }

    public void setMinY(double minY) {
        this.mMinY = minY;
    }

    public void setMapLimit(double minX, double minY, double maxX, double maxY) {
        this.mMinX = minX;
        this.mMinY = minY;
        this.mMaxX = maxX;
        this.mMaxY = maxY;
    }

    public BoundingBox getMapLimit() {
        return new BoundingBox(
                MercatorProjection.toLatitude(mMaxY), MercatorProjection.toLongitude(mMinX),
                MercatorProjection.toLatitude(mMinY), MercatorProjection.toLongitude(mMaxX)
        );
    }

    public void setMapLimit(BoundingBox mapLimit) {
        this.mMinX = MercatorProjection.longitudeToX(mapLimit.getMinLongitude());
        this.mMinY = MercatorProjection.latitudeToY(mapLimit.getMaxLatitude());
        this.mMaxX = MercatorProjection.longitudeToX(mapLimit.getMaxLongitude());
        this.mMaxY = MercatorProjection.latitudeToY(mapLimit.getMinLatitude());
    }
}
