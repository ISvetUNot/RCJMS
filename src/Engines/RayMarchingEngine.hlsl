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
#define RM_HIT 0.001f
#define RM_STEP_SCALE 0.8f
#define RM_MAXD 48.0f
#define RM_MIN_STEP 0.001f
#define RM_BIG 3.0e38f
#define RM_MAX_SEG 10
#define RM_MAX_FIN 4
#define RM_PORTAL 5
#define RM_WALL_BASE 0xECD485
#define RM_CEIL_BASE 0x816E1E
#define RM_FLOOR_BASE 0xD3AF63
#define RM_FINISH_BASE 0x33FF66
#define WORLD StructuredBuffer<int>  maps, StructuredBuffer<int>  grid, StructuredBuffer<int>  meta, StructuredBuffer<int>  portals, StructuredBuffer<float>  fieldWall, StructuredBuffer<float>  fieldFinish
#define WORLDCALL maps, grid, meta, portals, fieldWall, fieldFinish
#define TEXARGS StructuredBuffer<int>  wallTex, int ww, int wh, StructuredBuffer<int>  finishTex, int fw, int fh, StructuredBuffer<int>  floorTex, int flw, int flh, StructuredBuffer<int>  ceilTex, int clw, int clh, StructuredBuffer<int> decalSlots, StructuredBuffer<int> decalAtlas, int atlasCount
#define TEXCALL wallTex, ww, wh, finishTex, fw, fh, floorTex, flw, flh, ceilTex, clw, clh, decalSlots, decalAtlas, atlasCount

typedef struct {
    float x, y, z, dx, dy, dz, dist, hitU, hitFrac, hitX, hitY, hitDist;
    int layer, hops, hitKind, hitType, hitSide, exhausted, portalEntered, hitCellX, hitCellY;
} RS;
typedef struct {
    int segCount, finCount, wallSide, exhausted, segLayer[RM_MAX_SEG], finSide[RM_MAX_FIN];
    float segStartDist[RM_MAX_SEG], segStartX[RM_MAX_SEG], segStartY[RM_MAX_SEG], segDirX[RM_MAX_SEG], segDirY[RM_MAX_SEG];
    float finDist[RM_MAX_FIN], finU[RM_MAX_FIN];
    float wallDist, wallU, exitD;
    int wallCellX, wallCellY, wallLayer;
    int finCellX[RM_MAX_FIN], finCellY[RM_MAX_FIN], finLayer[RM_MAX_FIN];
} Col;
typedef struct {
    int hit, isPlane, type, side, layer, cellX, cellY;
    float distance, x, y, z, wallU, wallV, dirX, dirY, dirZ;
} TR;
static int applyBrightnessRM(int color, float b) {
    int r = (int)min(255.0f, ((color >> 16) & 255) * b);
    int g = (int)min(255.0f, ((color >> 8) & 255) * b);
    int bl = (int)min(255.0f, (color & 255) * b);
    return (r << 16) | (g << 8) | bl;
}
static int tintColorRM(int color, int tint, float amount) {
    int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
    int tr = (tint >> 16) & 255, tg = (tint >> 8) & 255, tb = tint & 255;
    r = (int)(r * (1 - amount) + tr * amount);
    g = (int)(g * (1 - amount) + tg * amount);
    b = (int)(b * (1 - amount) + tb * amount);
    return (r << 16) | (g << 8) | b;
}
static int cellTypeRM(WORLD, int layer, int x, int y) {
    int mw = meta[8 * layer + 1], mh = meta[8 * layer + 2];
    if (x < 0 || y < 0 || x >= mw || y >= mh) return -1;
    return maps[meta[8 * layer] + y * mw + x];
}
static int isSolidRM(WORLD, int layer, int x, int y) {
    int t = cellTypeRM(WORLDCALL, layer, x, y);
    if (t < 0) return 1;
    return t == 1 || t == 2;
}
static int tintStairsRM(int color, float wx, float wy, int layer, StructuredBuffer<int>  maps, StructuredBuffer<int>  meta) {
    int fx = (int)floor(wx), fy = (int)floor(wy);
    int mw = meta[8 * layer + 1], mh = meta[8 * layer + 2];
    if (fx < 0 || fy < 0 || fx >= mw || fy >= mh) return color;
    int cell = maps[meta[8 * layer] + fy * mw + fx];
    if (cell == 3) return tintColorRM(color, 0x3399FF, 0.45f);
    if (cell == 4) return tintColorRM(color, 0xFFAA33, 0.45f);
    return color;
}
static int sampleNearestRM(StructuredBuffer<int>  tex, int tw, int th, float wx, float wy, int base) {
    if (tw <= 0 || th <= 0) return base;
    float fx = wx - floor(wx), fy = wy - floor(wy);
    int tx = min((int)(fx * tw), tw - 1);
    int ty = min((int)(fy * th), th - 1);
    return tex[ty * tw + tx];
}
static int decalColorRM(int color, StructuredBuffer<int> slots, StructuredBuffer<int> atlas, int atlasCount,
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
static float sdfSampleRM(StructuredBuffer<float>  F, int off, int cols, int rows, float x, float y) {
    float gx = clamp(x * 8.0f, 0.0f, cols - 1.000001f), gy = clamp(y * 8.0f, 0.0f, rows - 1.000001f);
    int i0 = (int)gx, j0 = (int)gy;
    int i1 = min(i0 + 1, cols - 1), j1 = min(j0 + 1, rows - 1);
    float fx = gx - i0, fy = gy - j0;
    float a = F[off + j0 * cols + i0], b = F[off + j0 * cols + i1];
    float c = F[off + j1 * cols + i0], d = F[off + j1 * cols + i1];
    return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
}
static float wallAtRM(WORLD, int layer, float x, float y) { return sdfSampleRM(fieldWall, meta[8 * layer + 3], meta[8 * layer + 4], meta[8 * layer + 5], x, y); }
static float finishAtRM(WORLD, int layer, float x, float y) { return sdfSampleRM(fieldFinish, meta[8 * layer + 3], meta[8 * layer + 4], meta[8 * layer + 5], x, y); }
static void warpPortalRM(StructuredBuffer<int> P, int pbase, float hitX, float hitY, float dirX, float dirY, out float outX, out float outY, out float outDX, out float outDY) {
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
static RS enterPortalRM(RS s, int cx, int cy, int floors, WORLD) {
    s.portalEntered = 0;
    if (s.hops >= 8) return s;
    int mw = meta[8 * s.layer + 1], mh = meta[8 * s.layer + 2];
    if (cx < 0 || cy < 0 || cx >= mw || cy >= mh) return s;
    int pidx = grid[meta[8 * s.layer] + cy * mw + cx];
    if (pidx < 0) return s;
    int pbase = 9 * pidx;
    if (s.dx * portals[pbase + 2] + s.dy * portals[pbase + 3] <= 1e-9f) return s;
    float horizontal = sqrt(s.dx * s.dx + s.dy * s.dy);
    float nx, ny, ndx, ndy;
    warpPortalRM(portals, pbase, s.x, s.y, s.dx, s.dy, nx, ny, ndx, ndy);
    float newH = sqrt(ndx * ndx + ndy * ndy);
    s.x = nx; s.y = ny;
    if (newH > 1e-9f) { s.dx = ndx * horizontal / newH; s.dy = ndy * horizontal / newH; }
    int lf = portals[pbase + 8];
    if (floors > 0 && lf >= 0 && lf < floors) s.layer = 1 + lf;
    s.hops++;
    s.portalEntered = 1;
    return s;
}
static float portalStepLimitRM(WORLD, int layer, float x, float y, float dx, float dy) {
    int cx = (int)floor(x), cy = (int)floor(y);
    float best = 3.402823466e+38f;
    if (dx > 1e-12f && cellTypeRM(WORLDCALL, layer, cx + 1, cy) == RM_PORTAL) best = min(best, (cx + 1 - x) / dx);
    else if (dx < -1e-12f && cellTypeRM(WORLDCALL, layer, cx - 1, cy) == RM_PORTAL) best = min(best, (x - cx) / -dx);
    if (dy > 1e-12f && cellTypeRM(WORLDCALL, layer, cx, cy + 1) == RM_PORTAL) best = min(best, (cy + 1 - y) / dy);
    else if (dy < -1e-12f && cellTypeRM(WORLDCALL, layer, cx, cy - 1) == RM_PORTAL) best = min(best, (y - cy) / -dy);
    return max(0.0f, best);
}
static RS resolveWallFaceRM(RS s, WORLD) {
    float fx = s.x - floor(s.x), fy = s.y - floor(s.y);
    int cx = (int)floor(s.x), cy = (int)floor(s.y);
    float best = RM_BIG;
    int face = -1;
    if (isSolidRM(WORLDCALL, s.layer, cx - 1, cy) && fx < best) { best = fx; face = 0; }
    if (isSolidRM(WORLDCALL, s.layer, cx + 1, cy) && 1 - fx < best) { best = 1 - fx; face = 1; }
    if (isSolidRM(WORLDCALL, s.layer, cx, cy - 1) && fy < best) { best = fy; face = 2; }
    if (isSolidRM(WORLDCALL, s.layer, cx, cy + 1) && 1 - fy < best) { best = 1 - fy; face = 3; }
    int side = face >= 2 ? 1 : 0;
    s.hitCellX = face == 0 ? cx - 1 : face == 1 ? cx + 1 : cx;
    s.hitCellY = face == 2 ? cy - 1 : face == 3 ? cy + 1 : cy;
    float u = side == 0 ? fy : fx;
    if ((side == 0 && s.dx < 0) || (side == 1 && s.dy > 0)) u = 1 - u;
    s.hitSide = side;
    s.hitU = clamp(u, 0.0f, 0.999999f);
    return s;
}
static RS setWallFractionRM(RS s) {
    float wallH = s.hitType == 2 ? 0.5f : 1.0f;
    s.hitFrac = clamp((wallH - s.z) / wallH, 0.0f, 0.999999f);
    return s;
}
static int shadeMarchRM(RS s, float light, int tinted, int sky, float skyTime, WORLD, TEXARGS) {
    if (s.hitKind == 1) {
        int finish = s.hitType == 2;
        int tw = finish ? fw : ww, th = finish ? fh : wh;
        int color;
        if (tw > 0 && th > 0) {
            int tx = min((int)(s.hitU * tw), tw - 1);
            int ty = min((int)(s.hitFrac * th), th - 1);
            color = finish ? finishTex[ty * tw + tx] : wallTex[ty * tw + tx];
        } else color = finish ? RM_FINISH_BASE : RM_WALL_BASE;
        color = decalColorRM(color, decalSlots, decalAtlas, atlasCount, meta, s.layer, s.hitCellX, s.hitCellY,
                             finish ? 3 : 0, s.hitU, s.hitFrac);
        float b = clamp(1.0f - s.hitDist / light, 0.03f, 1.0f);
        if (s.hitSide == 1) b *= 0.85f;
        return applyBrightnessRM(color, b);
    }
    int isFloor = s.hitKind == 2;
    if (!isFloor && sky) return skyDirGpu(s.dx, s.dy, s.dz, skyTime);
    int color = isFloor ? sampleNearestRM(floorTex, flw, flh, s.hitX, s.hitY, RM_FLOOR_BASE) : sampleNearestRM(ceilTex, clw, clh, s.hitX, s.hitY, RM_CEIL_BASE);
    color = decalColorRM(color, decalSlots, decalAtlas, atlasCount, meta, s.layer, (int)floor(s.hitX), (int)floor(s.hitY),
                         isFloor ? 1 : 2, s.hitX, s.hitY);
    if (isFloor && tinted) color = tintStairsRM(color, s.hitX, s.hitY, s.layer, maps, meta);
    float b = clamp(1.0f - s.hitDist / light, 0.05f, 1.0f);
    return applyBrightnessRM(color, b);
}
static TR traceRayRM(float ox, float oy, float oz, float rx, float ry, float rz, int startLayer, int floors, WORLD) {
    TR r;
    r.hit = 0; r.isPlane = 0; r.type = 0; r.side = 0; r.layer = startLayer;
    r.distance = 0; r.x = 0; r.y = 0; r.z = 0; r.wallU = 0; r.wallV = 0; r.cellX = 0; r.cellY = 0;
    int sw = meta[8 * startLayer + 1], sh = meta[8 * startLayer + 2];
    float totalDistance = 0.0f;
    int hops = 0, steps = 0;
    float wallT = 3.402823466e+38f;
    int wallType = 0, wallSide = 0, wallCellX = 0, wallCellY = 0;
    int layer = startLayer;
    int done = 0;
    while (!done) {
        float horizontal = sqrt(rx * rx + ry * ry);
        if (horizontal <= 1e-9f) break;
        float planeHere = rz < -1e-9f ? -oz / rz : (rz > 1e-9f ? (1.0f - oz) / rz : 3.402823466e+38f);
        float dx = rx / horizontal, dy = ry / horizontal;
        int mapX = (int)floor(ox), mapY = (int)floor(oy);
        float deltaX = abs(1.0f / dx), deltaY = abs(1.0f / dy);
        float sideX = (dx < 0 ? ox - mapX : mapX + 1.0f - ox) * deltaX;
        float sideY = (dy < 0 ? oy - mapY : mapY + 1.0f - oy) * deltaY;
        int restart = 0;
        while (mapX >= 0 && mapY >= 0 && mapX < sw && mapY < sh) {
            float horizontalT;
            int side;
            if (sideX < sideY) { horizontalT = sideX; sideX += deltaX; mapX += dx < 0 ? -1 : 1; side = 0; }
            else { horizontalT = sideY; sideY += deltaY; mapY += dy < 0 ? -1 : 1; side = 1; }
            if (mapX < 0 || mapY < 0 || mapX >= sw || mapY >= sh) break;
            float candidateT = horizontalT / horizontal;
            if (candidateT >= planeHere || ++steps > 6000) { done = 1; break; }
            int type = cellTypeRM(WORLDCALL, layer, mapX, mapY);
            if (type == RM_PORTAL && hops < 8) {
                int pidx = grid[meta[8 * layer] + mapY * meta[8 * layer + 1] + mapX];
                if (pidx >= 0) {
                    int pbase = 9 * pidx;
                    if (rx * portals[pbase + 2] + ry * portals[pbase + 3] > 1e-9f) {
                        float candidateZ = oz + rz * candidateT;
                        if (candidateZ >= 0.0f && candidateZ <= 1.0f) {
                            float hx = ox + rx * candidateT, hy = oy + ry * candidateT;
                            totalDistance += candidateT;
                            float nx, ny, ndx, ndy;
                            warpPortalRM(portals, pbase, hx, hy, rx, ry, nx, ny, ndx, ndy);
                            ox = nx; oy = ny; rx = ndx; ry = ndy;
                            int lf = portals[pbase + 8];
                            if (floors > 0 && lf >= 0 && lf < floors) layer = 1 + lf;
                            oz = candidateZ;
                            hops++;
                            restart = 1;
                            break;
                        }
                    }
                }
            }
            if (restart) break;
            if (type != 1 && type != 2) continue;
            float candidateZ = oz + rz * candidateT;
            float wh2 = type == 2 ? 0.5f : 1.0f;
            if (candidateZ >= 0.0f && candidateZ <= wh2) {
                wallT = candidateT; wallType = type; wallSide = side; wallCellX = mapX; wallCellY = mapY;
                done = 1;
                break;
            }
        }
        if (done) break;
        if (restart) continue;
        break;
    }
    r.layer = layer;
    float planeT = 3.402823466e+38f;
    int planeType = 0;
    if (rz < -1e-9f) { planeT = -oz / rz; planeType = -1; }
    else if (rz > 1e-9f) { planeT = (1.0f - oz) / rz; planeType = 1; }

    if (wallT < planeT && isfinite(wallT)) {
        float wallHeight = wallType == 2 ? 0.5f : 1.0f;
        r.hit = 1;
        r.distance = totalDistance + wallT;
        r.x = ox + rx * wallT;
        r.y = oy + ry * wallT;
        r.z = clamp(oz + rz * wallT, 0.0f, wallHeight);
        r.type = wallType;
        r.side = wallSide;
        r.cellX = wallCellX; r.cellY = wallCellY;
        float wallU = wallSide == 0 ? r.y : r.x;
        wallU -= floor(wallU);
        if ((wallSide == 0 && rx < 0) || (wallSide == 1 && ry > 0)) wallU = 1.0f - wallU;
        r.wallU = clamp(wallU, 0.0f, 0.999999f);
        r.wallV = clamp(r.z / wallHeight, 0.0f, 0.999999f);
    }
    else if (isfinite(planeT) && planeT > 0) {
        r.hit = 1;
        r.distance = totalDistance + planeT;
        r.x = ox + rx * planeT;
        r.y = oy + ry * planeT;
        r.z = planeType < 0 ? 0 : 1;
        r.type = planeType;
        r.side = 0;
        r.isPlane = 1;
        r.cellX = (int)floor(r.x); r.cellY = (int)floor(r.y);
    }
    r.dirX = rx; r.dirY = ry; r.dirZ = rz;
    return r;
}
static int shadeTraceRM(TR h, float light, int tinted, int sky, float skyTime, WORLD, TEXARGS) {
    if (!h.hit) return sky ? skyDirGpu(h.dirX, h.dirY, h.dirZ, skyTime) : RM_CEIL_BASE;
    if (h.isPlane) {
        int isFloor = h.type == -1;
        if (!isFloor && sky) return skyDirGpu(h.dirX, h.dirY, h.dirZ, skyTime);
        int color = isFloor ? sampleNearestRM(floorTex, flw, flh, h.x, h.y, RM_FLOOR_BASE) : sampleNearestRM(ceilTex, clw, clh, h.x, h.y, RM_CEIL_BASE);
        color = decalColorRM(color, decalSlots, decalAtlas, atlasCount, meta, h.layer, (int)floor(h.x), (int)floor(h.y),
                             isFloor ? 1 : 2, h.x, h.y);
        if (isFloor && tinted) color = tintStairsRM(color, h.x, h.y, h.layer, maps, meta);
        return applyBrightnessRM(color, clamp(1.0f - h.distance / light, 0.05f, 1.0f));
    }
    int finish = h.type == 2;
    int tw = finish ? fw : ww, th = finish ? fh : wh;
    int color;
    if (tw <= 0 || th <= 0) color = finish ? RM_FINISH_BASE : RM_WALL_BASE;
    else {
        int tx = min((int)(h.wallU * tw), tw - 1);
        int ty = min((int)((1.0f - h.wallV) * th), th - 1);
        color = finish ? finishTex[ty * tw + max(0, tx)] : wallTex[ty * tw + max(0, tx)];
    }
    color = decalColorRM(color, decalSlots, decalAtlas, atlasCount, meta, h.layer, h.cellX, h.cellY,
                         finish ? 3 : 0, h.wallU, 1.0f - h.wallV);
    float b = clamp(1.0f - h.distance / light, 0.03f, 1.0f);
    if (h.side == 1) b *= 0.85f;
    return applyBrightnessRM(color, b);
}
static RS marchSphereRM(RS s, int maxSteps, int floors, WORLD) {
    s.hitKind = 0;
    s.exhausted = 0;
    float x = s.x, y = s.y, z = s.z, dx = s.dx, dy = s.dy, dz = s.dz, dist = s.dist;
    float planeAbs = dist + (dz < 0 ? z / -dz : (dz > 0 ? (1.0f - z) / dz : 3.402823466e+38f));
    float prevWall = 3.402823466e+38f;
    int i = 0;
    for (; i < maxSteps && dist < RM_MAXD; i++) {
        int cx = (int)floor(x), cy = (int)floor(y);
        int t0 = cellTypeRM(WORLDCALL, s.layer, cx, cy);
        if (t0 < 0) return s;
        if (t0 == RM_PORTAL) {
            s.x = x; s.y = y; s.z = z; s.dx = dx; s.dy = dy; s.dz = dz; s.dist = dist;
            s = enterPortalRM(s, cx, cy, floors, WORLDCALL);
            if (s.portalEntered != 0) {
                s.portalEntered = 0;
                x = s.x; y = s.y; z = s.z; dx = s.dx; dy = s.dy; dist = s.dist;
                prevWall = wallAtRM(WORLDCALL, s.layer, x, y);
                continue;
            }
        }
        int layer = s.layer;
        float dWall = wallAtRM(WORLDCALL, layer, x, y);
        int approaching = dWall < prevWall;
        prevWall = dWall;
        int hasFin = meta[8 * layer + 6];
        int hasPort = meta[8 * layer + 7];
        float dFinish = hasFin ? finishAtRM(WORLDCALL, layer, x, y) : RM_BIG;
        if (z <= RM_HIT || 1.0f - z <= RM_HIT) {
            s.x = x; s.y = y; s.z = z; s.dx = dx; s.dy = dy; s.dz = dz; s.dist = dist;
            s.hitKind = z <= RM_HIT ? 2 : 3;
            s.hitX = s.x; s.hitY = s.y; s.hitDist = s.dist;
            return s;
        }
        if (dWall < RM_HIT && dist > RM_HIT && approaching) {
            s.x = x; s.y = y; s.z = z; s.dx = dx; s.dy = dy; s.dz = dz; s.dist = dist;
            s.hitKind = 1; s.hitType = 1; s.hitDist = s.dist;
            s = resolveWallFaceRM(s, WORLDCALL);
            s = setWallFractionRM(s);
            return s;
        }
        if (dFinish < RM_HIT && z <= 0.5f && dist > RM_HIT) {
            s.x = x; s.y = y; s.z = z; s.dx = dx; s.dy = dy; s.dz = dz; s.dist = dist;
            s.hitKind = 1; s.hitType = 2; s.hitDist = s.dist;
            s = resolveWallFaceRM(s, WORLDCALL);
            s = setWallFractionRM(s);
            return s;
        }
        float dFinishBox = hasFin ? sqrt(dFinish * dFinish + max(0.0f, z - 0.5f) * max(0.0f, z - 0.5f)) : RM_BIG;
        float distance = min(dWall, dFinishBox);   // planes are reached analytically through planeAbs
        float step = clamp(distance * RM_STEP_SCALE, RM_MIN_STEP, 0.5f);
        if (hasPort) step = min(step, portalStepLimitRM(WORLDCALL, layer, x, y, dx, dy) + 1e-5f);
        if (dWall < RM_HIT) step = max(step, 4 * RM_HIT);
        step = min(step, planeAbs - dist);
        x += dx * step;
        y += dy * step;
        z += dz * step;
        dist += step;
    }
    s.x = x; s.y = y; s.z = z; s.dx = dx; s.dy = dy; s.dz = dz; s.dist = dist;
    if (dist < RM_MAXD) s.exhausted = 1;
    return s;
}
static void addSegRM(inout Col c, float dist, inout RS s) {
    int k = c.segCount++;
    c.segStartDist[k] = dist; c.segStartX[k] = s.x; c.segStartY[k] = s.y;
    c.segDirX[k] = s.dx; c.segDirY[k] = s.dy; c.segLayer[k] = s.layer;
}
static void marchColumnRM(inout Col c, float px, float py, float ux, float uy, int floors, int maxSteps, WORLD) {
    RS s;
    s.x = px; s.y = py; s.z = 0; s.dx = ux; s.dy = uy; s.dz = 0; s.dist = 0;
    s.layer = 0; s.hops = 0; s.hitKind = 0; s.exhausted = 0;
    c.segCount = 0; c.finCount = 0; c.exhausted = 0;
    c.wallDist = 3.402823466e+38f; c.exitD = 3.402823466e+38f; c.wallU = 0; c.wallSide = 0;
    c.wallCellX = c.wallCellY = -1; c.wallLayer = 0;
    addSegRM(c, 0.0f, s);
    float dist = 0.0f;
    int inFinish = 0;
    float prevWall = 3.402823466e+38f;
    int i = 0;
    for (; i < maxSteps && dist < RM_MAXD; i++) {
        int layer = s.layer;
        int cx = (int)floor(s.x), cy = (int)floor(s.y);
        int t0 = cellTypeRM(WORLDCALL, layer, cx, cy);
        if (t0 < 0) { c.exitD = dist; return; }
        if (t0 == RM_PORTAL) s = enterPortalRM(s, cx, cy, floors, WORLDCALL);
        if (s.portalEntered != 0) {
            s.portalEntered = 0;
            addSegRM(c, dist, s);
            prevWall = wallAtRM(WORLDCALL, s.layer, s.x, s.y);
            continue;
        }
        layer = s.layer;
        float dWall = wallAtRM(WORLDCALL, layer, s.x, s.y);
        int approaching = dWall < prevWall;
        prevWall = dWall;
        int hasFin = meta[8 * layer + 6];
        int hasPort = meta[8 * layer + 7];
        float dFinish = hasFin ? finishAtRM(WORLDCALL, layer, s.x, s.y) : RM_BIG;
        if (dWall < RM_HIT && dist > RM_HIT && approaching) {
            resolveWallFaceRM(s, WORLDCALL);
            c.wallDist = dist; c.wallU = s.hitU; c.wallSide = s.hitSide;
            c.wallCellX = s.hitCellX; c.wallCellY = s.hitCellY; c.wallLayer = s.layer;
            return;
        }
        if (dFinish < RM_HIT && dist > RM_HIT) {
            if (!inFinish && c.finCount < RM_MAX_FIN) {
                resolveWallFaceRM(s, WORLDCALL);
                int k = c.finCount++;
                c.finDist[k] = dist; c.finU[k] = s.hitU; c.finSide[k] = s.hitSide;
                c.finCellX[k] = s.hitCellX; c.finCellY[k] = s.hitCellY; c.finLayer[k] = s.layer;
            }
            inFinish = 1;
        } else inFinish = 0;
        float step = clamp(min(dWall, dFinish) * RM_STEP_SCALE, RM_MIN_STEP, 0.5f);
        if (dWall < RM_HIT) step = max(step, 4 * RM_HIT);
        if (hasPort) step = min(step, portalStepLimitRM(WORLDCALL, layer, s.x, s.y, s.dx, s.dy) + 1e-5f);
        s.x += s.dx * step;
        s.y += s.dy * step;
        dist += step;
    }
    if (dist < RM_MAXD && i >= maxSteps) c.exhausted = 1;
}
static int columnRowRM(inout Col c, inout RS rs, float z0, float sigma, float light, int tinted, int sky, float skyTime, WORLD, TEXARGS) {
    float scale = sqrt(1.0f + sigma * sigma);
    float planeD = sigma < 0 ? z0 / -sigma : (sigma > 0 ? (1.0f - z0) / sigma : 3.402823466e+38f);
    int floorPlane = sigma < 0;
    float nearest = min(min(c.wallDist, planeD), c.exitD);
    for (int k = 0; k < c.finCount; k++) {
        float d = c.finDist[k];
        if (d >= nearest) break;
        float z = z0 + sigma * d;
        if (z <= 0.5f) {
            rs.hitKind = 1; rs.hitType = 2; rs.hitSide = c.finSide[k]; rs.hitU = c.finU[k];
            rs.hitCellX = c.finCellX[k]; rs.hitCellY = c.finCellY[k]; rs.layer = c.finLayer[k];
            rs.hitDist = d * scale;
            rs.hitFrac = clamp((0.5f - z) / 0.5f, 0.0f, 0.999999f);
            return shadeMarchRM(rs, light, tinted, sky, skyTime, WORLDCALL, TEXCALL);
        }
    }
    if (c.wallDist < planeD && c.wallDist < c.exitD) {
        float z = z0 + sigma * c.wallDist;
        rs.hitKind = 1; rs.hitType = 1; rs.hitSide = c.wallSide; rs.hitU = c.wallU;
        rs.hitCellX = c.wallCellX; rs.hitCellY = c.wallCellY; rs.layer = c.wallLayer;
        rs.hitDist = c.wallDist * scale;
        rs.hitFrac = clamp(1.0f - z, 0.0f, 0.999999f);
        return shadeMarchRM(rs, light, tinted, sky, skyTime, WORLDCALL, TEXCALL);
    }
    if (isfinite(planeD) && planeD < c.exitD && planeD < RM_MAXD) {
        int k = 0;
        for (int j = 1; j < c.segCount && c.segStartDist[j] <= planeD; j++) k = j;
        float along = planeD - c.segStartDist[k];
        rs.hitKind = floorPlane ? 2 : 3;
        rs.hitX = c.segStartX[k] + c.segDirX[k] * along;
        rs.hitY = c.segStartY[k] + c.segDirY[k] * along;
        rs.hitDist = planeD * scale;
        rs.layer = c.segLayer[k];
        rs.dx = c.segDirX[k]; rs.dy = c.segDirY[k]; rs.dz = sigma;
        return shadeMarchRM(rs, light, tinted, sky, skyTime, WORLDCALL, TEXCALL);
    }
    return sky ? skyDirGpu(c.segDirX[max(c.segCount - 1, 0)], c.segDirY[max(c.segCount - 1, 0)], sigma, skyTime) : RM_CEIL_BASE;
}
StructuredBuffer<int> maps : register(t0);
StructuredBuffer<int> grid : register(t1);
StructuredBuffer<int> meta : register(t2);
StructuredBuffer<int> portals : register(t3);
StructuredBuffer<float> fieldWall : register(t4);
StructuredBuffer<float> fieldFinish : register(t5);
StructuredBuffer<int> wallTex : register(t6);
StructuredBuffer<int> finishTex : register(t7);
StructuredBuffer<int> floorTex : register(t8);
StructuredBuffer<int> ceilTex : register(t9);
StructuredBuffer<int> decalSlots : register(t10);
StructuredBuffer<int> decalAtlas : register(t11);
StructuredBuffer<float> camX : register(t12);
StructuredBuffer<float> dp : register(t13);
StructuredBuffer<int> ip : register(t14);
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

[numthreads(8,8,1)] void rm_render(uint3 id : SV_DispatchThreadID) {
    int x = id.x, y0 = id.y + rowTile.x;
    int W = ip[0], H = ip[1], floors = ip[2], tinted = ip[3];
    int ww = ip[4], wh = ip[5], fw = ip[6], fh = ip[7], flw = ip[8], flh = ip[9], clw = ip[10], clh = ip[11];
    int mode = ip[12], maxSteps = ip[13];
    int sky = ip[14], atlasCount = ip[15]; float skyTime = dp[11];
    if (x >= W) return;
    float playerX = dp[0], playerY = dp[1], camZ = dp[2];
    float dirX = dp[3], dirY = dp[4], planeLength = dp[5];
    float pitchSin = dp[6], pitchCos = dp[7], halfHeight = dp[8], focal = dp[9], light = dp[10];

    int y = y0;
    if (y >= H) return;
    float v = (halfHeight - (y + 0.5f)) / focal;
    float a = pitchCos - pitchSin * v;
    if (abs(a) < 0.02f) a = a < 0 ? -0.02f : 0.02f;
    float rowScale = 1.0f / a;
    float rowZ = (pitchSin + pitchCos * v) / a;
    float lateral = camX[x] * planeLength * rowScale;
    float rx = dirX - lateral * dirY, ry = dirY + lateral * dirX, rz = rowZ;
    float len = sqrt(rx * rx + ry * ry + rz * rz);
    RS s;
    s.x = playerX; s.y = playerY; s.z = camZ;
    s.dx = rx / len; s.dy = ry / len; s.dz = rz / len;
    s.dist = 0; s.layer = 0; s.hops = 0; s.hitKind = 0; s.exhausted = 0;
    s = marchSphereRM(s, maxSteps, floors, WORLDCALL);
    int color;
    if (s.exhausted) {
        float inv = 1.0f / sqrt(rx * rx + ry * ry + rz * rz);
        TR t = traceRayRM(playerX, playerY, camZ, rx * inv, ry * inv, rz * inv, 0, floors, WORLDCALL);
        color = shadeTraceRM(t, light, tinted, sky, skyTime, WORLDCALL, TEXCALL);
    } else color = s.hitKind == 0 ? (sky ? skyDirGpu(s.dx, s.dy, s.dz, skyTime) : RM_CEIL_BASE) : shadeMarchRM(s, light, tinted, sky, skyTime, WORLDCALL, TEXCALL);
    outBuf[y * W + x] = color;
}