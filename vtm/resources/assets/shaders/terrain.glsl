#ifdef GLES
precision highp float;
#endif
/* position in the tile, 0 to 1, a bit outside of that at the lowered border */
attribute vec2 a_pos;
/* meters */
attribute float a_height;
/* flat tile */
uniform mat4 u_mvp;
/* pixels per meter, elevation at height 0 */
uniform vec2 u_ground;
/* how much lower the border is, in pixels */
uniform float u_skirt;
/* 1 for a globe, 0 for a flat map */
uniform float u_amount;
uniform mat4 u_viewproj;
/* radius in pixels, sine and cosine of the latitude of the center */
uniform vec3 u_globe;
/* longitude from the center and width, Mercator latitude and height, in radians */
uniform vec4 u_tile;
/* whether the tile reaches to the north and to the south pole */
uniform vec2 u_poles;
varying vec2 v_tex;
varying float v_height;
#ifdef CURSOR
/* corner and width of the tile, in pixels from the center of the map */
uniform vec3 u_place;
/* rotation and scale from there to the picture, position of its center */
uniform vec4 u_cursor;
/* position in the picture, and whether this is the near side of the globe */
varying vec3 v_cursor;
#endif

void main() {
    vec2 tile = clamp(a_pos, 0.0, 1.0);
    v_tex = tile;
    v_height = a_height;
    float z = (a_height - u_ground.y) * u_ground.x;
    float pole = u_poles.x * step(a_pos.y, -0.001) - u_poles.y * step(1.001, a_pos.y);
    if (a_pos != tile && pole == 0.0)
        z -= u_skirt;
    vec4 pos = u_mvp * vec4(tile, z, 1.0);
#ifdef CURSOR
    vec3 ground = vec3(u_place.xy + tile * u_place.z, 1.0);
#endif

    if (u_amount > 0.0) {
        float lon = u_tile.x + tile.x * u_tile.y;
        /* two pi farther it is practically the pole */
        float e = exp(u_tile.z - tile.y * u_tile.w + pole * 6.2831853);
        float cosLat = 2.0 / (e + 1.0 / e);
        float sinLat = 0.5 * cosLat * (e - 1.0 / e);
        float c = cosLat * cos(lon);
        vec3 up = vec3(cosLat * sin(lon),
                u_globe.y * c - u_globe.z * sinLat,
                u_globe.y * sinLat + u_globe.z * c);
#ifdef CURSOR
        ground = mix(ground, vec3(up.xy * u_globe.x, up.z), u_amount);
#endif
        vec3 p = up * (u_globe.x + z);
        p.z -= u_globe.x;
        pos = mix(pos, u_viewproj * vec4(p, 1.0), u_amount);
    }
    gl_Position = pos;
#ifdef CURSOR
    v_cursor = vec3(ground.x * u_cursor.x - ground.y * u_cursor.y + u_cursor.z,
            ground.x * u_cursor.y + ground.y * u_cursor.x + u_cursor.w,
            ground.z);
#endif
}

$$

#ifdef GLES
precision highp float;
#endif
varying vec2 v_tex;
varying float v_height;
uniform sampler2D u_tex;
#ifdef CURSOR
varying vec3 v_cursor;
uniform float u_alpha;
#endif

void main() {
#ifdef CURSOR
    if (v_cursor.z < 0.0 || v_cursor.xy != clamp(v_cursor.xy, 0.0, 1.0))
        discard;
    /* the tilted ground takes a smaller picture, which would be blurred across, too */
    gl_FragColor = texture2D(u_tex, v_cursor.xy, -1.0) * u_alpha;
#elif defined(DEBUG_HEIGHT)
    /* meters in red and green, position in the tile in blue */
    float h = floor(v_height + 0.5);
    gl_FragColor = vec4(floor(h / 256.0) / 255.0, mod(h, 256.0) / 255.0, 0.0, 1.0);
#else
    gl_FragColor = texture2D(u_tex, v_tex);
#endif
}
