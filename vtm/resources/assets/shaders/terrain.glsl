#ifdef GLES
precision highp float;
#endif
/* position in the tile, 0 to 1 */
attribute vec2 a_pos;
/* meters */
attribute float a_height;
uniform mat4 u_mvp;
uniform float u_base;
varying vec2 v_tex;
varying float v_height;

void main() {
    v_tex = a_pos;
    v_height = a_height;
    gl_Position = u_mvp * vec4(a_pos, a_height - u_base, 1.0);
}

$$

#ifdef GLES
precision highp float;
#endif
varying vec2 v_tex;
varying float v_height;
uniform sampler2D u_tex;

void main() {
#ifdef DEBUG_HEIGHT
    /* meters in red and green, position in the tile in blue */
    float h = floor(v_height + 0.5);
    gl_FragColor = vec4(floor(h / 256.0) / 255.0, mod(h, 256.0) / 255.0, 0.0, 1.0);
#else
    gl_FragColor = texture2D(u_tex, v_tex);
#endif
}
