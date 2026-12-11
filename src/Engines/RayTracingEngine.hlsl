#define PORTAL_TYPE 5
#define MAX_PRIMARY_STEPS 6000
#define WALL_BASE_RT 0xECD485
#define CEILING_BASE_RT 0x816E1E
#define FLOOR_BASE_RT 0xD3AF63
#define FINISH_BASE_RT 0x33FF66
#define GLOSS 0.75f
#define FLASH_RANGE_SQ_INV (1.0f / (3.0f * 3.0f))
#define TONE_STEPS 2048
#define TONE_MAX 3.0f
#define SDF_SUB_RT 8
#define INF_RT 3.402823466e+38f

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

// Shader parameters: DirectX reads cbuffer b0, Vulkan (dxc -spirv) reads 128 bytes of push constants.
#ifdef __spirv__
struct RcjmsParams { int4 ipv[4]; float4 dpv[3]; int4 rowTile; };
[[vk::push_constant]] RcjmsParams vkParams;
#define ipv vkParams.ipv
#define dpv vkParams.dpv
#define rowTile vkParams.rowTile
#else
cbuffer RtParams : register(b0) { int4 ipv[4]; float4 dpv[3]; int4 rowTile; };
#endif
#define IP(i) ipv[(i) >> 2][(i) & 3]
#define DP(i) dpv[(i) >> 2][(i) & 3]

StructuredBuffer<int> maps : register(t0);
StructuredBuffer<int> grid : register(t1);
StructuredBuffer<int> meta : register(t2);
StructuredBuffer<int> portals : register(t3);
StructuredBuffer<int> wallTex : register(t4);
StructuredBuffer<int> finishTex : register(t5);
StructuredBuffer<int> floorTex : register(t6);
StructuredBuffer<int> ceilTex : register(t7);
StructuredBuffer<int> decalSlots : register(t8);
StructuredBuffer<int> decalAtlas : register(t9);
StructuredBuffer<float> sdfW : register(t10);
StructuredBuffer<float> sdfF : register(t11);
StructuredBuffer<int> sm : register(t12);
StructuredBuffer<float> lut : register(t13);
RWStructuredBuffer<int> outBuf : register(u0);

struct Hit
{
    int hit, isPlane, kind, side, layer, cellX, cellY;
    float distance, wallU, wallV, x, y, z, dirX, dirY, dirZ;
};

struct Shade
{
    int lit;
    float refl, dist, nx, ny, nz;
};

float wallHeightFor(int kind)
{
    return kind == 2 ? 0.5f : 1.0f;
}

int cellAt(int layer, int x, int y)
{
    return maps[meta[3 * layer] + y * meta[3 * layer + 1] + x];
}

void warpPoint(int pb, float hitX, float hitY, float dirX, float dirY,
               out float outX, out float outY, out float outDX, out float outDY)
{
    float nax = portals[pb + 2], nay = portals[pb + 3], mbx = portals[pb + 6], mby = portals[pb + 7];
    float px = portals[pb + 0], py = portals[pb + 1], lx = portals[pb + 4], ly = portals[pb + 5];
    float u = (hitX - (px + max(nax, 0.0f) + max(nay, 0.0f))) * (-nay) + (hitY - (py + max(nay, 0.0f) + max(-nax, 0.0f))) * nax;
    u = clamp(u, 5e-4f, 1.0f - 5e-4f);
    float cosT = nax * mbx + nay * mby, sinT = nax * mby - nay * mbx;
    float ndx = dirX * cosT - dirY * sinT, ndy = dirX * sinT + dirY * cosT;
    float ex = (lx + max(mbx, 0.0f) + max(mby, 0.0f)) + u * (-mby);
    float ey = (ly + max(mby, 0.0f) + max(-mbx, 0.0f)) + u * mbx;
    float eps = 1e-4f;
    outX = ex + ndx * eps;
    outY = ey + ndy * eps;
    outDX = ndx;
    outDY = ndy;
}

Hit traceRay(float ox, float oy, float oz, float rx, float ry, float rz, int startLayer, int floors, int maxSteps)
{
    Hit r;
    r.hit = 0; r.isPlane = 0; r.kind = 0; r.side = 0; r.layer = startLayer;
    r.distance = 0; r.wallU = 0; r.wallV = 0; r.x = 0; r.y = 0; r.z = 0; r.cellX = 0; r.cellY = 0;
    r.dirX = 0; r.dirY = 0; r.dirZ = 0;

    float totalDistance = 0;
    int hops = 0, steps = 0;
    float wallT = INF_RT;
    int wallKind = 0, wallSide = 0, wallCellX = 0, wallCellY = 0;
    int rayLayer = startLayer;
    int finished = 0;

    [loop]
    for (int segment = 0; segment < 9; segment++)
    {
        float horizontal = sqrt(rx * rx + ry * ry);
        if (horizontal <= 1e-9f) break;
        float planeHere = rz < -1e-9f ? -oz / rz : (rz > 1e-9f ? (1.0f - oz) / rz : INF_RT);

        float dx = rx / horizontal, dy = ry / horizontal;
        int mapX = (int)floor(ox), mapY = (int)floor(oy);
        float deltaX = abs(1.0f / dx), deltaY = abs(1.0f / dy);
        float sideX = (dx < 0 ? ox - mapX : mapX + 1.0f - ox) * deltaX;
        float sideY = (dy < 0 ? oy - mapY : mapY + 1.0f - oy) * deltaY;
        int mw = meta[3 * rayLayer + 1], mh = meta[3 * rayLayer + 2];

        int leftSegment = 0;
        [loop]
        while (mapX >= 0 && mapY >= 0 && mapX < mw && mapY < mh && steps <= maxSteps)
        {
            float horizontalT;
            int side;
            if (sideX < sideY) { horizontalT = sideX; sideX += deltaX; mapX += dx < 0 ? -1 : 1; side = 0; }
            else { horizontalT = sideY; sideY += deltaY; mapY += dy < 0 ? -1 : 1; side = 1; }
            if (mapX < 0 || mapY < 0 || mapX >= mw || mapY >= mh) break;

            float candidateT = horizontalT / horizontal;
            if (candidateT >= planeHere || ++steps > maxSteps) { finished = 1; break; }

            int kind = cellAt(rayLayer, mapX, mapY);
            if (kind == PORTAL_TYPE && hops < 8)
            {
                int pidx = grid[meta[3 * rayLayer] + mapY * mw + mapX];
                if (pidx >= 0)
                {
                    int pb = 9 * pidx;
                    if (rx * portals[pb + 2] + ry * portals[pb + 3] > 1e-9f)
                    {
                        float portalZ = oz + rz * candidateT;
                        if (portalZ >= 0.0f && portalZ <= 1.0f)
                        {
                            float hx = ox + rx * candidateT, hy = oy + ry * candidateT;
                            totalDistance += candidateT;
                            float nx, ny, ndx, ndy;
                            warpPoint(pb, hx, hy, rx, ry, nx, ny, ndx, ndy);
                            ox = nx; oy = ny; rx = ndx; ry = ndy;
                            int lf = portals[pb + 8];
                            if (floors > 0 && lf >= 0 && lf < floors) rayLayer = 1 + lf;
                            oz = portalZ;
                            hops++;
                            leftSegment = 1;
                            break;
                        }
                    }
                }
            }
            if (leftSegment) break;

            if (kind != 1 && kind != 2) continue;

            float wallZ = oz + rz * candidateT;
            if (wallZ >= 0.0f && wallZ <= wallHeightFor(kind))
            {
                wallT = candidateT; wallKind = kind; wallSide = side; wallCellX = mapX; wallCellY = mapY;
                finished = 1;
                break;
            }
        }
        if (finished) break;
        if (leftSegment) continue;
        break;
    }

    r.layer = rayLayer;
    r.dirX = rx; r.dirY = ry; r.dirZ = rz;
    float planeT = INF_RT;
    int planeKind = 0;
    if (rz < -1e-9f) { planeT = -oz / rz; planeKind = -1; }
    else if (rz > 1e-9f) { planeT = (1.0f - oz) / rz; planeKind = 1; }

    if (wallT < planeT && wallT < INF_RT)
    {
        float wallH = wallHeightFor(wallKind);
        float hx = ox + rx * wallT, hy = oy + ry * wallT;
        float z = clamp(oz + rz * wallT, 0.0f, wallH);
        r.hit = 1;
        r.distance = totalDistance + wallT;
        r.x = hx; r.y = hy; r.z = z;
        r.dirX = rx; r.dirY = ry; r.dirZ = rz;
        r.kind = wallKind;
        r.side = wallSide;
        r.cellX = wallCellX; r.cellY = wallCellY;
        float wallU = wallSide == 0 ? hy : hx;
        wallU -= floor(wallU);
        if ((wallSide == 0 && rx < 0) || (wallSide == 1 && ry > 0)) wallU = 1.0f - wallU;
        r.wallU = clamp(wallU, 0.0f, 0.999999f);
        r.wallV = clamp(z / wallH, 0.0f, 0.999999f);
    }
    else if (planeT < INF_RT && planeT > 0)
    {
        r.hit = 1;
        r.isPlane = 1;
        r.distance = totalDistance + planeT;
        r.x = ox + rx * planeT;
        r.y = oy + ry * planeT;
        r.z = planeKind < 0 ? 0.0f : 1.0f;
        r.dirX = rx; r.dirY = ry; r.dirZ = rz;
        r.kind = planeKind;
        r.side = 0;
        r.cellX = (int)floor(r.x); r.cellY = (int)floor(r.y);
    }
    return r;
}

int tintColorGpu(int color, int tint, float amount)
{
    int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
    int tr = (tint >> 16) & 255, tg = (tint >> 8) & 255, tb = tint & 255;
    r = (int)(r * (1 - amount) + tr * amount);
    g = (int)(g * (1 - amount) + tg * amount);
    b = (int)(b * (1 - amount) + tb * amount);
    return (r << 16) | (g << 8) | b;
}

int tintStairsGpu(int color, float wx, float wy, int layer)
{
    int fx = (int)floor(wx), fy = (int)floor(wy);
    if (fx < 0 || fy < 0 || fy >= meta[3 * layer + 2] || fx >= meta[3 * layer + 1]) return color;
    int cell = cellAt(layer, fx, fy);
    if (cell == 3) return tintColorGpu(color, 0x3399FF, 0.45f);
    if (cell == 4) return tintColorGpu(color, 0xFFAA33, 0.45f);
    return color;
}

int decalColorRT(int color, int layer, int cellX, int cellY, int surface, float u, float v)
{
    if (IP(15) <= 0) return color;
    int mw = meta[3 * layer + 1], mh = meta[3 * layer + 2];
    if (cellX < 0 || cellY < 0 || cellX >= mw || cellY >= mh || surface < 0 || surface >= 4) return color;
    int slot = decalSlots[(meta[3 * layer] + cellY * mw + cellX) * 4 + surface];
    int atlasCount = IP(15);
    if (slot < 0 || slot >= atlasCount) return color;
    int x = clamp((int)((u - floor(u)) * 128.0f), 0, 127), y = clamp((int)((v - floor(v)) * 128.0f), 0, 127);
    int overlay = decalAtlas[slot * 16384 + y * 128 + x], alpha = (overlay >> 24) & 255;
    if (alpha == 0) return color;
    int r = ((color >> 16) & 255) + ((((overlay >> 16) & 255) - ((color >> 16) & 255)) * alpha) / 255;
    int g = ((color >> 8) & 255) + ((((overlay >> 8) & 255) - ((color >> 8) & 255)) * alpha) / 255;
    int b = (color & 255) + (((overlay & 255) - (color & 255)) * alpha) / 255;
    return (r << 16) | (g << 8) | b;
}

int skyLerpGpu(int a, int b, float t)
{
    int r = (int)(((a >> 16) & 255) * (1.0f - t) + ((b >> 16) & 255) * t);
    int g = (int)(((a >> 8) & 255) * (1.0f - t) + ((b >> 8) & 255) * t);
    int bl = (int)((a & 255) * (1.0f - t) + (b & 255) * t);
    return (r << 16) | (g << 8) | bl;
}

int skyAddGpu(int base, int add, float amount)
{
    int r = min(255, (int)(((base >> 16) & 255) + ((add >> 16) & 255) * amount));
    int g = min(255, (int)(((base >> 8) & 255) + ((add >> 8) & 255) * amount));
    int b = min(255, (int)((base & 255) + (add & 255) * amount));
    return (r << 16) | (g << 8) | b;
}

float skyHashGpu(int i, int j, int salt)
{
    uint h = (uint)i * 374761393u + (uint)j * 668265263u + (uint)salt * 1442695041u;
    h = (h ^ (h >> 13)) * 1274126177u;
    h = h ^ (h >> 16);
    return (float)(h & 0xFFFFFFu) / 16777216.0f;
}

int skyColorGpu(float az, float el, float time)
{
    float t = clamp(el / 1.1f, 0.0f, 1.0f);
    t = t * t * (3.0f - 2.0f * t);
    int color = skyLerpGpu(SKY_HORIZON_RGB, SKY_ZENITH_RGB, t);

    float gx = az / SKY_STAR_CELL, gy = el / SKY_STAR_CELL;
    int cx = (int)floor(gx), cy = (int)floor(gy);
    float starLight = 0.0f;
    int starColor = 0;
    int nx = (gx - cx < 0.5f) ? -1 : 1, ny = (gy - cy < 0.5f) ? -1 : 1;
    for (int k = 0; k < 4; k++)
    {
        int ox = (k & 1) == 0 ? 0 : nx;
        int oy = (k & 2) == 0 ? 0 : ny;
        int i = cx + ox, j = cy + oy;
        if (skyHashGpu(i, j, 1) >= SKY_STAR_DENSITY) continue;
        float sx = i + skyHashGpu(i, j, 2), sy = j + skyHashGpu(i, j, 3);
        float size = 0.25f + 0.5f * skyHashGpu(i, j, 4);
        float d = sqrt((gx - sx) * (gx - sx) + (gy - sy) * (gy - sy)) / size;
        if (d >= 1.0f) continue;
        float falloff = (1.0f - d) * (1.0f - d);
        float twinkle = 0.6f + 0.4f * sin(time * (1.2f + 2.5f * skyHashGpu(i, j, 5)) + 6.283f * skyHashGpu(i, j, 6));
        float light = falloff * twinkle;
        if (light > starLight)
        {
            starLight = light;
            starColor = skyHashGpu(i, j, 7) < 0.5f ? SKY_STAR_WARM : SKY_STAR_COOL;
        }
    }
    if (starLight > 0.0f) color = skyAddGpu(color, starColor, min(1.0f, starLight));

    float moonRelAz = az - SKY_MOON_AZ;
    moonRelAz -= 6.2831853f * floor(moonRelAz / 6.2831853f + 0.5f);
    float dAz = moonRelAz * cos(SKY_MOON_EL);
    float dEl = el - SKY_MOON_EL;
    float dMoon2 = dAz * dAz + dEl * dEl;
    if (dMoon2 < SKY_MOON_RADIUS * SKY_MOON_RADIUS * 9.0f)
    {
        float dMoon = sqrt(dMoon2);
        float glow = exp(-pow(dMoon / (SKY_MOON_RADIUS * 1.8f), 2.0f)) * 0.18f;
        color = skyAddGpu(color, SKY_MOON_RGB, glow);
        if (dMoon < SKY_MOON_RADIUS)
        {
            float edge = clamp((SKY_MOON_RADIUS - dMoon) / (SKY_MOON_RADIUS * 0.12f), 0.0f, 1.0f);
            color = skyLerpGpu(color, SKY_MOON_RGB, edge);
        }
    }
    return color;
}

int skyDirGpu(float dx, float dy, float dz, float time)
{
    return skyColorGpu(atan2(dy, dx), atan2(dz, sqrt(dx * dx + dy * dy)), time);
}

int sampleWallTextureRT(int tw, int th, Hit h)
{
    int count = max((int)DP(10), 0);
    if (tw <= 0 || th <= 0 || count <= 0 || tw > 2147483647 / th) return WALL_BASE_RT;
    if (!isfinite(h.wallU) || !isfinite(h.wallV)) return WALL_BASE_RT;
    float u = clamp(h.wallU, 0.0f, 0.999999f);
    float v = clamp(h.wallV, 0.0f, 0.999999f);
    int tx = clamp((int)(u * tw), 0, tw - 1);
    int ty = clamp((int)((1.0f - v) * th), 0, th - 1);
    if (ty > (2147483647 - tx) / tw) return WALL_BASE_RT;
    int idx = ty * tw + tx;
    if (idx < 0 || idx >= count) return WALL_BASE_RT;
    return wallTex[idx];
}

int sampleFinishTextureRT(int tw, int th, Hit h)
{
    int count = max((int)DP(11), 0);
    if (tw <= 0 || th <= 0 || count <= 0 || tw > 2147483647 / th) return FINISH_BASE_RT;
    if (!isfinite(h.wallU) || !isfinite(h.wallV)) return FINISH_BASE_RT;
    float u = clamp(h.wallU, 0.0f, 0.999999f);
    float v = clamp(h.wallV, 0.0f, 0.999999f);
    int tx = clamp((int)(u * tw), 0, tw - 1);
    int ty = clamp((int)((1.0f - v) * th), 0, th - 1);
    if (ty > (2147483647 - tx) / tw) return FINISH_BASE_RT;
    int idx = ty * tw + tx;
    if (idx < 0 || idx >= count) return FINISH_BASE_RT;
    return finishTex[idx];
}

int sampleFloorTextureRT(float wx, float wy)
{
    int tw = IP(10), th = IP(11);
    if (tw <= 0 || th <= 0 || tw > 2147483647 / th) return FLOOR_BASE_RT;
    if (!isfinite(wx) || !isfinite(wy)) return FLOOR_BASE_RT;
    float fx = wx - floor(wx), fy = wy - floor(wy);
    if (!isfinite(fx) || !isfinite(fy)) return FLOOR_BASE_RT;
    int tx = clamp((int)(fx * tw), 0, tw - 1);
    int ty = clamp((int)(fy * th), 0, th - 1);
    if (ty > (2147483647 - tx) / tw) return FLOOR_BASE_RT;
    int idx = ty * tw + tx;
    return floorTex[idx];
}

int sampleCeilingTextureRT(float wx, float wy)
{
    int tw = IP(12), th = IP(13);
    if (tw <= 0 || th <= 0 || tw > 2147483647 / th) return CEILING_BASE_RT;
    if (!isfinite(wx) || !isfinite(wy)) return CEILING_BASE_RT;
    float fx = wx - floor(wx), fy = wy - floor(wy);
    if (!isfinite(fx) || !isfinite(fy)) return CEILING_BASE_RT;
    int tx = clamp((int)(fx * tw), 0, tw - 1);
    int ty = clamp((int)(fy * th), 0, th - 1);
    if (ty > (2147483647 - tx) / tw) return CEILING_BASE_RT;
    int idx = ty * tw + tx;
    return ceilTex[idx];
}

int mixColorRT(int a, int b, float amount)
{
    amount = clamp(amount, 0.0f, 1.0f);
    int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
    int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
    return ((int)(ar * (1 - amount) + br * amount) << 16) | ((int)(ag * (1 - amount) + bg * amount) << 8) | (int)(ab * (1 - amount) + bb * amount);
}

float smoothT(float t)
{
    t = clamp(t, 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

float glintPowT(float x, int e)
{
    float x2 = x * x, x4 = x2 * x2, x8 = x4 * x4, x16 = x8 * x8;
    if (e == 16) return x16;
    if (e == 24) return x16 * x8;
    return x16 * x8 * x4 * x2;
}

int toneToByte(float light)
{
    if (!(light > 0)) return 0;
    if (light >= TONE_MAX) return 255;
    int index = clamp((int)(light * TONE_STEPS / TONE_MAX), 0, TONE_STEPS - 1);
    return (int)(lut[index] * 255.0f + 0.5f);
}

float wallOcclusionRT(float z, float height)
{
    float ao = 1.0f - 0.45f * (1.0f - smoothT(z / 0.22f));
    ao *= 1.0f - 0.25f * (1.0f - smoothT((height - z) / 0.14f));
    return ao;
}

float sdfFetch(int useFinish, int idx)
{
    return useFinish != 0 ? sdfF[idx] : sdfW[idx];
}

float sdfSampleRT(int useFinish, int off, int cols, int rows, float x, float y)
{
    float gx = clamp(x * SDF_SUB_RT, 0.0f, cols - 1.000001f);
    float gy = clamp(y * SDF_SUB_RT, 0.0f, rows - 1.000001f);
    int i0 = (int)gx, j0 = (int)gy;
    int i1 = min(i0 + 1, cols - 1), j1 = min(j0 + 1, rows - 1);
    float fx = gx - i0, fy = gy - j0;
    float a = sdfFetch(useFinish, off + j0 * cols + i0);
    float b = sdfFetch(useFinish, off + j0 * cols + i1);
    float c = sdfFetch(useFinish, off + j1 * cols + i0);
    float d = sdfFetch(useFinish, off + j1 * cols + i1);
    return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
}

float planeOcclusionRT(int layer, float x, float y)
{
    int off = sm[4 * layer], cols = sm[4 * layer + 1], rows = sm[4 * layer + 2], hasFinish = sm[4 * layer + 3];
    float d = sdfSampleRT(0, off, cols, rows, x, y);
    if (hasFinish != 0) d = min(d, sdfSampleRT(1, off, cols, rows, x, y));
    const float nearReach = 0.30f, nearStrength = 0.6f;
    const float farReach = 0.90f, farStrength = 0.2f;
    float ao = 1.0f - nearStrength * (1.0f - smoothT(d / nearReach));
    ao *= 1.0f - farStrength * (1.0f - smoothT(d / farReach));
    return ao;
}

Shade shadeOneRT(Hit h, float lx, float ly, float lz, float pathBefore, int tinted, int sky, float skyTime)
{
    Shade s;
    float llen = sqrt(lx * lx + ly * ly + lz * lz);
    if (llen > 1e-9f) { lx /= llen; ly /= llen; lz /= llen; }

    int baseCol;
    float nx, ny, nz, ao, specStrength, reflectivity;
    int shininess;
    int emissive = 0;
    if (h.isPlane != 0)
    {
        int isFloor = h.kind == -1 ? 1 : 0;
        if (isFloor == 0 && sky != 0)
        {
            s.lit = skyDirGpu(h.dirX, h.dirY, h.dirZ, skyTime);
            s.refl = 0; s.dist = 0; s.nx = 0; s.ny = 0; s.nz = 1;
            return s;
        }
        if (isFloor != 0)
            baseCol = (IP(10) <= 0 || IP(11) <= 0) ? FLOOR_BASE_RT : sampleFloorTextureRT(h.x, h.y);
        else
            baseCol = (IP(12) <= 0 || IP(13) <= 0) ? CEILING_BASE_RT : sampleCeilingTextureRT(h.x, h.y);
        baseCol = decalColorRT(baseCol, h.layer, (int)floor(h.x), (int)floor(h.y), isFloor != 0 ? 1 : 2, h.x, h.y);
        if (isFloor != 0 && tinted != 0) baseCol = tintStairsGpu(baseCol, h.x, h.y, h.layer);
        nx = 0; ny = 0; nz = isFloor != 0 ? 1 : -1;
        ao = planeOcclusionRT(h.layer, h.x, h.y);
        shininess = isFloor != 0 ? 30 : 16;
        specStrength = isFloor != 0 ? 0.16f : 0.10f;
        reflectivity = isFloor != 0 ? 0.12f : 0.06f;
    }
    else
    {
        int finish = h.kind == 2 ? 1 : 0;
        if (finish != 0)
            baseCol = (IP(8) <= 0 || IP(9) <= 0 || DP(11) <= 0.0f) ? FINISH_BASE_RT : sampleFinishTextureRT(IP(8), IP(9), h);
        else
            baseCol = (IP(6) <= 0 || IP(7) <= 0 || DP(10) <= 0.0f) ? WALL_BASE_RT : sampleWallTextureRT(IP(6), IP(7), h);
        baseCol = decalColorRT(baseCol, h.layer, h.cellX, h.cellY, finish != 0 ? 3 : 0, h.wallU, 1.0f - h.wallV);
        nx = h.side == 0 ? (h.dirX > 0 ? -1 : 1) : 0;
        ny = h.side == 1 ? (h.dirY > 0 ? -1 : 1) : 0;
        nz = 0;
        emissive = finish;
        ao = finish != 0 ? 1.0f : wallOcclusionRT(h.z, h.kind == 2 ? 0.5f : 1.0f);
        shininess = 24;
        specStrength = 0.10f;
        reflectivity = finish != 0 ? 0.08f : 0.24f;
    }

    float dist = pathBefore + h.distance;
    float att = 1.0f / (1.0f + dist * dist * FLASH_RANGE_SQ_INV);
    float ndl = max(0.0f, nx * lx + ny * ly + nz * lz);
    float ndf = max(0.0f, nx * 0.46f + ny * 0.36f + nz * 0.85f);
    float flash = 0.95f * att * ndl;

    float glint = 0;
    if (ndl > 0)
    {
        float hx = lx - h.dirX, hy = ly - h.dirY, hz = lz - h.dirZ;
        float hlen = sqrt(hx * hx + hy * hy + hz * hz);
        if (hlen > 1e-9f) glint = specStrength * att * GLOSS * glintPowT(max(0.0f, (nx * hx + ny * hy + nz * hz) / hlen), shininess);
    }

    float fillMix = 0.6f + 0.4f * ao;
    float lightR = 0.10f * ao + 0.30f * ndf * ao + 1.0f * flash * fillMix + 1.0f * glint;
    float lightG = 0.115f * ao + 0.28f * ndf * ao + 0.88f * flash * fillMix + 0.88f * glint;
    float lightB = 0.17f * ao + 0.25f * ndf * ao + 0.70f * flash * fillMix + 0.70f * glint;
    if (emissive != 0)
    {
        lightR = max(lightR, 0.7f);
        lightG = max(lightG, 0.7f);
        lightB = max(lightB, 0.7f);
    }

    int br = (baseCol >> 16) & 255, bg = (baseCol >> 8) & 255, bb = baseCol & 255;
    s.lit = (toneToByte(br / 255.0f * lightR) << 16) | (toneToByte(bg / 255.0f * lightG) << 8) | toneToByte(bb / 255.0f * lightB);

    float level = (lightR + lightG + lightB) / 3.0f;
    reflectivity *= GLOSS * clamp(level, 0.15f, 1.0f);

    s.refl = reflectivity;
    s.dist = dist;
    s.nx = nx; s.ny = ny; s.nz = nz;
    return s;
}

[numthreads(8, 8, 1)]
void rt_render(uint3 id : SV_DispatchThreadID)
{
    int x = (int)id.x, y = (int)id.y + rowTile.x;
    int W = IP(0), H = IP(1), steps = IP(2), depthMax = IP(3), floors = IP(4), tinted = IP(5);
    if (x >= W || y >= H) return;

    float px = DP(0), py = DP(1), pz = DP(2);
    int sky = IP(14);
    float skyTime = DP(9);
    float dirX = DP(3), dirY = DP(4), cp = DP(5), sp = DP(6), tanHalfFov = DP(7), verticalTan = DP(8);

    float sx = ((x + 0.5f) / W * 2.0f - 1.0f) * tanHalfFov;
    float sy = (1.0f - (y + 0.5f) / H * 2.0f) * verticalTan;
    float rx = dirX * cp + (-dirY) * sx + (-dirX * sp) * sy;
    float ry = dirY * cp + dirX * sx + (-dirY * sp) * sy;
    float rz = sp + cp * sy;
    float inv = 1.0f / sqrt(rx * rx + ry * ry + rz * rz);
    rx *= inv; ry *= inv; rz *= inv;

    Hit cur = traceRay(px, py, pz, rx, ry, rz, 0, floors, MAX_PRIMARY_STEPS);
    if (cur.hit == 0)
    {
        outBuf[y * W + x] = sky != 0 ? skyDirGpu(cur.dirX, cur.dirY, cur.dirZ, skyTime) : CEILING_BASE_RT;
        return;
    }

    int lits[3];
    float refls[3];
    int count = 0;
    int result = 0;
    float lx = -cur.dirX, ly = -cur.dirY, lz = -cur.dirZ + 0.18f;
    float pathBefore = 0;
    int depthLeft = min(max(depthMax, 0), 2);
    [loop]
    for (int k = 0; k < 3; k++)
    {
        Shade shade = shadeOneRT(cur, lx, ly, lz, pathBefore, tinted, sky, skyTime);
        lits[k] = shade.lit;
        refls[k] = shade.refl;
        count = k + 1;
        if (depthLeft <= 0 || shade.refl < 0.012f) { result = shade.lit; break; }

        float dn = cur.dirX * shade.nx + cur.dirY * shade.ny + cur.dirZ * shade.nz;
        float rrx = cur.dirX - 2.0f * dn * shade.nx;
        float rry = cur.dirY - 2.0f * dn * shade.ny;
        float rrz = cur.dirZ - 2.0f * dn * shade.nz;
        float rlen = sqrt(rrx * rrx + rry * rry + rrz * rrz);
        if (rlen < 1e-9f) { result = shade.lit; break; }
        rrx /= rlen; rry /= rlen; rrz /= rlen;

        Hit child = traceRay(cur.x + shade.nx * 0.004f, cur.y + shade.ny * 0.004f, cur.z + shade.nz * 0.004f,
                             rrx, rry, rrz, cur.layer, floors, steps);
        if (child.hit == 0)
        {
            result = sky != 0 ? mixColorRT(shade.lit, skyDirGpu(child.dirX, child.dirY, child.dirZ, skyTime), shade.refl) : shade.lit;
            break;
        }

        cur = child;
        lx = -rrx; ly = -rry; lz = -rrz + 0.18f;
        pathBefore = shade.dist;
        depthLeft--;
    }
    for (int k2 = count - 2; k2 >= 0; k2--) result = mixColorRT(lits[k2], result, refls[k2]);
    outBuf[y * W + x] = result;
}