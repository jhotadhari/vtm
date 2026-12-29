/*
 * Copyright 2014 Hannes Janetzek
 * Copyright 2018 Gustl22
 * Copyright 2021 devemux86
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
package org.oscim.layers.vector;

import org.oscim.core.Box;
import org.oscim.core.GeometryBuffer;
import org.oscim.core.MapPosition;
import org.oscim.core.Tile;
import org.oscim.event.Event;
import org.oscim.layers.Layer;
import org.oscim.map.Map;
import org.oscim.map.Map.UpdateListener;
import org.oscim.map.Viewport;
import org.oscim.renderer.BucketRenderer;
import org.oscim.renderer.GLViewport;
import org.oscim.renderer.MapRenderer;
import org.oscim.renderer.bucket.RenderBuckets;
import org.oscim.utils.async.SimpleWorker;
import org.oscim.utils.geom.TileClipper;

public abstract class AbstractVectorLayer<T> extends Layer implements UpdateListener {

    protected static final double UNSCALE_COORD = 4;

    // limit coords to maximum resolution of GL.Short
    private static final int MAX_CLIP = (int) (Short.MAX_VALUE / MapRenderer.COORD_SCALE);

    protected final GeometryBuffer mGeom = new GeometryBuffer(128, 4);
    protected final TileClipper mClipper = new TileClipper(-MAX_CLIP, -MAX_CLIP, MAX_CLIP, MAX_CLIP);

    protected final Worker mWorker;
    protected long mUpdateDelay = 50;

    protected boolean mUpdate = true;

    /**
     * What was prepared last when the map has a {@link org.oscim.map.Ground}, null on a flat map.
     */
    private volatile Prepared mPrepared;

    public AbstractVectorLayer(Map map) {
        super(map);
        mWorker = new Worker(mMap);
        mRenderer = new Renderer();
    }

    @Override
    public void onDetach() {
        super.onDetach();

        mWorker.cancel(true);
    }

    @Override
    public void onMapEvent(Event e, MapPosition pos) {
        if (mUpdate) {
            mUpdate = false;
            mWorker.submit(0);
        } else if (e == Map.CLEAR_EVENT || e == Map.POSITION_EVENT && !isPrepared(pos)) {
            /* throttle worker */
            mWorker.submit(mUpdateDelay);
        }
    }

    public void update() {
        mWorker.submit(0);
    }

    /**
     * On the ground, the layer is drawn into the textures of tiles. These are kept as long as the
     * content doesn't change, so it is prepared for more than the visible part, and not for each
     * position of the map.
     */
    private boolean isPrepared(MapPosition pos) {
        Prepared p = mPrepared;
        if (p == null || mMap.viewport().getGround() == null)
            return false;
        if (p.zoomLevel != pos.zoomLevel || Math.abs(pos.scale / p.scale - 1) > 0.25)
            return false;
        Box view = mMap.viewport().getBBox(null, 0);
        toWorld(view);
        return view.inside(p.area) || p.isSimilar(view);
    }

    private static class Prepared {
        final int zoomLevel;
        final double scale;
        final Box view, area;

        /**
         * @param view the visible part of the map
         */
        Prepared(MapPosition pos, Box view) {
            zoomLevel = pos.zoomLevel;
            scale = pos.scale;
            this.view = view;
            area = new Box(view);
            double w = view.getWidth() / 2, h = view.getHeight() / 2;
            area.xmin -= w;
            area.xmax += w;
            area.ymin -= h;
            area.ymax += h;
            toWorld(area);
            /* everything outside is clipped */
            double max = (MAX_CLIP - 1) * UNSCALE_COORD / (Tile.SIZE * pos.scale);
            area.xmin = Math.max(area.xmin, pos.x - max);
            area.xmax = Math.min(area.xmax, pos.x + max);
            area.ymin = Math.max(area.ymin, pos.y - max);
            area.ymax = Math.min(area.ymax, pos.y + max);
        }

        /**
         * When more is visible than can be prepared, the map has to move a bit before it is worth
         * trying again.
         */
        boolean isSimilar(Box other) {
            double w = view.getWidth() / 10, h = view.getHeight() / 10;
            return Math.abs(other.xmin - view.xmin) < w && Math.abs(other.xmax - view.xmax) < w
                    && Math.abs(other.ymin - view.ymin) < h && Math.abs(other.ymax - view.ymax) < h;
        }
    }

    /**
     * Across the date line, everything between the ends of the map is needed.
     */
    private static void toWorld(Box box) {
        if (box.xmin < 0 || box.xmax > 1) {
            box.xmin = 0;
            box.xmax = 1;
        }
        box.ymin = Math.max(0, box.ymin);
        box.ymax = Math.min(1, box.ymax);
    }

    protected abstract void processFeatures(Task t, Box b);

    protected static class Task {
        public final RenderBuckets buckets = new RenderBuckets();
        public final MapPosition position = new MapPosition();
        /**
         * The part of the map to prepare in Mercator coordinates, null on a flat map.
         */
        public Box area;
        /**
         * To be set by {@link #processFeatures} when {@link #area} is set. Without it, all visible
         * tiles are drawn again after each call.
         */
        public ContentStamps stamps;
    }

    protected class Worker extends SimpleWorker<Task> {

        public Worker(Map map) {
            super(map, 50, new Task(), new Task());
        }

        /**
         * automatically in sync with worker thread
         */
        @Override
        public void cleanup(Task t) {
            if (t.buckets != null)
                t.buckets.clear();
            t.stamps = null;
        }

        /**
         * running on worker thread
         */
        @Override
        public boolean doWork(Task t) {

            Box bbox;
            //float[] box = new float[8];

            Viewport v = mMap.viewport().getSyncViewport();
            synchronized (v) {
                bbox = v.getBBox(null, 0);
                //v.getMapExtents(box, 0);
                v.getMapPosition(t.position);
            }

            t.area = null;
            if (mMap.viewport().getGround() != null) {
                toWorld(bbox);
                Prepared p = new Prepared(t.position, bbox);
                bbox = new Box(p.area);
                t.area = p.area;
                mPrepared = p;
            } else
                mPrepared = null;

            /* Hmm what is this for? */
            //    double scale = t.position.scale * Tile.SIZE;
            //    t.position.x = (long) (t.position.x * scale) / scale;
            //    t.position.y = (long) (t.position.y * scale) / scale;

            bbox.map2mercator();

            //    double xmin = bbox.xmin;
            //    double xmax = bbox.xmax;
            //    Box lbox = null;
            //    Box rbox = null;
            //    if (bbox.xmin < -180) {
            //        bbox.xmin = -180;
            //        lbox = new Box(bbox);
            //    }
            //    if (bbox.xmax > 180) {
            //        bbox.xmax = 180;
            //        rbox = new Box(bbox);
            //    }

            processFeatures(t, bbox);

            //if (lbox != null) {
            //    t.position.x += 1;
            //    lbox.xmax = 180;
            //    lbox.xmin = xmin + 180;
            //    processFeatures(t, lbox);
            //    t.position.x -= 1;
            //}
            //
            //if (rbox != null) {
            //    t.position.x -= 1;
            //    rbox.xmin = -180;
            //    rbox.xmax = xmax - 180;
            //    processFeatures(t, rbox);
            //    t.position.x += 1;
            //}

            t.buckets.prepare();

            mMap.render();
            return true;
        }
    }

    public class Renderer extends BucketRenderer {
        MapPosition mTmpPos = new MapPosition();
        private ContentStamps mStamps;

        public Renderer() {
            mFlipOnDateLine = true;
        }

        @Override
        public void update(GLViewport v) {

            Task t = mWorker.poll();

            if (t == null)
                return;

            mMapPosition.copy(t.position);
            mMapPosition.setScale(mMapPosition.scale / UNSCALE_COORD);

            buckets.setFrom(t.buckets);
            mStamps = t.stamps;
            /* a tile of the ground is always between both ends of the map, as is the content */
            mFlipOnDateLine = t.area == null;

            compile();
        }

        @Override
        public boolean isDraped() {
            return true;
        }

        @Override
        public int getContentStamp(Tile tile) {
            return mStamps == null ? super.getContentStamp(tile) : mStamps.get(tile);
        }
    }
}
