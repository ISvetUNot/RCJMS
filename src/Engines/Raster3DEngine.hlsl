#define SKY_HORIZON_RGB 0x1A2750
#define SKY_ZENITH_RGB 0x03040C
#define SKY_MOON_RGB 0xE8E4D0
#define SKY_STAR_WARM 0xFFE9C4
#define SKY_STAR_COOL 0xBFD4FF
#define SKY_STAR_CELL 0.035f
#define SKY_STAR_DENSITY 0.14f
#define SKY_MOON_AZ 2.2f
#define SKY_MOON_EL 0.25f
#define SKY_MOON_RADIUS 0.085f
static int skyLerpGpu(int a, int b, float t) {
    int r = (int)(((a >> 16) & 255) * (1.0f - t) + ((b >> 16) & 255) * t);
    int g = (int)(((a >> 8) & 255) * (1.0f - t) + ((b >> 8) & 255) * t);
    int bl = (int)((a & 255) * (1.0f - t) + (b & 255) * t);
    return (r << 16) | (g << 8) | bl;
}
static int skyAddGpu(int base, int add, float amount) {
    int r = min(255, (int)(((base >> 16) & 255) + ((add >> 16) & 255) * amount));
    int g = min(255, (int)(((base >> 8) & 255) + ((add >> 8) & 255) * amount));
    int b = min(255, (int)((base & 255) + (add & 255) * amount));
    return (r << 16) | (g << 8) | b;
}
static float skyHashGpu(int i, int j, int salt) {
    uint h = (uint)i * 374761393u + (uint)j * 668265263u + (uint)salt * 1442695041u;
    h = (h ^ (h >> 13)) * 1274126177u;
    h = h ^ (h >> 16);
    return (float)(h & 0xFFFFFFu) / 16777216.0f;
}
static int skyColorGpu(float az, float el, float time) {
    float t = clamp(el / 1.1f, 0.0f, 1.0f);
    t = t * t * (3.0f - 2.0f * t);
    int color = skyLerpGpu(SKY_HORIZON_RGB, SKY_ZENITH_RGB, t);
    float gx = az / SKY_STAR_CELL, gy = el / SKY_STAR_CELL;
    int cx = (int)floor(gx), cy = (int)floor(gy);
    float starLight = 0.0f;
    int starColor = 0;
    int nx = (gx - cx < 0.5f) ? -1 : 1, ny = (gy - cy < 0.5f) ? -1 : 1;
    for (int k = 0; k < 4; k++) {
        int dx = (k & 1) == 0 ? 0 : nx;
        int dy = (k & 2) == 0 ? 0 : ny;
        int i = cx + dx, j = cy + dy;
        if (skyHashGpu(i, j, 1) >= SKY_STAR_DENSITY) continue;
        float sx = i + skyHashGpu(i, j, 2), sy = j + skyHashGpu(i, j, 3);
        float size = 0.25f + 0.5f * skyHashGpu(i, j, 4);
        float d = sqrt((gx - sx) * (gx - sx) + (gy - sy) * (gy - sy)) / size;
        if (d >= 1.0f) continue;
        float falloff = (1.0f - d) * (1.0f - d);
        float twinkle = 0.6f + 0.4f * sin(time * (1.2f + 2.5f * skyHashGpu(i, j, 5)) + 6.283f * skyHashGpu(i, j, 6));
        float light = falloff * twinkle;
        if (light > starLight) {
            starLight = light;
            starColor = skyHashGpu(i, j, 7) < 0.5f ? SKY_STAR_WARM : SKY_STAR_COOL;
        }
    }
    if (starLight > 0.0f) color = skyAddGpu(color, starColor, min(1.0f, starLight));
    float dAz = fmod(az - SKY_MOON_AZ, 6.2831853f) * cos(SKY_MOON_EL);
    float dEl = el - SKY_MOON_EL;
    float dMoon2 = dAz * dAz + dEl * dEl;
    if (dMoon2 < SKY_MOON_RADIUS * SKY_MOON_RADIUS * 9.0f) {
        float dMoon = sqrt(dMoon2);
        float glow = exp(-pow(dMoon / (SKY_MOON_RADIUS * 1.8f), 2.0f)) * 0.18f;
        color = skyAddGpu(color, SKY_MOON_RGB, glow);
        if (dMoon < SKY_MOON_RADIUS) {
            float edge = clamp((SKY_MOON_RADIUS - dMoon) / (SKY_MOON_RADIUS * 0.12f), 0.0f, 1.0f);
            color = skyLerpGpu(color, SKY_MOON_RGB, edge);
        }
    }
    return color;
}
static int skyDirGpu(float dx, float dy, float dz, float time) {
    return skyColorGpu(atan2(dy, dx), atan2(dz, sqrt(dx * dx + dy * dy)), time);
}
#define R3D_TILE 16
#define R3D_STRIDE 30
#define R3D_AP_STRIDE 12
#define R3D_MAX_AP 32
#define R3D_MAX_DEPTH 3
#define R3D_STACK 4
#define R3D_CEIL_BASE 0x816E1E
#define R3D_WALL_BASE 0xECD485
#define R3D_FINISH_BASE 0x33FF66
#define R3D_FLOOR_BASE 0xD3AF63
#define R3D_AMBIENT 0.22f
#define R3D_TORCH_RANGE 3.0f
#define R3D_FOG 0x120C1E
#define R3D_FOG_START 2.0f
#define R3D_FOG_RANGE 7.0f
#define R3D_FOG_MAX 0.8f
#define R3D_WARM_RED 0.12f
#define R3D_WARM_BLUE 0.18f
#define R3D_APERTURE_EPS 1e-3f

static int r3dTint(int color, int tint, float amount) {
    int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
    int tr = (tint >> 16) & 255, tg = (tint >> 8) & 255, tb = tint & 255;
    r = (int)(r * (1.0f - amount) + tr * amount);
    g = (int)(g * (1.0f - amount) + tg * amount);
    b = (int)(b * (1.0f - amount) + tb * amount);
    return (r << 16) | (g << 8) | b;
}

static int r3dSample(StructuredBuffer<int>  tex, int tw, int th, float s, float t, int wall, int base) {
    if (tw <= 0 || th <= 0) return base;
    float fs = s - floor(s), ft = t - floor(t);
    int x = min((int)(fs * (float)tw), tw - 1);
    int y = wall ? min((int)((1.0f - ft) * (float)th), th - 1) : min((int)(ft * (float)th), th - 1);
    return tex[y * tw + x];
}
static int r3dDecal(int color, StructuredBuffer<int> slots, StructuredBuffer<int> atlas, int atlasCount,
                    StructuredBuffer<int> lmeta, int layer, int cellX, int cellY, int surface, float u, float v) {
    if (atlasCount <= 0) return color;
    int w = lmeta[layer * 3 + 1], h = lmeta[layer * 3 + 2];
    if (cellX < 0 || cellY < 0 || cellX >= w || cellY >= h || surface < 0 || surface >= 4) return color;
    int decal = slots[(lmeta[layer * 3] + cellY * w + cellX) * 4 + surface];
    if (decal < 0 || decal >= atlasCount) return color;
    int x = clamp((int)((u - floor(u)) * 128.0f), 0, 127);
    int y = clamp((int)((v - floor(v)) * 128.0f), 0, 127);
    int overlay = atlas[decal * 16384 + y * 128 + x], alpha = (overlay >> 24) & 255;
    if (alpha == 0) return color;
    int r = ((color >> 16) & 255) + ((((overlay >> 16) & 255) - ((color >> 16) & 255)) * alpha) / 255;
    int g = ((color >> 8) & 255) + ((((overlay >> 8) & 255) - ((color >> 8) & 255)) * alpha) / 255;
    int b = (color & 255) + (((overlay & 255) - (color & 255)) * alpha) / 255;
    return (r << 16) | (g << 8) | b;
}

static int r3dLight(int color, float shade, float torch, float z) {
    float k = (R3D_AMBIENT + torch) * shade;
    float r = ((color >> 16) & 255) * k * (1.0f + R3D_WARM_RED * torch);
    float g = ((color >> 8) & 255) * k;
    float b = (color & 255) * k * (1.0f - R3D_WARM_BLUE * torch);
    float fog = clamp((z - R3D_FOG_START) / R3D_FOG_RANGE, 0.0f, 1.0f) * R3D_FOG_MAX;
    r = min(255.0f, r * (1.0f - fog) + ((R3D_FOG >> 16) & 255) * fog);
    g = min(255.0f, g * (1.0f - fog) + ((R3D_FOG >> 8) & 255) * fog);
    b = min(255.0f, b * (1.0f - fog) + (R3D_FOG & 255) * fog);
    return ((int)r << 16) | ((int)g << 8) | (int)b;
}

static float r3dWarp(float flat, float r) { return r * sinh(flat / r); }
static float r3dUnwarp(float seen, float r) { float q = seen / r; return r * log(q + sqrt(q * q + 1.0f)); }

static float r3dCellHeight(StructuredBuffer<int>  cells, StructuredBuffer<int>  lmeta, int layer, int x, int y) {
    int off = lmeta[layer * 3], w = lmeta[layer * 3 + 1], h = lmeta[layer * 3 + 2];
    if (x < 0 || y < 0 || x >= w || y >= h) return 1.0f;
    int type = cells[off + y * w + x];
    return type == 1 ? 1.0f : (type == 2 ? 0.5f : 0.0f);
}

static int r3dShadowed(StructuredBuffer<int>  cells, StructuredBuffer<int>  lmeta, int layer,
                       float fx, float fy, float fz, float lx, float ly, float lz) {
    if (r3dCellHeight(cells, lmeta, layer, (int)floor(lx), (int)floor(ly)) > 0.0f) return 0;
    float dx = lx - fx, dy = ly - fy;
    if (abs(dx) + abs(dy) < 1e-9f) return 0;
    float sx = fx + dx * 1e-4f, sy = fy + dy * 1e-4f;
    int cx = (int)floor(sx), cy = (int)floor(sy);
    int stepX = dx > 0.0f ? 1 : -1, stepY = dy > 0.0f ? 1 : -1;
    float tdx = abs(dx) > 1e-12f ? 1.0f / abs(dx) : 1e30f;
    float tdy = abs(dy) > 1e-12f ? 1.0f / abs(dy) : 1e30f;
    float tmx = dx > 0.0f ? (cx + 1 - fx) / dx : (dx < 0.0f ? (cx - fx) / dx : 1e30f);
    float tmy = dy > 0.0f ? (cy + 1 - fy) / dy : (dy < 0.0f ? (cy - fy) / dy : 1e30f);
    float t0 = 0.0f;
    for (int guard = 0; guard < 4096; guard++) {
        float t1 = min(min(tmx, tmy), 1.0f);
        float za = fz + t0 * (lz - fz), zb = fz + t1 * (lz - fz);
        float hgt = r3dCellHeight(cells, lmeta, layer, cx, cy);
        if (hgt > 0.0f && min(za, zb) < hgt) return 1;
        if (t1 >= 1.0f) return 0;
        if (tmx < tmy) { t0 = tmx; tmx += tdx; cx += stepX; }
        else { t0 = tmy; tmy += tdy; cy += stepY; }
    }
    return 0;
}

static float2 r3dToLinked(StructuredBuffer<float> apv, int apBase, float x, float y) {
    float px = x - apv[apBase + 0], py = y - apv[apBase + 1];
    return float2(apv[apBase + 2] + apv[apBase + 4] * px - apv[apBase + 5] * py, apv[apBase + 3] + apv[apBase + 5] * px + apv[apBase + 4] * py);
}

static int r3dThroughChain(StructuredBuffer<float>  apv, int ta, StructuredBuffer<int>  cells, StructuredBuffer<int>  lmeta,
                           float x, float y, float z, float tx, float ty, float tz)
{
    int chain[R3D_MAX_DEPTH];
    int n = 0;
    int id = ta;
    while (id >= 0 && n < R3D_MAX_DEPTH) {
        chain[n++] = id;
        id = (int)apv[id * R3D_AP_STRIDE + 11];
    }
    for (int i = 0, j = n - 1; i < j; i++, j--) { int t = chain[i]; chain[i] = chain[j]; chain[j] = t; }

    float dx = x - tx, dy = y - ty, dz = z - tz;
    float hx[R3D_MAX_DEPTH], hy[R3D_MAX_DEPTH], hz[R3D_MAX_DEPTH];
    float sPrev = 0.0f;
    for (int i = 0; i < n; i++) {
        int apBase = chain[i] * R3D_AP_STRIDE;
        float nd = dx * apv[apBase + 6] + dy * apv[apBase + 7];
        if (abs(nd) < 1e-9f) return 0;
        float s = ((apv[apBase + 0] - tx) * apv[apBase + 6] + (apv[apBase + 1] - ty) * apv[apBase + 7]) / nd;
        if (s <= sPrev || s >= 1.0f) return 0;
        float px = tx + s * dx, py = ty + s * dy, pz = tz + s * dz;
        float along = (px - apv[apBase + 0]) * apv[apBase + 8] + (py - apv[apBase + 1]) * apv[apBase + 9];
        if (along < 0.0f || along > 1.0f || pz < 0.0f || pz > 1.0f) return 0;
        hx[i] = px;
        hy[i] = py;
        hz[i] = pz;
        sPrev = s;
    }
    if (r3dShadowed(cells, lmeta, 0, tx, ty, tz, hx[0], hy[0], hz[0])) return 0;
    for (int i = 0; i < n; i++) {
        int apBase = chain[i] * R3D_AP_STRIDE;
        float fx = x, fy = y, fz = z;
        if (i + 1 < n) { fx = hx[i + 1]; fy = hy[i + 1]; fz = hz[i + 1]; }
        float2 p1 = r3dToLinked(apv, apBase, fx, fy);
        float2 p0 = r3dToLinked(apv, apBase, hx[i], hy[i]);
        int layer = (int)apv[apBase + 10];
        if (r3dShadowed(cells, lmeta, layer, p1.x, p1.y, fz, p0.x, p0.y, hz[i])) return 0;
    }
    return 1;
}

StructuredBuffer<float> tris : register(t0);
StructuredBuffer<int> tileStart : register(t1);
StructuredBuffer<int> tileList : register(t2);
StructuredBuffer<int> wallTex : register(t3);
StructuredBuffer<int> finishTex : register(t4);
StructuredBuffer<int> floorTex : register(t5);
StructuredBuffer<int> ceilTex : register(t6);
StructuredBuffer<int> decalSlots : register(t7);
StructuredBuffer<int> decalAtlas : register(t8);
StructuredBuffer<int> ip : register(t9);
StructuredBuffer<float> dp : register(t10);
StructuredBuffer<float> apv : register(t11);
StructuredBuffer<int> cells : register(t12);
StructuredBuffer<int> lmeta : register(t13);
// Shader parameters: DirectX reads cbuffer b0, Vulkan (dxc -spirv) reads 128 bytes of push constants.
#ifdef __spirv__
struct RcjmsParams { int4 ipv[4]; float4 dpv[3]; int4 rowTile; };
[[vk::push_constant]] RcjmsParams vkParams;
#define ipv vkParams.ipv
#define dpv vkParams.dpv
#define rowTile vkParams.rowTile
#else
cbuffer D3DParams : register(b0) { int4 ipv[4]; float4 dpv[3]; int4 rowTile; };
#endif
RWStructuredBuffer<int> outBuf : register(u0);
[numthreads(8,8,1)] void r3d_render(uint3 id : SV_DispatchThreadID)
{
    int x = id.x, y = id.y + rowTile.x;
    int W = ip[0], H = ip[1], tilesX = ip[2], sky = ip[3], apCount = ip[12];
    if (x >= W || y >= H) return;

    float eyeX = dp[9], eyeY = dp[10], eyeZ = dp[11];
    float focal = dp[13];
    float a = ((float)x + 0.5f - (float)W * 0.5f) / focal;
    float v = ((float)H * 0.5f - ((float)y + 0.5f)) / focal;
    float dxr = dp[0] + a * dp[3] + v * dp[6];
    float dyr = dp[1] + a * dp[4] + v * dp[7];
    float dzr = dp[2] + a * dp[5] + v * dp[8];

    int hyp = dp[17] > 0.5f;
    float curv = dp[18];

    float cT[R3D_MAX_AP];
    int cI[R3D_MAX_AP];
    int nc = 0;
    for (int i = 0; i < apCount; i++) {
        int apBase = i * R3D_AP_STRIDE;
        float dn = dxr * apv[apBase + 6] + dyr * apv[apBase + 7];
        if (dn <= 1e-12f) continue;
        float t = ((apv[apBase + 0] - eyeX) * apv[apBase + 6] + (apv[apBase + 1] - eyeY) * apv[apBase + 7]) / dn;
        if (t <= 0.0f) continue;
        float X = eyeX + t * dxr, Y = eyeY + t * dyr, Z = eyeZ + t * dzr;
        float along = (X - apv[apBase + 0]) * apv[apBase + 8] + (Y - apv[apBase + 1]) * apv[apBase + 9];
        if (along < 0.0f || along > 1.0f || Z < 0.0f || Z > 1.0f) continue;
        int j = nc++;
        while (j > 0 && cT[j - 1] > t) { cT[j] = cT[j - 1]; cI[j] = cI[j - 1]; j--; }
        cT[j] = t;
        cI[j] = i;
    }
    float sT[R3D_STACK];
    int sI[R3D_STACK];
    int sN = 0;
    for (int k = 0; k < nc; k++) {
        int top = sN > 0 ? sI[sN - 1] : -1;
        if ((int)apv[cI[k] * R3D_AP_STRIDE + 11] != top || sN >= R3D_STACK) continue;
        sI[sN] = cI[k];
        sT[sN] = hyp ? r3dWarp(cT[k], curv) : cT[k];
        sN++;
    }

    int tile = (y / R3D_TILE) * tilesX + (x / R3D_TILE);
    float cx = (float)x + 0.5f, cy = (float)y + 0.5f;

    float best = 0.0f, bestS = 0.0f, bestT = 0.0f;
    int bestTri = -1;
    for (int k = tileStart[tile]; k < tileStart[tile + 1]; k++) {
        int tri = tileList[k];
        int o = tri * R3D_STRIDE;
        float w0 = tris[o] * cx + tris[o + 1] * cy + tris[o + 2];
        float w1 = tris[o + 3] * cx + tris[o + 4] * cy + tris[o + 5];
        float w2 = 1.0f - w0 - w1;
        if (w0 < -1e-6f || w1 < -1e-6f || w2 < -1e-6f) continue;
        float invZ = w0 * tris[o + 6] + w1 * tris[o + 7] + w2 * tris[o + 8];
        if (invZ <= best) continue;
        float z = 1.0f / invZ;
        int ta = (int)tris[o + 24];
        int top = -1;
        for (int s = 0; s < sN; s++) {
            if (sT[s] - R3D_APERTURE_EPS >= z) break;
            top = sI[s];
        }
        if (top != ta) continue;
        best = invZ;
        bestTri = tri;
        bestS = (w0 * tris[o + 9] + w1 * tris[o + 10] + w2 * tris[o + 11]) * z;
        bestT = (w0 * tris[o + 12] + w1 * tris[o + 13] + w2 * tris[o + 14]) * z;
    }

    if (bestTri < 0) {
        if (!sky) { outBuf[y * W + x] = R3D_CEIL_BASE; return; }
        outBuf[y * W + x] = skyDirGpu(dxr, dyr, dzr, dp[12]);
        return;
    }

    int o = bestTri * R3D_STRIDE;
    int slot = (int)tris[o + 20];
    int wall = tris[o + 21] != 0.0f;
    float shade = tris[o + 22];
    int tint = (int)tris[o + 23];
    int ta = (int)tris[o + 24];

    int color;
    if (slot == 0) color = r3dSample(wallTex, ip[4], ip[5], bestS, bestT, wall, R3D_WALL_BASE);
    else if (slot == 1) color = r3dSample(finishTex, ip[6], ip[7], bestS, bestT, wall, R3D_FINISH_BASE);
    else if (slot == 2) color = r3dSample(floorTex, ip[8], ip[9], bestS, bestT, wall, R3D_FLOOR_BASE);
    else color = r3dSample(ceilTex, ip[10], ip[11], bestS, bestT, wall, R3D_CEIL_BASE);
    if (tint != 0) color = r3dTint(color, tint, 0.45f);
    color = r3dDecal(color, decalSlots, decalAtlas, ip[14], lmeta, (int)tris[o + 28], (int)tris[o + 26],
                     (int)tris[o + 27], (int)tris[o + 29], bestS, wall ? 1.0f - bestT : bestT);

    float z = 1.0f / best;
    float flat = hyp ? r3dUnwarp(z, curv) : z;
    float Px = eyeX + flat * dxr, Py = eyeY + flat * dyr, Pz = eyeZ + flat * dzr;
    int lit;
    if (ta < 0) lit = r3dShadowed(cells, lmeta, 0, Px, Py, Pz, dp[14], dp[15], dp[16]) == 0;
    else lit = r3dThroughChain(apv, ta, cells, lmeta, Px, Py, Pz, dp[14], dp[15], dp[16]);
    float ddx = Px - dp[14], ddy = Py - dp[15], ddz = Pz - dp[16];
    float dist = sqrt(ddx * ddx + ddy * ddy + ddz * ddz);
    float torch = lit ? clamp(1.0f - dist / R3D_TORCH_RANGE, 0.0f, 1.0f) : 0.0f;
    outBuf[y * W + x] = r3dLight(color, shade, torch, z);
}