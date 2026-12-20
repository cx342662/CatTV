"""Exercise the Android deinterlace shader offscreen using desktop OpenGL 3.3 and moderngl."""

import struct
from pathlib import Path

import moderngl


SOURCE = Path("app/src/main/java/com/github/avbox/osc/player/effect/InterlaceEffect.kt")
WIDTH, HEIGHT = 128, 64
VERTEX = """#version 330
in vec2 pos;
out vec2 vTexSamplingCoord;
void main() {
    gl_Position = vec4(pos, 0.0, 1.0);
    vTexSamplingCoord = pos * 0.5 + 0.5;
}
"""


def fragment_source():
    source = (Path(__file__).resolve().parents[1] / SOURCE).read_text(encoding="utf-8")
    fragment = source.split('const val FRAGMENT = """')[1].split('"""')[0]
    # Only adapt GLSL ES language bindings. Run the same sampling / comb-detection code.
    return ("#version 330\nout vec4 outColor;\n" + fragment.replace("precision highp float;", "")
            .replace("varying ", "in ").replace("texture2D(", "texture(").replace("gl_FragColor", "outColor"))


def frame(case):
    def value(x, y):
        if case == "ramp":
            return y * 3
        if case == "fine":
            return 240 if y == 19 else 16
        shift = 24 if case == "woven" and y % 2 else 0
        return 240 if x >= 48 + shift else 16

    return bytes(channel for y in range(HEIGHT) for x in range(WIDTH) for channel in [value(x, y)] * 3 + [255])


def main():
    ctx = moderngl.create_standalone_context(require=330)
    print(ctx.info["GL_RENDERER"])
    program = ctx.program(vertex_shader=VERTEX, fragment_shader=fragment_source())
    quad = ctx.buffer(struct.pack("8f", -1, -1, 1, -1, -1, 1, 1, 1))
    vao = ctx.vertex_array(program, [(quad, "2f", "pos")])
    target = ctx.simple_framebuffer((WIDTH, HEIGHT), components=4)
    target.use()
    texture = ctx.texture((WIDTH, HEIGHT), 4)
    texture.use(0)
    program["uTexSampler"].value = 0
    # The two rows at each edge have insufficient same-field neighbours and must be preserved.
    inner = slice(2 * WIDTH * 4, -2 * WIDTH * 4)
    for case in ("ramp", "fine", "woven", "still"):
        source = frame(case)
        texture.write(source)
        expected = bytearray(source)
        if case == "woven":
            expected[inner] = frame("still")[inner]
        for active in (False, True):
            program["uHeight"].value = float(HEIGHT if active else 0)
            vao.render(mode=moderngl.TRIANGLE_STRIP)
            output = target.read(components=4)
            if output != (expected if active else source):
                raise ValueError(f"Pixel mismatch for {case}, active={active}")
        print(case, "passed")
    ctx.release()


if __name__ == "__main__":
    main()
