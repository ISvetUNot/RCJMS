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
#define MO_R 0.2f
#define MO_MAXCOL 48.0f
#define MO_PRIM_STEPS 6000
#define MO_EDGE_RATIO 0.25f
#define MO_WALL_BASE 0xECD485
#define MO_CEIL_BASE 0x816E1E
#define MO_FLOOR_BASE 0xD3AF63
#define MO_FINISH_BASE 0x33FF66
#define WORLD StructuredBuffer<int>  maps, StructuredBuffer<int>  grid, StructuredBuffer<int>  meta, StructuredBuffer<int>  corners, StructuredBuffer<float>  sdf, StructuredBuffer<int>  portals
#define WCALL maps, grid, meta, corners, sdf, portals
#define TEXARGS StructuredBuffer<int>  wallTex, int ww, int wh, StructuredBuffer<int>  finishTex, int fw, int fh, StructuredBuffer<int>  floorTex, int flw, int flh, StructuredBuffer<int>  ceilTex, int clw, int clh, StructuredBuffer<int> decalSlots, StructuredBuffer<int> decalAtlas
#define TCALL wallTex, ww, wh, finishTex, fw, fh, floorTex, flw, flh, ceilTex, clw, clh, decalSlots, decalAtlas
#define COLF 35

static const float MO_AO_H[4] = {0.08f, 0.20f, 0.36f, 0.60f};

typedef struct {
    float playerX, playerY, camZ, dirX, dirY, cosP, sinP, tanHalf, verticalTan, skyTime;
    int W, H, floors, tinted, aoN, reflDepth, reflSteps, edgeGrid, columnPath, skyOn, atlasCount;
} Par;

typedef struct {
    int hit, isPlane, type, side, layer, curved;
    float distance, x, y, z, dirX, dirY, dirZ, wallU, wallV, nrmX, nrmY;
} TH;

typedef struct { float nrmX, nrmY; int curved; } NR;



typedef struct { float reflectivity, nx, ny, nz, dist; } LO;

static Par makePar(StructuredBuffer<float>  dp, StructuredBuffer<int>  ip) {
    Par p;
    p.playerX = dp[0]; p.playerY = dp[1]; p.camZ = dp[2];
    p.dirX = dp[3]; p.dirY = dp[4]; p.cosP = dp[5]; p.sinP = dp[6];
    p.tanHalf = dp[7]; p.verticalTan = dp[8];
    p.W = ip[0]; p.H = ip[1]; p.floors = ip[2]; p.tinted = ip[3];
    p.aoN = ip[13]; p.reflDepth = ip[14]; p.reflSteps = ip[15]; p.edgeGrid = ip[16]; p.columnPath = ip[17];
    p.skyOn = ip[18]; p.skyTime = dp[9]; p.atlasCount = ip[19];
    return p;
}

static float smoothM(float t) { t = clamp(t, 0.0f, 1.0f); return t * t * (3.0f - 2.0f * t); }

static float glintPowM(float x, int exp) {
    float x2 = x * x, x4 = x2 * x2, x8 = x4 * x4, x16 = x8 * x8;
    if (exp == 16) return x16;
    if (exp == 24) return x16 * x8;
    return x16 * x8 * x4 * x2;
}

static float toneCurveM(float v) { return v <= 0.7f ? v : 0.7f + 0.3f * (1.0f - exp(-(v - 0.7f) / 0.3f)); }

static int toneToByteM(float light) {
    if (!(light > 0)) return 0;
    if (light >= 3.0f) return 255;
    int idx = (int)(light * 2048 / 3.0f);
    return (int)(toneCurveM(idx * 3.0f / 2048) * 255.0f + 0.5f);
}

static float wallOcclusionM(float z, float height) {
    float ao = 1.0f - 0.45f * (1.0f - smoothM(z / 0.22f));
    ao *= 1.0f - 0.25f * (1.0f - smoothM((height - z) / 0.14f));
    return ao;
}

static int mixM(int a, int b, float amount) {
    amount = clamp(amount, 0.0f, 1.0f);
    int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
    int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
    return ((int)(ar * (1 - amount) + br * amount) << 16) | ((int)(ag * (1 - amount) + bg * amount) << 8) | (int)(ab * (1 - amount) + bb * amount);
}

static int tintColorM(int color, int tint, float amount) {
    int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
    int tr = (tint >> 16) & 255, tg = (tint >> 8) & 255, tb = tint & 255;
    r = (int)(r * (1 - amount) + tr * amount);
    g = (int)(g * (1 - amount) + tg * amount);
    b = (int)(b * (1 - amount) + tb * amount);
    return (r << 16) | (g << 8) | b;
}

static int applyBrightnessM(int color, float brightness) {
    int r = (int)min(255.0f, ((color >> 16) & 255) * brightness);
    int g = (int)min(255.0f, ((color >> 8) & 255) * brightness);
    int b = (int)min(255.0f, (color & 255) * brightness);
    return (r << 16) | (g << 8) | b;
}

static int tintStairsM(StructuredBuffer<int>  maps, StructuredBuffer<int>  meta, int color, float wx, float wy, int L) {
    int fx = (int)floor(wx), fy = (int)floor(wy);
    int mw = meta[8 * L + 1], mh = meta[8 * L + 2];
    if (fx < 0 || fy < 0 || fx >= mw || fy >= mh) return color;
    int cell = maps[meta[8 * L] + fy * mw + fx];
    if (cell == 3) return tintColorM(color, 0x3399FF, 0.45f);
    if (cell == 4) return tintColorM(color, 0xFFAA33, 0.45f);
    return color;
}

static int sampleNearestM(StructuredBuffer<int>  tex, int tw, int th, float wx, float wy, int base) {
    if (tw <= 0 || th <= 0) return base;
    float fx = wx - floor(wx), fy = wy - floor(wy);
    int tx = min((int)(fx * tw), tw - 1);
    int ty = min((int)(fy * th), th - 1);
    return tex[ty * tw + tx];
}
static int decalColorM(int color, StructuredBuffer<int> slots, StructuredBuffer<int> atlas, int atlasCount,
                       StructuredBuffer<int> meta, int layer, int cellX, int cellY, int surface, float u, float v) {
    if (atlasCount <= 0) return color;
    int mw = meta[8 * layer + 1], mh = meta[8 * layer + 2];
    if (cellX < 0 || cellY < 0 || cellX >= mw || cellY >= mh || surface < 0 || surface >= 4) return color;
    int slot = slots[(meta[8 * layer] + cellY * mw + cellX) * 4 + surface];
    if (slot < 0 || slot >= atlasCount) return color;
    int x = clamp((int)((u - floor(u)) * 128.0f), 0, 127), y = clamp((int)((v - floor(v)) * 128.0f), 0, 127);
    int overlay = atlas[slot * 16384 + y * 128 + x], alpha = (overlay >> 24) & 255;
    if (alpha == 0) return color;
    int r = ((color >> 16) & 255) + ((((overlay >> 16) & 255) - ((color >> 16) & 255)) * alpha) / 255;
    int g = ((color >> 8) & 255) + ((((overlay >> 8) & 255) - ((color >> 8) & 255)) * alpha) / 255;
    int b = (color & 255) + (((overlay & 255) - (color & 255)) * alpha) / 255;
    return (r << 16) | (g << 8) | b;
}
static int cellT(WORLD, int L, int x, int y) {
    int w = meta[8 * L + 1], h = meta[8 * L + 2];
    if (x < 0 || y < 0 || x >= w || y >= h) return -1;
    return maps[meta[8 * L] + y * w + x];
}

static int cornerM(WORLD, int L, int x, int y) { return corners[meta[8 * L] + y * meta[8 * L + 1] + x]; }
static float gridVal(WORLD, int L, int ch, float x, float y) {
    int cols = meta[8 * L + 4], rows = meta[8 * L + 5], po = meta[8 * L + 3];
    float gx = clamp(x * 8.0f, 0.0f, cols - 1.000001f), gy = clamp(y * 8.0f, 0.0f, rows - 1.000001f);
    int i0 = (int)gx, j0 = (int)gy;
    int i1 = min(i0 + 1, cols - 1), j1 = min(j0 + 1, rows - 1);
    float fx = gx - i0, fy = gy - j0;
    float a = sdf[2 * (po + j0 * cols + i0) + ch], b = sdf[2 * (po + j0 * cols + i1) + ch];
    float c = sdf[2 * (po + j1 * cols + i0) + ch], d = sdf[2 * (po + j1 * cols + i1) + ch];
    return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
}

static float solidDistM(float dw, float df, int hasFinish, float z) {
    float dz = max(0.0f, z - 1.0f);
    float d = sqrt(dw * dw + dz * dz);
    if (hasFinish) {
        float ddz = max(0.0f, z - 0.5f);
        d = min(d, sqrt(df * df + ddz * ddz));
    }
    return d;
}
static float occlusionM(WORLD, int L, int aoN, float px, float py, float pz, float nx, float ny, float nz) {
    float occ = 0.0f, weight = 1.0f;
    int hasFin = meta[8 * L + 6];
    int flat = nx == 0 && ny == 0;
    for (int i = 0; i < aoN; i++) {
        float h = MO_AO_H[i];
        float x = flat ? px : px + nx * h;
        float y = flat ? py : py + ny * h;
        float dw = gridVal(WCALL, L, 0, x, y);
        float df = hasFin ? gridVal(WCALL, L, 1, x, y) : 0.0f;
        float d = solidDistM(dw, df, hasFin, pz + nz * h);
        occ += max(0.0f, h - d) * weight;
        weight *= 0.6f;
    }
    return clamp(1.0f - 1.1f * occ, 0.25f, 1.0f);
}

static float faceCoordM(int side, float px, float py, float dirX, float dirY) {
    float u = side == 0 ? py - floor(py) : px - floor(px);
    if ((side == 0 && dirX < 0) || (side == 1 && dirY > 0)) u = 1.0f - u;
    return clamp(u, 0.0f, 0.999999f);
}

static int inRoundedCornerM(int mask, float lx, float ly) {
    float r = MO_R, hi = 1.0f - r;
    if (!(lx < r || lx > hi) || !(ly < r || ly > hi)) return 0;
    int k = (lx > hi ? 1 : 0) | (ly > hi ? 2 : 0);
    return ((mask >> k) & 1) != 0;
}
static float concaveEntryM(float px, float py, float dx, float dy, int cx, int cy, int mask, out NR outNR) { outNR.nrmX = 0.0f; outNR.nrmY = 0.0f; outNR.curved = 0;
    float r = MO_R, hi = 1.0f - r;
    float lx = px - cx, ly = py - cy;
    float best = 3.402823466e+38f;
    for (int k = 0; k < 4; k++) {
        if (((mask >> k) & 1) == 0) continue;
        int left = (k & 1) == 0, low = (k & 2) == 0;
        float x0 = left ? 0.0f : hi, x1 = left ? r : 1.0f;
        float y0 = low ? 0.0f : hi, y1 = low ? r : 1.0f;
        float tx0 = -3.402823466e+38f, tx1 = 3.402823466e+38f, ty0 = -3.402823466e+38f, ty1 = 3.402823466e+38f;
        if (abs(dx) < 1e-12f) { if (lx < x0 || lx > x1) continue; }
        else { float a = (x0 - lx) / dx, b = (x1 - lx) / dx; tx0 = min(a, b); tx1 = max(a, b); }
        if (abs(dy) < 1e-12f) { if (ly < y0 || ly > y1) continue; }
        else { float a = (y0 - ly) / dy, b = (y1 - ly) / dy; ty0 = min(a, b); ty1 = max(a, b); }
        float t0 = max(max(tx0, ty0), 0.0f), t1 = min(tx1, ty1);
        if (t0 > t1 || t0 >= best) continue;

        float ccx = left ? r : hi, ccy = low ? r : hi;
        float qx = lx - ccx, qy = ly - ccy;
        if (t0 == 0 && qx * qx + qy * qy >= r * r) continue;
        float ex = qx + dx * t0, ey = qy + dy * t0;
        if (ex * ex + ey * ey >= r * r) {
            if (tx0 >= ty0) { outNR.nrmX = dx > 0 ? -1 : 1; outNR.nrmY = 0; }
            else { outNR.nrmX = 0; outNR.nrmY = dy > 0 ? -1 : 1; }
            outNR.curved = 0;
            best = t0;
        } else {
            float b = dx * qx + dy * qy, c = qx * qx + qy * qy - r * r;
            float t2 = -b + sqrt(b * b - c);
            if (t2 <= t1 && t2 < best) {
                outNR.nrmX = -(qx + dx * t2) / r;
                outNR.nrmY = -(qy + dy * t2) / r;
                outNR.curved = 1;
                best = t2;
            }
        }
    }
    return best;
}
static float rectEntryM(float lx, float ly, float dx, float dy, float x0, float x1, float y0, float y1, float best, inout NR outNR) {
    float tx0 = -3.402823466e+38f, tx1 = 3.402823466e+38f, ty0 = -3.402823466e+38f, ty1 = 3.402823466e+38f;
    if (abs(dx) < 1e-12f) { if (lx < x0 || lx > x1) return best; }
    else { float a = (x0 - lx) / dx, b = (x1 - lx) / dx; tx0 = min(a, b); tx1 = max(a, b); }
    if (abs(dy) < 1e-12f) { if (ly < y0 || ly > y1) return best; }
    else { float a = (y0 - ly) / dy, b = (y1 - ly) / dy; ty0 = min(a, b); ty1 = max(a, b); }
    float t0 = max(tx0, ty0), t1 = min(tx1, ty1);
    if (t0 > t1 || t1 < 0 || t0 >= best) return best;
    if (tx0 >= ty0) { outNR.nrmX = dx > 0 ? -1 : 1; outNR.nrmY = 0; }
    else { outNR.nrmX = 0; outNR.nrmY = dy > 0 ? -1 : 1; }
    outNR.curved = 0;
    return max(t0, 0.0f);
}
static float diskEntryM(float lx, float ly, float dx, float dy, float ccx, float ccy, float r, float best, inout NR outNR) {
    float px = lx - ccx, py = ly - ccy;
    float b = dx * px + dy * py;
    float disc = b * b - (px * px + py * py - r * r);
    if (disc < 0) return best;
    float sq = sqrt(disc);
    float t0 = -b - sq, t1 = -b + sq;
    if (t1 < 0 || t0 >= best) return best;
    float t = max(t0, 0.0f);
    outNR.nrmX = (px + dx * t) / r;
    outNR.nrmY = (py + dy * t) / r;
    outNR.curved = 1;
    return t;
}
static float roundedEntryM(float px, float py, float dx, float dy, int cx, int cy, int mask, out NR outNR) { outNR.nrmX = 0.0f; outNR.nrmY = 0.0f; outNR.curved = 0;
    float r = MO_R, hi = 1.0f - r;
    float lx = px - cx, ly = py - cy;
    float best = 3.402823466e+38f;
    best = rectEntryM(lx, ly, dx, dy, 0.0f, 1.0f, r, hi, best, outNR);
    best = rectEntryM(lx, ly, dx, dy, r, hi, 0.0f, 1.0f, best, outNR);
    for (int k = 0; k < 4; k++) {
        int left = (k & 1) == 0, low = (k & 2) == 0;
        if (((mask >> k) & 1) != 0) best = diskEntryM(lx, ly, dx, dy, left ? r : hi, low ? r : hi, r, best, outNR);
        else best = rectEntryM(lx, ly, dx, dy, left ? 0.0f : hi, left ? r : 1.0f, low ? 0.0f : hi, low ? r : 1.0f, best, outNR);
    }
    return best;
}

static void warpPortalM(StructuredBuffer<int> P, int pbase, float hitX, float hitY, float dirX, float dirY, out float outX, out float outY, out float outDX, out float outDY);
static void traceRayM(WORLD, float ox, float oy, float oz, float rx, float ry, float rz, int startL, int floors, int maxSteps, out TH result) {
    result.hit = 0; result.isPlane = 0; result.type = 0; result.side = 0; result.curved = 0;
    result.distance = 0; result.x = 0; result.y = 0; result.z = 0;
    result.dirX = 0; result.dirY = 0; result.dirZ = 0; result.wallU = 0; result.wallV = 0;
    result.nrmX = 0; result.nrmY = 0; result.isPlane = 0;
    int sw = meta[8 * startL + 1], sh = meta[8 * startL + 2];
    float totalDistance = 0.0f;
    int hops = 0, steps = 0;
    float wallT = 3.402823466e+38f;
    int wallType = 0, wallSide = 0, wallCurved = 0;
    float wallNx = 0.0f, wallNy = 0.0f;
    int L = startL;
    NR nr;
    int brk = 0;

    while (!brk) {
        float horizontal = sqrt(rx * rx + ry * ry);
        if (horizontal <= 1e-9f) break;
        float planeHere = rz < -1e-9f ? -oz / rz : (rz > 1e-9f ? (1.0f - oz) / rz : 3.402823466e+38f);
        float dx = rx / horizontal, dy = ry / horizontal;
        int mapX = (int)floor(ox), mapY = (int)floor(oy);
        float deltaX = abs(1.0f / dx), deltaY = abs(1.0f / dy);
        float sideX = (dx < 0 ? ox - mapX : mapX + 1.0f - ox) * deltaX;
        float sideY = (dy < 0 ? oy - mapY : mapY + 1.0f - oy) * deltaY;
        int mw = meta[8 * L + 1];

        if (mapX >= 0 && mapY >= 0 && mapX < sw && mapY < sh && cellT(WCALL, L, mapX, mapY) == 0) {
            int fillet = (cornerM(WCALL, L, mapX, mapY) >> 4) & 15;
            if (fillet != 0) {
                float s = concaveEntryM(ox, oy, dx, dy, mapX, mapY, fillet, nr);
                if (s != 3.402823466e+38f) {
                    float t = s / horizontal;
                    float candidateZ = oz + rz * t;
                    if (t < planeHere && candidateZ >= 0.0f && candidateZ <= 1.0f) {
                        wallT = t; wallType = 1;
                        wallCurved = nr.curved; wallNx = nr.nrmX; wallNy = nr.nrmY;
                        wallSide = abs(wallNx) >= abs(wallNy) ? 0 : 1;
                        brk = 1;
                        break;
                    }
                }
            }
        }

        int restart = 0;
        while (mapX >= 0 && mapY >= 0 && mapX < sw && mapY < sh) {
            float horizontalT;
            int side;
            if (sideX < sideY) { horizontalT = sideX; sideX += deltaX; mapX += dx < 0 ? -1 : 1; side = 0; }
            else { horizontalT = sideY; sideY += deltaY; mapY += dy < 0 ? -1 : 1; side = 1; }
            if (mapX < 0 || mapY < 0 || mapX >= sw || mapY >= sh) break;

            float candidateT = horizontalT / horizontal;
            if (candidateT >= planeHere || ++steps > maxSteps) { brk = 1; break; }

            int type = cellT(WCALL, L, mapX, mapY);
            if (type == 5 && hops < 8) {
                int pidx = grid[meta[8 * L] + mapY * mw + mapX];
                if (pidx >= 0) {
                    int pbase = 9 * pidx;
                    if (rx * portals[pbase + 2] + ry * portals[pbase + 3] > 1e-9f) {
                        float candidateZ = oz + rz * candidateT;
                        if (candidateZ >= 0.0f && candidateZ <= 1.0f) {
                            float hx = ox + rx * candidateT, hy = oy + ry * candidateT;
                            totalDistance += candidateT;
                            float nx, ny, ndx, ndy;
                            warpPortalM(portals, pbase, hx, hy, rx, ry, nx, ny, ndx, ndy);
                            ox = nx; oy = ny; rx = ndx; ry = ndy;
                            int lf = portals[pbase + 8];
                            if (floors > 0 && lf >= 0 && lf < floors) L = 1 + lf;
                            oz = candidateZ;
                            hops++;
                            restart = 1;
                            break;
                        }
                    }
                }
            }
            if (restart) break;

            if (type != 1 && type != 2) {
                int fillet = type == 0 ? (cornerM(WCALL, L, mapX, mapY) >> 4) & 15 : 0;
                if (fillet != 0) {
                    float s = concaveEntryM(ox, oy, dx, dy, mapX, mapY, fillet, nr);
                    if (s != 3.402823466e+38f) {
                        float t = s / horizontal;
                        if (t >= planeHere) { brk = 1; break; }
                        float candidateZ = oz + rz * t;
                        if (candidateZ >= 0.0f && candidateZ <= 1.0f) {
                            wallT = t; wallType = 1;
                            wallCurved = nr.curved; wallNx = nr.nrmX; wallNy = nr.nrmY;
                            wallSide = abs(wallNx) >= abs(wallNy) ? 0 : 1;
                            brk = 1;
                            break;
                        }
                    }
                }
                continue;
            }

            int mask = cornerM(WCALL, L, mapX, mapY) & 15;
            float wallH = type == 2 ? 0.5f : 1.0f;
            if (mask == 0 || !inRoundedCornerM(mask, ox + dx * horizontalT - mapX, oy + dy * horizontalT - mapY)) {
                float candidateZ = oz + rz * candidateT;
                if (candidateZ >= 0.0f && candidateZ <= wallH) {
                    wallT = candidateT; wallType = type; wallSide = side;
                    brk = 1;
                    break;
                }
                continue;
            }
            float s = roundedEntryM(ox, oy, dx, dy, mapX, mapY, mask, nr);
            if (s == 3.402823466e+38f) continue;
            float t = s / horizontal;
            if (t >= planeHere) { brk = 1; break; }
            float candidateZ = oz + rz * t;
            if (candidateZ < 0.0f || candidateZ > wallH) continue;
            wallT = t; wallType = type;
            wallCurved = nr.curved; wallNx = nr.nrmX; wallNy = nr.nrmY;
            wallSide = abs(wallNx) >= abs(wallNy) ? 0 : 1;
            brk = 1;
            break;
        }
        if (brk) break;
        if (restart) continue;
        break;
    }

    result.layer = L;
    result.dirX = rx; result.dirY = ry; result.dirZ = rz;
    float planeT = 3.402823466e+38f;
    int planeType = 0;
    if (rz < -1e-9f) { planeT = -oz / rz; planeType = -1; }
    else if (rz > 1e-9f) { planeT = (1.0f - oz) / rz; planeType = 1; }

    if (wallT < planeT && isfinite(wallT)) {
        float wallHeight = wallType == 2 ? 0.5f : 1.0f;
        result.hit = 1;
        result.distance = totalDistance + wallT;
        result.x = ox + rx * wallT;
        result.y = oy + ry * wallT;
        result.z = clamp(oz + rz * wallT, 0.0f, wallHeight);
        result.type = wallType;
        result.side = wallSide;
        result.dirX = rx; result.dirY = ry; result.dirZ = rz;
        result.curved = wallCurved; result.nrmX = wallNx; result.nrmY = wallNy;
        result.wallU = faceCoordM(wallSide, result.x, result.y, rx, ry);
        result.wallV = clamp(result.z / wallHeight, 0.0f, 0.999999f);
    }
    else if (isfinite(planeT) && planeT > 0) {
        result.hit = 1;
        result.distance = totalDistance + planeT;
        result.x = ox + rx * planeT;
        result.y = oy + ry * planeT;
        result.z = planeType < 0 ? 0 : 1;
        result.type = planeType;
        result.side = 0;
        result.dirX = rx; result.dirY = ry; result.dirZ = rz;
        result.isPlane = 1;
        result.curved = 0; result.nrmX = 0; result.nrmY = 0;
    }
}

static void warpPortalM(StructuredBuffer<int> P, int pbase, float hitX, float hitY, float dirX, float dirY, out float outX, out float outY, out float outDX, out float outDY) {
    float nax = P[pbase + 2], nay = P[pbase + 3], mbx = P[pbase + 6], mby = P[pbase + 7];
    float px = P[pbase + 0], py = P[pbase + 1], lx = P[pbase + 4], ly = P[pbase + 5];
    float u = (hitX - (px + max(nax, 0.0f) + max(nay, 0.0f))) * (-nay) + (hitY - (py + max(nay, 0.0f) + max(-nax, 0.0f))) * nax;
    u = clamp(u, 5e-4f, 1.0f - 5e-4f);
    float cosT = nax * mbx + nay * mby, sinT = nax * mby - nay * mbx;
    float ndx = dirX * cosT - dirY * sinT, ndy = dirX * sinT + dirY * cosT;
    float ex = (lx + max(mbx, 0.0f) + max(mby, 0.0f)) + u * (-mby);
    float ey = (ly + max(mby, 0.0f) + max(-mbx, 0.0f)) + u * mbx;
    float eps = 1e-4f;
    outX = ex + ndx * eps; outY = ey + ndy * eps; outDX = ndx; outDY = ndy;
}
static void cameraTraceM(WORLD, Par p, float fx, float fy, out TH outHit) {
    float sx = (fx / p.W * 2.0f - 1.0f) * p.tanHalf;
    float sy = (1.0f - fy / p.H * 2.0f) * p.verticalTan;
    float rx = p.dirX * p.cosP - p.dirY * sx - p.dirX * p.sinP * sy;
    float ry = p.dirY * p.cosP + p.dirX * sx - p.dirY * p.sinP * sy;
    float rz = p.sinP + p.cosP * sy;
    float inv = 1.0f / sqrt(rx * rx + ry * ry + rz * rz);
    traceRayM(WCALL, p.playerX, p.playerY, p.camZ, rx * inv, ry * inv, rz * inv, 0, p.floors, MO_PRIM_STEPS, outHit);
}

StructuredBuffer<int> maps : register(t0);
StructuredBuffer<int> grid : register(t1);
StructuredBuffer<int> meta : register(t2);
StructuredBuffer<int> corners : register(t3);
StructuredBuffer<float> sdf : register(t4);
StructuredBuffer<int> portals : register(t5);
StructuredBuffer<int> wallTex : register(t6);
StructuredBuffer<int> finishTex : register(t7);
StructuredBuffer<int> floorTex : register(t8);
StructuredBuffer<int> ceilTex : register(t9);
StructuredBuffer<int> decalSlots : register(t10);
StructuredBuffer<int> decalAtlas : register(t11);
StructuredBuffer<float> dp : register(t12);
StructuredBuffer<int> ip : register(t13);
RWStructuredBuffer<int> outBuf : register(u0);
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
static int litM(WORLD, TEXARGS, Par p, TH h, float pathBefore, out LO lo) {
    float lx = -h.dirX, ly = -h.dirY, lz = -h.dirZ + 0.18f;
    float llen = sqrt(lx * lx + ly * ly + lz * lz);
    if (llen > 1e-9f) { lx /= llen; ly /= llen; lz /= llen; }
    int L = h.layer;
    int base;
    float nx, ny, nz, ao, specStrength, reflectivity;
    int shininess;
    int emissive = 0;
    if (h.isPlane) {
        int floorP = h.type == -1;
        base = floorP ? sampleNearestM(floorTex, flw, flh, h.x, h.y, MO_FLOOR_BASE) : sampleNearestM(ceilTex, clw, clh, h.x, h.y, MO_CEIL_BASE);
        base = decalColorM(base, decalSlots, decalAtlas, p.atlasCount, meta, L, (int)floor(h.x), (int)floor(h.y),
                           floorP ? 1 : 2, h.x, h.y);
        if (floorP && p.tinted) base = tintStairsM(maps, meta, base, h.x, h.y, L);
        nx = 0; ny = 0; nz = floorP ? 1 : -1;
        ao = occlusionM(WCALL, L, p.aoN, h.x, h.y, h.z, nx, ny, nz);
        shininess = floorP ? 30 : 16;
        specStrength = floorP ? 0.16f : 0.10f;
        reflectivity = floorP ? 0.12f : 0.06f;
    } else {
        int finish = h.type == 2;
        int tw = finish ? fw : ww, th = finish ? fh : wh;
        if (tw <= 0 || th <= 0) {
            base = finish ? MO_FINISH_BASE : MO_WALL_BASE;
        } else {
            int tx = min((int)(h.wallU * tw), tw - 1);
            int ty = min((int)((1.0f - h.wallV) * th), th - 1);
            base = finish ? finishTex[ty * tw + max(0, tx)] : wallTex[ty * tw + max(0, tx)];
        }
        base = decalColorM(base, decalSlots, decalAtlas, p.atlasCount, meta, L,
                           (int)floor(h.x + h.dirX * 0.001f), (int)floor(h.y + h.dirY * 0.001f),
                           finish ? 3 : 0, h.wallU, 1.0f - h.wallV);
        if (h.curved) { nx = h.nrmX; ny = h.nrmY; }
        else {
            nx = h.side == 0 ? (h.dirX > 0 ? -1 : 1) : 0;
            ny = h.side == 1 ? (h.dirY > 0 ? -1 : 1) : 0;
        }
        nz = 0;
        emissive = finish;
        ao = finish ? 1.0f : wallOcclusionM(h.z, h.type == 2 ? 0.5f : 1.0f) * occlusionM(WCALL, L, p.aoN, h.x, h.y, h.z, nx, ny, nz);
        shininess = 24;
        specStrength = 0.10f;
        reflectivity = finish ? 0.08f : 0.24f;
    }

    float dist = pathBefore + h.distance;
    float att = 1.0f / (1.0f + dist * dist * (1.0f / 9.0f));
    float ndl = max(0.0f, nx * lx + ny * ly + nz * lz);
    float ndf = max(0.0f, nx * 0.46f + ny * 0.36f + nz * 0.85f);
    float flash = 0.95f * att * ndl;

    float glint = 0.0f;
    if (ndl > 0) {
        float hx = lx - h.dirX, hy = ly - h.dirY, hz = lz - h.dirZ;
        float hlen = sqrt(hx * hx + hy * hy + hz * hz);
        if (hlen > 1e-9f) glint = specStrength * att * 0.75f * glintPowM(max(0.0f, (nx * hx + ny * hy + nz * hz) / hlen), shininess);
    }

    float fillMix = 0.6f + 0.4f * ao;
    float lightR = 0.10f * ao + 0.30f * ndf * ao + 1.0f * flash * fillMix + 1.0f * glint;
    float lightG = 0.115f * ao + 0.28f * ndf * ao + 0.88f * flash * fillMix + 0.88f * glint;
    float lightB = 0.17f * ao + 0.25f * ndf * ao + 0.70f * flash * fillMix + 0.70f * glint;
    if (emissive) { lightR = max(lightR, 0.7f); lightG = max(lightG, 0.7f); lightB = max(lightB, 0.7f); }

    int br = (base >> 16) & 255, bg = (base >> 8) & 255, bb = base & 255;
    int lit = (toneToByteM(br / 255.0f * lightR) << 16) | (toneToByteM(bg / 255.0f * lightG) << 8) | toneToByteM(bb / 255.0f * lightB);

    float level = (lightR + lightG + lightB) / 3.0f;
    reflectivity *= 0.75f * clamp(level, 0.15f, 1.0f);
    lo.reflectivity = reflectivity;
    lo.nx = nx; lo.ny = ny; lo.nz = nz; lo.dist = dist;
    return lit;
}
static int shadeM(WORLD, TEXARGS, Par p, TH h, float pathBefore, int depth, int steps) {
    if (p.skyOn && (!h.hit || (h.isPlane && h.type != -1))) return skyDirGpu(h.dirX, h.dirY, h.dirZ, p.skyTime);
    if (!h.hit) return MO_CEIL_BASE;
    LO lo;
    int lit = litM(WCALL, TCALL, p, h, pathBefore, lo);
    if (depth <= 0 || lo.reflectivity < 0.012f) return lit;

    float dot = h.dirX * lo.nx + h.dirY * lo.ny + h.dirZ * lo.nz;
    float rrx = h.dirX - 2.0f * dot * lo.nx, rry = h.dirY - 2.0f * dot * lo.ny, rrz = h.dirZ - 2.0f * dot * lo.nz;
    float rlen = sqrt(rrx * rrx + rry * rry + rrz * rrz);
    if (rlen < 1e-9f) return lit;
    rrx /= rlen; rry /= rlen; rrz /= rlen;

    TH refl;
    traceRayM(WCALL, h.x + lo.nx * 0.004f, h.y + lo.ny * 0.004f, h.z + lo.nz * 0.004f, rrx, rry, rrz, h.layer, p.floors, steps, refl);
    if (!refl.hit) return lit;
    LO lo2;
    int reflected = litM(WCALL, TCALL, p, refl, lo.dist, lo2);
    return mixM(lit, reflected, lo.reflectivity);
}
static int kindOfM(TH h) {
    if (!h.hit) return 0;
    if (h.isPlane) return h.type == -1 ? 1 : 2;
    return h.type == 2 ? 4 : 3;
}

[numthreads(8,8,1)] void mo_render(uint3 id : SV_DispatchThreadID) {
    Par p = makePar(dp, ip); p.columnPath = 0;
    int x = id.x, y = id.y + rowTile.x;
    if (x >= p.W || y >= p.H) return;
    int n = max(1, p.edgeGrid), count = n * n;
    int ww=ip[4],wh=ip[5],fw=ip[6],fh=ip[7],flw=ip[8],flh=ip[9],clw=ip[10],clh=ip[11];
    int r = 0, g = 0, b = 0;
    for (int j = 0; j < n; j++) for (int k = 0; k < n; k++) {
        TH h;
        cameraTraceM(WCALL, p, x + (k + 0.5f) / n, y + (j + 0.5f) / n, h);
        int color = shadeM(WCALL, TCALL, p, h, 0.0f, p.reflDepth, p.reflSteps);
        r += (color >> 16) & 255; g += (color >> 8) & 255; b += color & 255;
    }
    outBuf[y * p.W + x] = ((r / count) << 16) | ((g / count) << 8) | (b / count);
}