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

import org.oscim.backend.CanvasAdapter;
import org.oscim.layers.tile.MapTile;
import org.oscim.tiling.ITileDataSink;
import org.oscim.tiling.ITileDataSource;
import org.oscim.tiling.QueryResult;
import org.oscim.tiling.TileSource;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.logging.Logger;

/**
 * Raster tiles from an MBTiles file, for tests on the desktop.
 */
class MbtilesTileSource extends TileSource {

    private static final Logger log = Logger.getLogger(MbtilesTileSource.class.getName());

    private final File mFile;

    MbtilesTileSource(File file, int zoomMin, int zoomMax) {
        super(zoomMin, zoomMax);
        mFile = file;
    }

    @Override
    public ITileDataSource getDataSource() {
        return new DataSource();
    }

    @Override
    public OpenResult open() {
        return mFile.canRead() ? OpenResult.SUCCESS : new OpenResult("cannot read " + mFile);
    }

    @Override
    public void close() {
    }

    /**
     * Each loader thread has its own.
     */
    private class DataSource implements ITileDataSource {

        private Connection mConnection;
        private PreparedStatement mStatement;

        @Override
        public synchronized void query(MapTile tile, ITileDataSink sink) {
            QueryResult result = QueryResult.FAILED;
            try {
                if (mStatement == null) {
                    mConnection = DriverManager.getConnection("jdbc:sqlite:" + mFile);
                    mStatement = mConnection.prepareStatement(
                            "SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?");
                }
                mStatement.setInt(1, tile.zoomLevel);
                mStatement.setInt(2, tile.tileX);
                /* rows are counted from the south */
                mStatement.setInt(3, (1 << tile.zoomLevel) - 1 - tile.tileY);
                try (ResultSet rows = mStatement.executeQuery()) {
                    if (rows.next()) {
                        sink.setTileImage(CanvasAdapter.decodeBitmap(new ByteArrayInputStream(rows.getBytes(1))));
                        result = QueryResult.SUCCESS;
                    }
                }
            } catch (SQLException | IOException e) {
                log.severe(tile + ": " + e);
            }
            sink.completed(result);
        }

        @Override
        public synchronized void dispose() {
            try {
                if (mConnection != null)
                    mConnection.close();
            } catch (SQLException e) {
                log.warning(e.toString());
            }
            mConnection = null;
            mStatement = null;
        }

        @Override
        public void cancel() {
        }
    }
}
