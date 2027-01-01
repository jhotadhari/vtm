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

import org.oscim.backend.canvas.Bitmap;
import org.oscim.layers.tile.MapTile;
import org.oscim.layers.tile.TileLayer;
import org.oscim.layers.tile.TileLoader;
import org.oscim.layers.tile.TileManager;
import org.oscim.map.Map;
import org.oscim.tiling.QueryResult;

/**
 * Shows the map as 3D terrain: all layers whose renderer is
 * {@link org.oscim.renderer.LayerRenderer#isDraped() draped} are drawn on the ground.
 */
public class TerrainLayer extends TileLayer {

    private static final int CACHE_LIMIT = 60;
    private final ElevationSource mSource;

    public TerrainLayer(Map map, ElevationSource source) {
        this(map, source, false);
    }

    /**
     * @param source null if the ground is even everywhere
     * @param globe  whether the map becomes a globe when it is zoomed out
     */
    public TerrainLayer(Map map, ElevationSource source, boolean globe) {
        super(map, new TileManager(map, CACHE_LIMIT));
        mSource = source;
        mTileManager.setZoomLevel(map.viewport().getMinZoomLevel(), map.viewport().getMaxZoomLevel());
        setRenderer(new TerrainRenderer(map, source, globe));
        initLoader(getNumLoaders());
    }

    /**
     * @param exaggeration mountains are drawn this many times as high as they are, 1 is true to scale
     */
    public void setExaggeration(float exaggeration) {
        ((TerrainRenderer) mRenderer).setExaggeration(exaggeration);
        mMap.updateMap(true);
    }

    /**
     * Shows a picture at the center of the map that lies on the ground and follows its shape. Seen from
     * above it has its own size in pixels and is upright on the screen, whatever the zoom and bearing.
     * It is drawn over all layers, and faint where the ground is hidden behind other ground.
     *
     * @param cursor null for none, must not be changed or recycled afterwards
     */
    public void setCursor(Bitmap cursor) {
        ((TerrainRenderer) mRenderer).setCursor(cursor);
        mMap.updateMap(true);
    }

    /**
     * Free the textures of the terrain. They are drawn again with the next frame, so this is for a map
     * that is not visible. To be called on the GL thread.
     */
    public void releaseTextures() {
        ((TerrainRenderer) mRenderer).releaseTextures();
    }

    @Override
    protected TileLoader createLoader() {
        return new TileLoader(mTileManager) {
            @Override
            protected boolean loadTile(MapTile tile) {
                tile.addData(TerrainLayer.class, new TerrainGrid(tile.tileX, tile.tileY, tile.zoomLevel, mSource));
                completed(QueryResult.SUCCESS);
                return true;
            }

            @Override
            public void dispose() {
            }

            @Override
            public void cancel() {
            }
        };
    }
}
