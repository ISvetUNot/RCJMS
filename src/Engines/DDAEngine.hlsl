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
static int skyDirGpu(float dx, float dy, float dz, float time) { return skyColorGpu(atan2(dy, dx), atan2(dz, sqrt(dx * dx + dy * dy)), time); }

    #define PORTAL_TYPE 5
    #define MAX_PRIMARY_STEPS 6000
    #define WALL_BASE 0xECD485
    #define CEILING_BASE 0x816E1E
    #define FLOOR_BASE 0xD3AF63
    #define FINISH_BASE 0x33FF66

    typedef struct {
        int hit, isPlane, type, side, layer;
        float distance, wallU, wallV, x, y, z, dirX, dirY, dirZ;
    } Hit;

    static float wallHeightFor(int type) { return type == 2 ? 0.5f : 1.0f; }
    static int cellAt(StructuredBuffer<int>  maps, StructuredBuffer<int>  meta, int layer, int x, int y) { return maps[meta[3 * layer] + y * meta[3 * layer + 1] + x]; }

    static void warpPoint(StructuredBuffer<int> P, int pbase, float hitX, float hitY, float dirX, float dirY, out float outX, out float outY, out float outDX, out float outDY) {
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

    static Hit traceRay(float ox, float oy, float oz, float rx, float ry, float rz, int startLayer, int floors,
                        StructuredBuffer<int>  maps, StructuredBuffer<int>  meta, StructuredBuffer<int>  grid, StructuredBuffer<int>  portals, int maxSteps) {
        Hit r;
        r.hit = 0; r.isPlane = 0; r.type = 0; r.side = 0; r.layer = startLayer;
        r.distance = 0; r.wallU = 0; r.wallV = 0; r.x = 0; r.y = 0;

        float totalDistance = 0;
        int hops = 0, steps = 0;
        float wallT = 3.402823466e+38f;
        int wallType = 0, wallSide = 0;
        int rayLayer = startLayer;
        int finished = 0;

        while (1) {
            float horizontal = sqrt(rx * rx + ry * ry);
            if (horizontal <= 1e-9f) break;
            float planeHere = rz < -1e-9f ? -oz / rz : (rz > 1e-9f ? (1.0f - oz) / rz : 3.402823466e+38f);

            float dx = rx / horizontal, dy = ry / horizontal;
            int mapX = (int)floor(ox), mapY = (int)floor(oy);
            float deltaX = abs(1.0f / dx), deltaY = abs(1.0f / dy);
            float sideX = (dx < 0 ? ox - mapX : mapX + 1.0f - ox) * deltaX;
            float sideY = (dy < 0 ? oy - mapY : mapY + 1.0f - oy) * deltaY;
            int mw = meta[3 * rayLayer + 1], mh = meta[3 * rayLayer + 2];

            int leftSegment = 0;
            while (mapX >= 0 && mapY >= 0 && mapX < mw && mapY < mh) {
                float horizontalT;
                int side;
                if (sideX < sideY) { horizontalT = sideX; sideX += deltaX; mapX += dx < 0 ? -1 : 1; side = 0; }
                else { horizontalT = sideY; sideY += deltaY; mapY += dy < 0 ? -1 : 1; side = 1; }
                if (mapX < 0 || mapY < 0 || mapX >= mw || mapY >= mh) break;

                float candidateT = horizontalT / horizontal;
                if (candidateT >= planeHere || ++steps > maxSteps) { finished = 1; break; }

                int type = cellAt(maps, meta, rayLayer, mapX, mapY);
                if (type == PORTAL_TYPE && hops < 8) {
                    int pidx = grid[meta[3 * rayLayer] + mapY * mw + mapX];
                    if (pidx >= 0) {
                        int pbase = 9 * pidx;
                        if (rx * portals[pbase + 2] + ry * portals[pbase + 3] > 1e-9f) {
                            float candidateZ = oz + rz * candidateT;
                            if (candidateZ >= 0.0f && candidateZ <= 1.0f) {
                                float hx = ox + rx * candidateT, hy = oy + ry * candidateT;
                                totalDistance += candidateT;
                                float nx, ny, ndx, ndy;
                                warpPoint(portals, pbase, hx, hy, rx, ry, nx, ny, ndx, ndy);
                                ox = nx; oy = ny; rx = ndx; ry = ndy;
                                int lf = portals[pbase + 8];
                                if (floors > 0 && lf >= 0 && lf < floors) rayLayer = 1 + lf;
                                oz = candidateZ;
                                hops++;
                                leftSegment = 1;
                                break;
                            }
                        }
                    }
                }
                if (leftSegment) break;

                if (type != 1 && type != 2) continue;

                float candidateZ = oz + rz * candidateT;
                if (candidateZ >= 0.0f && candidateZ <= wallHeightFor(type)) {
                    wallT = candidateT; wallType = type; wallSide = side;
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
        float planeT = 3.402823466e+38f;
        int planeType = 0;
        if (rz < -1e-9f) { planeT = -oz / rz; planeType = -1; }
        else if (rz > 1e-9f) { planeT = (1.0f - oz) / rz; planeType = 1; }

        if (wallT < planeT && wallT < 3.402823466e+38f) {
            float wallH = wallHeightFor(wallType);
            float hx = ox + rx * wallT, hy = oy + ry * wallT;
            float z = clamp(oz + rz * wallT, 0.0f, wallH);
            r.hit = 1;
            r.distance = totalDistance + wallT;
            r.x = hx; r.y = hy; r.z = z;
            r.dirX = rx; r.dirY = ry; r.dirZ = rz;
            r.type = wallType;
            r.side = wallSide;
            float wallU = wallSide == 0 ? hy : hx;
            wallU -= floor(wallU);
            if ((wallSide == 0 && rx < 0) || (wallSide == 1 && ry > 0)) wallU = 1.0f - wallU;
            r.wallU = clamp(wallU, 0.0f, 0.999999f);
            r.wallV = clamp(z / wallH, 0.0f, 0.999999f);
        }
        else if (planeT < 3.402823466e+38f && planeT > 0) {
            r.hit = 1;
            r.isPlane = 1;
            r.distance = totalDistance + planeT;
            r.x = ox + rx * planeT;
            r.y = oy + ry * planeT;
            r.z = planeType < 0 ? 0.0f : 1.0f;
            r.dirX = rx; r.dirY = ry; r.dirZ = rz;
            r.type = planeType;
            r.side = 0;
        }
        return r;
    }
    static int applyBrightnessGpu(int color, float b) {
        int r = (int)min(255.0f, ((color >> 16) & 255) * b);
        int g = (int)min(255.0f, ((color >> 8) & 255) * b);
        int bl = (int)min(255.0f, (color & 255) * b);
        return (r << 16) | (g << 8) | bl;
    }
    static int tintColorGpu(int color, int tint, float amount) {
        int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
        int tr = (tint >> 16) & 255, tg = (tint >> 8) & 255, tb = tint & 255;
        r = (int)(r * (1 - amount) + tr * amount);
        g = (int)(g * (1 - amount) + tg * amount);
        b = (int)(b * (1 - amount) + tb * amount);
        return (r << 16) | (g << 8) | b;
    }
    static int tintStairsGpu(int color, float wx, float wy, int layer, StructuredBuffer<int>  maps, StructuredBuffer<int>  meta) {
        int fx = (int)floor(wx), fy = (int)floor(wy);
        if (fx < 0 || fy < 0 || fy >= meta[3 * layer + 2] || fx >= meta[3 * layer + 1]) return color;
        int cell = cellAt(maps, meta, layer, fx, fy);
        if (cell == 3) return tintColorGpu(color, 0x3399FF, 0.45f);
        if (cell == 4) return tintColorGpu(color, 0xFFAA33, 0.45f);
        return color;
    }
    static int sampleNearest(StructuredBuffer<int>  tex, int tw, int th, float wx, float wy, int base) {
        if (tw <= 0 || th <= 0) return base;
        float fracX = wx - floor(wx), fracY = wy - floor(wy);
        int tx = min((int)(fracX * tw), tw - 1);
        int ty = min((int)(fracY * th), th - 1);
        return tex[ty * tw + tx];
    }
    static int surfaceColorGpu(StructuredBuffer<int>  tex, int tw, int th, float wx, float wy, int base, int quality) {
        if (quality == 0) return base;
        return sampleNearest(tex, tw, th, wx, wy, base);
    }
    static int decalColorGpu(int color, StructuredBuffer<int> slots, StructuredBuffer<int> atlas, int atlasCount,
                             StructuredBuffer<int> meta, int layer, int cellX, int cellY, int surface, float u, float v) {
        if (atlasCount <= 0) return color;
        int mw = meta[3 * layer + 1], mh = meta[3 * layer + 2];
        if (cellX < 0 || cellY < 0 || cellX >= mw || cellY >= mh || surface < 0 || surface >= 4) return color;
        int slot = slots[(meta[3 * layer] + cellY * mw + cellX) * 4 + surface];
        if (slot < 0 || slot >= atlasCount) return color;
        int x = clamp((int)((u - floor(u)) * 128.0f), 0, 127);
        int y = clamp((int)((v - floor(v)) * 128.0f), 0, 127);
        int overlay = atlas[slot * 16384 + y * 128 + x], alpha = (overlay >> 24) & 255;
        if (alpha == 0) return color;
        int r = ((color >> 16) & 255) + ((((overlay >> 16) & 255) - ((color >> 16) & 255)) * alpha) / 255;
        int g = ((color >> 8) & 255) + ((((overlay >> 8) & 255) - ((color >> 8) & 255)) * alpha) / 255;
        int b = (color & 255) + (((overlay & 255) - (color & 255)) * alpha) / 255;
        return (r << 16) | (g << 8) | b;
    }
    static int shadeHit(Hit h, float lightDistance, int tinted, int quality, StructuredBuffer<int>  maps, StructuredBuffer<int>  meta,
                        StructuredBuffer<int>  wallTex, int ww, int wh, StructuredBuffer<int>  finishTex, int fw, int fh,
                        StructuredBuffer<int>  floorTex, int flw, int flh,StructuredBuffer<int>  ceilTex, int clw, int clh,
                        StructuredBuffer<int> decalSlots, StructuredBuffer<int> decalAtlas, int atlasCount, int sky, float skyTime) {
        if (!h.hit) return sky ? skyDirGpu(h.dirX, h.dirY, h.dirZ, skyTime) : CEILING_BASE;
        if (h.isPlane) {
            int isFloor = h.type == -1;
            if (!isFloor && sky) return skyDirGpu(h.dirX, h.dirY, h.dirZ, skyTime);
            int color = isFloor ? surfaceColorGpu(floorTex, flw, flh, h.x, h.y, FLOOR_BASE, quality) : surfaceColorGpu(ceilTex, clw, clh, h.x, h.y, CEILING_BASE, quality);
            color = decalColorGpu(color, decalSlots, decalAtlas, atlasCount, meta, h.layer, (int)floor(h.x), (int)floor(h.y),
                                  isFloor ? 1 : 2, h.x, h.y);
            if (isFloor && tinted) color = tintStairsGpu(color, h.x, h.y, h.layer, maps, meta);
            return applyBrightnessGpu(color, clamp(1.0f - h.distance / lightDistance, 0.05f, 1.0f));
        }
        int finish = h.type == 2;
        int color;
        if (finish) {
            if (fw <= 0 || fh <= 0) color = FINISH_BASE;
            else {
                int tx = min((int)(h.wallU * fw), fw - 1);
                int ty = min((int)((1.0f - h.wallV) * fh), fh - 1);
                color = finishTex[ty * fw + max(0, tx)];
            }
        }
        else {
            if (ww <= 0 || wh <= 0) color = WALL_BASE;
            else {
                int tx = min((int)(h.wallU * ww), ww - 1);
                int ty = min((int)((1.0f - h.wallV) * wh), wh - 1);
                color = wallTex[ty * ww + max(0, tx)];
            }
        }
        int cellX = (int)floor(h.x + h.dirX * 0.001f), cellY = (int)floor(h.y + h.dirY * 0.001f);
        color = decalColorGpu(color, decalSlots, decalAtlas, atlasCount, meta, h.layer, cellX, cellY,
                              finish ? 3 : 0, h.wallU, 1.0f - h.wallV);
        float brightness = clamp(1.0f - h.distance / lightDistance, 0.03f, 1.0f);
        if (h.side == 1) brightness *= 0.85f;
        return applyBrightnessGpu(color, brightness);
    }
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
StructuredBuffer<float> camX : register(t10);
// Shader parameters: DirectX reads cbuffer b0, Vulkan (dxc -spirv) reads 128 bytes of push constants.
#ifdef __spirv__
struct RcjmsParams { int4 ipv[4]; float4 dpv[3]; int4 rowTile; };
[[vk::push_constant]] RcjmsParams vkParams;
#define ipv vkParams.ipv
#define dpv vkParams.dpv
#define rowTile vkParams.rowTile
#else
cbuffer DdaParams : register(b0) { int4 ipv[4]; float4 dpv[3]; int4 rowTile; };
#endif
#define IP(i) ipv[(i) >> 2][(i) & 3]
#define DP(i) dpv[(i) >> 2][(i) & 3]
RWStructuredBuffer<int> outBuf : register(u0);
[numthreads(8,8,1)] void dda_render(uint3 id : SV_DispatchThreadID)
    {
    int x = id.x, y = id.y + rowTile.x;
        int W = IP(0), H = IP(1), quality = IP(2), floors = IP(3), tinted = IP(4);
        if (x >= W || y >= H) return;

        float playerX = DP(0), playerY = DP(1), cameraHeight = DP(2);
        float dirX = DP(3), dirY = DP(4), planeLength = DP(5);
        float pitchSin = DP(6), pitchCos = DP(7), halfHeight = DP(8), focal = DP(9), lightDistance = DP(10);

        float v = (halfHeight - (y + 0.5f)) / focal;
        float lateral = camX[x] * planeLength;
        float rx = dirX * pitchCos - dirY * lateral - dirX * pitchSin * v;
        float ry = dirY * pitchCos + dirX * lateral - dirY * pitchSin * v;
        float rz = pitchSin + pitchCos * v;
        float inv = 1.0f / sqrt(rx * rx + ry * ry + rz * rz);

        Hit h = traceRay(playerX, playerY, cameraHeight, rx * inv, ry * inv, rz * inv, 0, floors, maps, meta, grid, portals, MAX_PRIMARY_STEPS);
        outBuf[y * W + x] = shadeHit(h, lightDistance, tinted, quality, maps, meta, wallTex, IP(5), IP(6), finishTex, IP(7), IP(8),
                                     floorTex, IP(9), IP(10), ceilTex, IP(11), IP(12), decalSlots, decalAtlas, IP(14), IP(13), DP(11));
    }
