#ifdef GLES
precision highp float;
#endif
attribute vec4 a_pos;
/* texture x and y, elevation in half meters */
attribute vec3 a_tex_coord;
uniform mat4 u_mv;
uniform mat4 u_proj;
uniform float u_scale;
uniform float u_coord_scale;
uniform vec2 u_div;
/* pixels per meter, elevation at height 0 */
uniform vec2 u_ground;
/* 1 for a globe, 0 for a flat map */
uniform float u_amount;
/* radius in pixels, sine and cosine of the latitude of the center */
uniform vec3 u_globe;
uniform mat4 u_view;
/* move and scale of the vertices on the map, in pixels */
uniform vec3 u_shift;
/* radians per pixel, Mercator latitude of the center in radians */
uniform vec2 u_mercator;
varying vec2 tex_c;

/* see terrain.glsl and Globe */
vec4 bend(vec2 dir, bool billboard) {
    vec2 flat_pos = a_pos.xy * u_shift.z + u_shift.xy;
    float lon = flat_pos.x * u_mercator.x;
    float e = exp(u_mercator.y - flat_pos.y * u_mercator.x);
    float cosLat = 2.0 / (e + 1.0 / e);
    float sinLat = 0.5 * cosLat * (e - 1.0 / e);
    float sinLon = sin(lon);
    float cosLon = cos(lon);
    vec3 p = vec3(cosLat * sinLon,
            u_globe.y * cosLat * cosLon - u_globe.z * sinLat,
            u_globe.y * sinLat + u_globe.z * cosLat * cosLon - 1.0) * u_globe.x;
    p = mix(vec3(flat_pos, 0.0), p, u_amount);
    if (billboard)
        return u_proj * (u_view * vec4(p, 1.0) + vec4(dir / u_coord_scale, 0.0, 0.0));

    vec3 east = vec3(cosLon, -u_globe.y * sinLon, -u_globe.z * sinLon);
    vec3 south = vec3(sinLat * sinLon,
            u_globe.y * sinLat * cosLon + u_globe.z * cosLat,
            u_globe.z * sinLat * cosLon - u_globe.y * cosLat);
    vec2 d = dir * u_scale * u_shift.z;
    p += d.x * mix(vec3(1.0, 0.0, 0.0), east, u_amount) + d.y * mix(vec3(0.0, 1.0, 0.0), south, u_amount);
    return u_proj * (u_view * vec4(p, 1.0));
}

void main() {
    vec4 pos;
    vec2 dir = a_pos.zw;
    float coord_scale = 1.0 / u_coord_scale;
    float z = a_tex_coord.z == -32768.0 ? 0.0 : (a_tex_coord.z * 0.5 - u_ground.y) * u_ground.x;
    bool billboard = abs(mod(a_pos.x, 2.0)) != 0.0;
    if (u_amount > 0.0) {
        pos = bend(dir, billboard);
    } else if (!billboard) {
        pos = u_proj * (u_mv * vec4(a_pos.xy + dir * u_scale, z, 1.0));
    } else { // place as billboard
        vec4 center = u_mv * vec4(a_pos.xy, z, 1.0);
        pos = u_proj * (center + vec4(dir * coord_scale, 0.0, 0.0));
    }
    gl_Position = pos;
    tex_c = a_tex_coord.xy * u_div;
}

$$

#ifdef GLES
precision highp float;
#endif
uniform sampler2D u_tex;
varying vec2 tex_c;

void main() {
    gl_FragColor = texture2D(u_tex, tex_c.xy);
}
