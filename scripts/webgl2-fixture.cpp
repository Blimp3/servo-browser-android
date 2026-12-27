// Corner positions for the WebGL 2 check of the fixture server.
// clang++ --target=wasm32 -O2 -nostdlib -Wl,--no-entry -o webgl2-fixture.wasm webgl2-fixture.cpp
static float positions[8];

extern "C" __attribute__((export_name("corners"))) const float* corners(float size) {
    for (int i = 0; i < 4; ++i) {
        positions[2 * i] = (i & 1) ? size : -size;
        positions[2 * i + 1] = (i & 2) ? size : -size;
    }
    return positions;
}
