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

import org.oscim.core.MapPosition;
import org.oscim.core.Tile;
import org.oscim.renderer.GLViewport;

/**
 * Looks straight down on exactly one tile, to draw layers into the texture of that tile. North is
 * at the start of the texture.
 */
class DrapeViewport extends GLViewport {

    private final float[] mMatrix = new float[16];

    /**
     * @param pos position of the map: scale and zoom level decide on styles and line widths
     */
    void set(Tile tile, MapPosition pos) {
        double tiles = 1L << tile.zoomLevel;
        mPos.copy(pos);
        mPos.x = (tile.tileX + 0.5) / tiles;
        mPos.y = (tile.tileY + 0.5) / tiles;
        mPos.bearing = 0;
        mPos.roll = 0;
        mPos.tilt = 0;

        mWidth = mHeight = (float) (Tile.SIZE * pos.scale / tiles);

        /* flat: layers must not depend on depth here, except for the clipping of tiles */
        mMatrix[0] = 2 / mWidth;
        mMatrix[5] = 2 / mHeight;
        mMatrix[10] = 0;
        mMatrix[15] = 1;
        mProjMatrix.set(mMatrix);
        mViewProjMatrix.set(mMatrix);
        mViewMatrix.setIdentity();
        mRotationMatrix.setIdentity();

        float half = mWidth / 2;
        plane[0] = half;
        plane[1] = half;
        plane[2] = -half;
        plane[3] = half;
        plane[4] = -half;
        plane[5] = -half;
        plane[6] = half;
        plane[7] = -half;
    }

    /**
     * As large as at the center of a map that is seen from above.
     */
    @Override
    public float getFlatPointScale() {
        float depth = ((VIEW_FAR + VIEW_NEAR) * VIEW_DISTANCE - 2 * VIEW_FAR * VIEW_NEAR) / (VIEW_FAR - VIEW_NEAR);
        return TerrainRenderer.TEXTURE_SIZE / mWidth / depth;
    }

    @Override
    public boolean isOutside(float x, float y, float size) {
        float half = mWidth / 2;
        /* half a pixel: neighbours only touch the border */
        return x > half - 0.5f || y > half - 0.5f || x + size < -half + 0.5f || y + size < -half + 0.5f;
    }
}
