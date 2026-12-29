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
package org.oscim.test;

import org.oscim.core.MapElement;
import org.oscim.core.MercatorProjection;
import org.oscim.core.Tag;
import org.oscim.core.Tile;
import org.oscim.layers.tile.MapTile;
import org.oscim.theme.StreamRenderTheme;
import org.oscim.tiling.ITileDataSink;
import org.oscim.tiling.ITileDataSource;
import org.oscim.tiling.QueryResult;
import org.oscim.tiling.TileSource;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

/**
 * Some cities and lines with names all over the world, to test labels without a map file.
 */
class WorldLabels extends TileSource {

    static final String[] NAMES = {"Barcelona", "London", "Oslo", "Reykjavik", "Cairo", "Cape Town", "New York",
            "Rio", "Suva", "Honolulu", "Tokyo", "Sydney", "Longyearbyen", "Alert", "McMurdo", "Dakar", "Moscow",
            "Delhi", "Algiers", "Rome", "Bamako", "Quito", "Anchorage", "Pevek"};
    static final double[] POSITIONS = {41.39, 2.17, 51.51, -0.13, 59.91, 10.75, 64.15, -21.94, 30.04, 31.24,
            -33.92, 18.42, 40.71, -74.01, -22.91, -43.17, -18.14, 178.44, 21.31, -157.86, 35.68, 139.69,
            -33.87, 151.21, 78.22, 15.65, 82.5, -62.35, -77.85, 166.67, 14.69, -17.45, 55.76, 37.62, 28.61, 77.21,
            36.75, 3.06, 41.9, 12.5, 12.64, -8.0, -0.18, -78.47, 61.22, -149.9, 69.7, 170.28};

    /**
     * South, west, north, east.
     */
    private static final double[][] LINES = {{44, -5, 47, 12}, {20, -10, 20, 25}, {60, 20, 75, 60}, {-10, 170, -5, 179}};

    static final String THEME = "<rendertheme version=\"1\" map-background=\"#ffffff\">"
            + "<m k=\"place\"><caption k=\"name\" size=\"18\" dy=\"16\" style=\"bold\" fill=\"#000000\" stroke=\"#ffff00\""
            + " stroke-width=\"3\" /></m>"
            + "<m k=\"waterway\"><line stroke=\"#ff00ff\" width=\"1.2\" /><text k=\"name\" size=\"18\" style=\"bold\""
            + " fill=\"#ff00ff\" stroke=\"#ffffff\" stroke-width=\"3\" /></m></rendertheme>";

    WorldLabels() {
        super(0, 17);
    }

    static StreamRenderTheme getTheme() {
        return new StreamRenderTheme("", new ByteArrayInputStream(THEME.getBytes(StandardCharsets.UTF_8)));
    }

    private static float x(Tile tile, double lon) {
        return (float) ((MercatorProjection.longitudeToX(lon) * (1 << tile.zoomLevel) - tile.tileX) * Tile.SIZE);
    }

    private static float y(Tile tile, double lat) {
        return (float) ((MercatorProjection.latitudeToY(lat) * (1 << tile.zoomLevel) - tile.tileY) * Tile.SIZE);
    }

    @Override
    public ITileDataSource getDataSource() {
        return new ITileDataSource() {
            @Override
            public void query(MapTile tile, ITileDataSink sink) {
                for (int i = 0; i < NAMES.length; i++) {
                    float x = x(tile, POSITIONS[2 * i + 1]), y = y(tile, POSITIONS[2 * i]);
                    if (x < 0 || y < 0 || x >= Tile.SIZE || y >= Tile.SIZE)
                        continue;
                    MapElement e = new MapElement();
                    e.startPoints();
                    e.addPoint(x, y);
                    e.tags.add(new Tag("place", "city"));
                    e.tags.add(new Tag("name", NAMES[i], false));
                    sink.process(e);
                }
                for (int i = 0; i < LINES.length; i++) {
                    double[] l = LINES[i];
                    MapElement e = new MapElement();
                    e.startLine();
                    e.addPoint(x(tile, l[1]), y(tile, l[0]));
                    e.addPoint(x(tile, l[3]), y(tile, l[2]));
                    e.tags.add(new Tag("waterway", "river"));
                    e.tags.add(new Tag("name", "Line number " + i, false));
                    sink.process(e);
                }
                sink.completed(QueryResult.SUCCESS);
            }

            @Override
            public void dispose() {
            }

            @Override
            public void cancel() {
            }
        };
    }

    @Override
    public OpenResult open() {
        return OpenResult.SUCCESS;
    }

    @Override
    public void close() {
    }
}
