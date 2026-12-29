/*
 * Copyright 2013 Hannes Janetzek
 * Copyright 2016 Izumi Kawashima
 * Copyright 2017 Longri
 * Copyright 2017-2022 devemux86
 * Copyright 2017 nebular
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
package org.oscim.layers.marker;

import org.oscim.core.MercatorProjection;
import org.oscim.core.Point;
import org.oscim.core.Tile;
import org.oscim.renderer.BucketRenderer;
import org.oscim.map.Globe;
import org.oscim.map.Ground;
import org.oscim.renderer.GLViewport;
import org.oscim.renderer.MapRenderer;
import org.oscim.renderer.bucket.SymbolBucket;
import org.oscim.renderer.bucket.SymbolItem;
import org.oscim.utils.Parameters;
import org.oscim.utils.TimSort;
import org.oscim.utils.geom.GeometryUtils;

import java.util.Comparator;

public class MarkerRenderer extends BucketRenderer {

    protected final MarkerSymbol mDefaultMarker;

    protected final SymbolBucket mSymbolLayer;
    protected final float[] mBox = new float[8];
    protected final MarkerLayer mMarkerLayer;
    protected final Point mMapPoint = new Point();

    /**
     * flag to force update of markers
     */
    protected boolean mUpdate;

    protected InternalItem[] mItems;

    private Ground mGround;

    private static final float MAX_DISTANCE = (Short.MAX_VALUE - 1) / MapRenderer.COORD_SCALE;

    /**
     * To show items on a globe that are partially visible.
     */
    private static final float GLOBE_MARGIN = 1.3f;

    public MarkerRenderer(MarkerLayer markerLayer, MarkerSymbol defaultSymbol) {
        mSymbolLayer = new SymbolBucket();
        mMarkerLayer = markerLayer;
        mDefaultMarker = defaultSymbol;
    }

    @Override
    public synchronized void update(GLViewport v) {
        Ground ground = v.getGround();
        if (!v.changed() && !mUpdate && ground == mGround)
            return;

        mGround = ground;

        mUpdate = false;

        double mx = v.pos.x;
        double my = v.pos.y;
        double scale = Tile.SIZE * v.pos.scale;

        //int changesInvisible = 0;
        //int changedVisible = 0;
        int numVisible = 0;

        // Increase view to show items that are partially visible
        mMarkerLayer.map().viewport().getMapExtents(mBox, Tile.SIZE / 2);

        long flip = (long) (Tile.SIZE * v.pos.scale) >> 1;

        if (mItems == null) {
            if (buckets.get() != null) {
                buckets.clear();
                compile();
            }
            return;
        }

        double angle = Math.toRadians(v.pos.bearing);
        float cos = (float) Math.cos(angle);
        float sin = (float) Math.sin(angle);

        Globe globe = v.getGlobe();

        /* check visibility */
        for (InternalItem it : mItems) {
            it.changes = false;
            it.x = (float) ((it.px - mx) * scale);
            it.y = (float) ((it.py - my) * scale);

            if (it.x > flip)
                it.x -= (flip << 1);
            else if (it.x < -flip)
                it.x += (flip << 1);

            if (globe != null) {
                it.elevation = Float.NaN;
                /* vertices are 16 bit */
                if (Math.abs(it.x) > MAX_DISTANCE || Math.abs(it.y) > MAX_DISTANCE
                        || !globe.isOnScreen(it.px, it.py, GLOBE_MARGIN)) {
                    if (it.visible)
                        it.changes = true;
                    continue;
                }
                show(it, sin, cos);
                numVisible++;
                continue;
            }

            it.elevation = ground == null ? Float.NaN : ground.getElevation(it.px, it.py);
            boolean hidden = ground != null && (Float.isNaN(it.elevation) || v.isHidden(it.px, it.py));

            if (hidden || !GeometryUtils.pointInPoly(it.x, it.y, mBox, 8, 0)) {
                if (it.visible) {
                    it.changes = true;
                    //changesInvisible++;
                }
                continue;
            }

            show(it, sin, cos);
            numVisible++;
        }

        //log.debug(numVisible + " " + changedVisible + " " + changesInvisible);

        /* only update when zoomlevel changed, new items are visible
         * or more than 10 of the current items became invisible */
        //if ((numVisible == 0) && (changedVisible == 0 && changesInvisible < 10))
        //    return;
        buckets.clear();

        if (numVisible == 0) {
            compile();
            return;
        }
        /* keep position for current state */
        mMapPosition.copy(v.pos);
        mMapPosition.bearing = -mMapPosition.bearing;

        sort(mItems, 0, mItems.length);
        //log.debug(Arrays.toString(mItems));
        for (InternalItem it : mItems) {
            if (!it.visible)
                continue;

            if (it.changes) {
                it.visible = false;
                continue;
            }

            MarkerSymbol marker = it.item.getMarker();
            if (marker == null)
                marker = mDefaultMarker;

            SymbolItem s = SymbolItem.pool.get();
            if (marker.isBitmap()) {
                s.set(it.x, it.y, marker.getBitmap(), marker.rotation, marker.isBillboard());
            } else {
                s.set(it.x, it.y, marker.getTextureRegion(), marker.rotation, marker.isBillboard());
            }
            s.offset = marker.getHotspot();
            s.elevation = it.elevation;
            mSymbolLayer.pushSymbol(s);
        }

        buckets.set(mSymbolLayer);
        buckets.prepare();

        compile();
    }

    private static void show(InternalItem it, float sin, float cos) {
        it.dy = sin * it.x + cos * it.y;
        it.visible = true;
    }

    protected void populate(int size) {

        InternalItem[] tmp = new InternalItem[size];

        for (int i = 0; i < size; i++) {
            InternalItem it = new InternalItem();
            tmp[i] = it;
            it.item = mMarkerLayer.createItem(i);
            if (it.item == null)
                continue;

            /* pre-project points */
            MercatorProjection.project(it.item.getPoint(), mMapPoint);
            it.px = mMapPoint.x;
            it.py = mMapPoint.y;
        }
        synchronized (this) {
            mUpdate = true;
            mItems = tmp;
        }
    }

    public void update() {
        mUpdate = true;
    }

    static TimSort<InternalItem> ZSORT = new TimSort<InternalItem>();

    protected void sort(InternalItem[] a, int lo, int hi) {
        int nRemaining = hi - lo;
        if (nRemaining < 2) {
            return;
        }

        if (Parameters.MARKER_SORT)
            ZSORT.doSort(a, zComparator, lo, hi);
    }

    static final Comparator<InternalItem> zComparator = new Comparator<InternalItem>() {
        @Override
        public int compare(InternalItem a, InternalItem b) {
            if (a.visible && b.visible) {
                if (a.dy > b.dy) {
                    return -1;
                }
                if (a.dy < b.dy) {
                    return 1;
                }
            } else if (a.visible) {
                return -1;
            } else if (b.visible) {
                return 1;
            }

            return 0;
        }
    };

    //    /**
    //     * Returns the Item at the given index.
    //     *
    //     * @param position
    //     *            the position of the item to return
    //     * @return the Item of the given index.
    //     */
    //    public final Item getItem(int position) {
    //
    //        synchronized (lock) {
    //            InternalItem item = mItems;
    //            for (int i = mSize - position - 1; i > 0 && item != null; i--)
    //                item = item.next;
    //
    //            if (item != null)
    //                return item.item;
    //
    //            return null;
    //        }
    //    }
}
