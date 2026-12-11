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
    #define RC_PORTAL 5
    #define RC_HIT_WALL 1
    #define RC_HIT_FLOOR 2
    #define RC_HIT_CEIL 3
    #define RC_MAX_SEG 10
    #define RC_MAX_FIN 4
    #define RC_MAX_DIST 48.0f
    #define RC_EDGE 5e-4f
    #define RC_WALL_BASE 0xECD485
    #define RC_CEIL_BASE 0x816E1E
    #define RC_FLOOR_BASE 0xD3AF63
    #define RC_FINISH_BASE 0x33FF66
    #define MAPARGS StructuredBuffer<int>  maps, StructuredBuffer<int>  grid, StructuredBuffer<int>  meta, StructuredBuffer<int>  portals
    #define MAPCALL maps, grid, meta, portals
    #define TEXARGS StructuredBuffer<int>  wallTex, int ww, int wh, StructuredBuffer<int>  finishTex, int fw, int fh, StructuredBuffer<int>  floorTex, int flw, int flh, StructuredBuffer<int>  ceilTex, int clw, int clh, StructuredBuffer<int> decalSlots, StructuredBuffer<int> decalAtlas, int atlasCount
    #define TEXCALL wallTex, ww, wh, finishTex, fw, fh, floorTex, flw, flh, ceilTex, clw, clh, decalSlots, decalAtlas, atlasCount

    typedef struct { float x, y, dx, dy; int layer, hops; } Ray;
    typedef struct { int kind, type, side, layer, cellX, cellY; float u, frac, hx, hy, dist, dx, dy, dz; } Hit;
    static Hit withDirRC(Hit h, float dx, float dy, float dz) { h.dx = dx; h.dy = dy; h.dz = dz; return h; }
    typedef struct {
        int segCount, finCount, wallSide, segLayer[RC_MAX_SEG], finSide[RC_MAX_FIN];
        float segStartDist[RC_MAX_SEG], segStartX[RC_MAX_SEG], segStartY[RC_MAX_SEG], segDirX[RC_MAX_SEG], segDirY[RC_MAX_SEG];
        float finDist[RC_MAX_FIN], finU[RC_MAX_FIN];
        float wallDist, wallU, exitD;
        int wallCellX, wallCellY, wallLayer;
        int finCellX[RC_MAX_FIN], finCellY[RC_MAX_FIN], finLayer[RC_MAX_FIN];
    } Column;

    static int applyBrightnessRC(int color, float b) {
        int r = (int)min(255.0f, ((color >> 16) & 255) * b);
        int g = (int)min(255.0f, ((color >> 8) & 255) * b);
        int bl = (int)min(255.0f, (color & 255) * b);
        return (r << 16) | (g << 8) | bl;
    }
    static int tintColorRC(int color, int tint, float amount) {
        int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
        int tr = (tint >> 16) & 255, tg = (tint >> 8) & 255, tb = tint & 255;
        r = (int)(r * (1 - amount) + tr * amount);
        g = (int)(g * (1 - amount) + tg * amount);
        b = (int)(b * (1 - amount) + tb * amount);
        return (r << 16) | (g << 8) | b;
    }
    static int tintStairsRC(int color, float wx, float wy, int layer, StructuredBuffer<int>  maps, StructuredBuffer<int>  meta) {
        int fx = (int)floor(wx), fy = (int)floor(wy);
        int mw = meta[3 * layer + 1], mh = meta[3 * layer + 2];
        if (fx < 0 || fy < 0 || fx >= mw || fy >= mh) return color;
        int cell = maps[meta[3 * layer] + fy * mw + fx];
        if (cell == 3) return tintColorRC(color, 0x3399FF, 0.45f);
        if (cell == 4) return tintColorRC(color, 0xFFAA33, 0.45f);
        return color;
    }
    static int sampleNearestRC(StructuredBuffer<int>  tex, int tw, int th, float wx, float wy, int base) {
        if (tw <= 0 || th <= 0) return base;
        float fx = wx - floor(wx), fy = wy - floor(wy);
        int tx = min((int)(fx * tw), tw - 1);
        int ty = min((int)(fy * th), th - 1);
        return tex[ty * tw + tx];
    }
    static int decalColorRC(int color, StructuredBuffer<int> slots, StructuredBuffer<int> atlas, int atlasCount,
                            StructuredBuffer<int> meta, int layer, int cellX, int cellY, int surface, float u, float v) {
        if (atlasCount <= 0) return color;
        int mw = meta[3 * layer + 1], mh = meta[3 * layer + 2];
        if (cellX < 0 || cellY < 0 || cellX >= mw || cellY >= mh || surface < 0 || surface >= 4) return color;
        int slot = slots[(meta[3 * layer] + cellY * mw + cellX) * 4 + surface];
        if (slot < 0 || slot >= atlasCount) return color;
        int x = clamp((int)((u - floor(u)) * 128.0f), 0, 127), y = clamp((int)((v - floor(v)) * 128.0f), 0, 127);
        int overlay = atlas[slot * 16384 + y * 128 + x], alpha = (overlay >> 24) & 255;
        if (alpha == 0) return color;
        int r = ((color >> 16) & 255) + ((((overlay >> 16) & 255) - ((color >> 16) & 255)) * alpha) / 255;
        int g = ((color >> 8) & 255) + ((((overlay >> 8) & 255) - ((color >> 8) & 255)) * alpha) / 255;
        int b = (color & 255) + (((overlay & 255) - (color & 255)) * alpha) / 255;
        return (r << 16) | (g << 8) | b;
    }
    static void warpPortalRC(StructuredBuffer<int> P, int pbase, float hitX, float hitY, float dirX, float dirY, out float outX, out float outY, out float outDX, out float outDY) {
        float nax = P[pbase + 2], nay = P[pbase + 3], mbx = P[pbase + 6], mby = P[pbase + 7];
        float px = P[pbase + 0], py = P[pbase + 1], lx = P[pbase + 4], ly = P[pbase + 5];
        float u = (hitX - (px + max(nax, 0.0f) + max(nay, 0.0f))) * (-nay) + (hitY - (py + max(nay, 0.0f) + max(-nax, 0.0f))) * nax;
        u = clamp(u, RC_EDGE, 1.0f - RC_EDGE);
        float cosT = nax * mbx + nay * mby, sinT = nax * mby - nay * mbx;
        float ndx = dirX * cosT - dirY * sinT, ndy = dirX * sinT + dirY * cosT;
        float ex = (lx + max(mbx, 0.0f) + max(mby, 0.0f)) + u * (-mby);
        float ey = (ly + max(mby, 0.0f) + max(-mbx, 0.0f)) + u * mbx;
        float eps = 1e-4f;
        outX = ex + ndx * eps; outY = ey + ndy * eps; outDX = ndx; outDY = ndy;
    }
    static int enterPortalRC(inout Ray s, int cx, int cy, int floors, MAPARGS) {
        if (s.hops >= 8) return 0;
        int mw = meta[3 * s.layer + 1], mh = meta[3 * s.layer + 2];
        if (cx < 0 || cy < 0 || cx >= mw || cy >= mh) return 0;
        int pidx = grid[meta[3 * s.layer] + cy * mw + cx];
        if (pidx < 0) return 0;
        int pbase = 9 * pidx;
        if (s.dx * portals[pbase + 2] + s.dy * portals[pbase + 3] <= 1e-9f) return 0;
        float horizontal = sqrt(s.dx * s.dx + s.dy * s.dy);
        float nx, ny, ndx, ndy;
        warpPortalRC(portals, pbase, s.x, s.y, s.dx, s.dy, nx, ny, ndx, ndy);
        float newH = sqrt(ndx * ndx + ndy * ndy);
        s.x = nx; s.y = ny;
        if (newH > 1e-9f) { s.dx = ndx * horizontal / newH; s.dy = ndy * horizontal / newH; }
        int lf = portals[pbase + 8];
        if (floors > 0 && lf >= 0 && lf < floors) s.layer = 1 + lf;
        s.hops++;
        return 1;
    }
    static void addSegRC(inout Column c, float dist, inout Ray s) {
        int k = c.segCount++;
        c.segStartDist[k] = dist; c.segStartX[k] = s.x; c.segStartY[k] = s.y;
        c.segDirX[k] = s.dx; c.segDirY[k] = s.dy; c.segLayer[k] = s.layer;
    }
    static void marchColumnRC(inout Column c, float px, float py, float ux, float uy, int floors, float maxDistance, MAPARGS) {
        Ray s;
        s.x = px; s.y = py; s.dx = ux; s.dy = uy; s.layer = 0; s.hops = 0;
        c.segCount = 0; c.finCount = 0; c.wallSide = 0; c.wallU = 0.0f;
        c.wallDist = 3.402823466e+38f; c.exitD = 3.402823466e+38f;
    [loop] for (int initSeg = 0; initSeg < RC_MAX_SEG; initSeg++) {
        c.segLayer[initSeg] = 0; c.segStartDist[initSeg] = 0.0f; c.segStartX[initSeg] = 0.0f; c.segStartY[initSeg] = 0.0f;
        c.segDirX[initSeg] = 0.0f; c.segDirY[initSeg] = 0.0f;
    }
    [loop] for (int initFin = 0; initFin < RC_MAX_FIN; initFin++) { c.finSide[initFin] = 0; c.finDist[initFin] = 0.0f; c.finU[initFin] = 0.0f; }
        addSegRC(c, 0.0f, s);
        float dist = 0.0f;
        int cx = (int)floor(s.x), cy = (int)floor(s.y);
        while (dist < maxDistance) {
            int mo = meta[3 * s.layer], mw = meta[3 * s.layer + 1], mh = meta[3 * s.layer + 2];
            float dx = s.dx, dy = s.dy;
            float tX = dx > 0 ? (cx + 1 - s.x) / dx : (dx < 0 ? (s.x - cx) / -dx : 3.402823466e+38f);
            float tY = dy > 0 ? (cy + 1 - s.y) / dy : (dy < 0 ? (s.y - cy) / -dy : 3.402823466e+38f);
            int corner = abs(tX - tY) <= 1e-5f;
            int alongX = tX < tY;
            float t = min(tX, tY);
            if (dist + t > maxDistance) {
                s.x += dx * (maxDistance - dist); s.y += dy * (maxDistance - dist);
                return;
            }
            s.x += dx * t; s.y += dy * t; dist += t;
            if (corner) { cx += dx > 0 ? 1 : -1; cy += dy > 0 ? 1 : -1; alongX = 1; }
            else if (alongX) cx += dx > 0 ? 1 : -1;
            else cy += dy > 0 ? 1 : -1;
            if (cx < 0 || cy < 0 || cx >= mw || cy >= mh) { c.exitD = dist; return; }
            int type = maps[mo + cy * mw + cx];
            if (type == RC_PORTAL && enterPortalRC(s, cx, cy, floors, MAPCALL)) {
                addSegRC(c, dist, s);
                cx = (int)floor(s.x); cy = (int)floor(s.y);
                continue;
            }
            if (type == 1 || type == 2) {
                int side = alongX ? 0 : 1;
                float u = side == 0 ? s.y - floor(s.y) : s.x - floor(s.x);
                if ((side == 0 && s.dx < 0) || (side == 1 && s.dy > 0)) u = 1.0f - u;
                u = clamp(u, 0.0f, 0.999999f);
                if (type == 1) { c.wallDist = dist; c.wallU = u; c.wallSide = side; c.wallCellX = cx; c.wallCellY = cy; c.wallLayer = s.layer; return; }
                if (c.finCount < RC_MAX_FIN) {
                    int k = c.finCount++;
                    c.finDist[k] = dist; c.finU[k] = u; c.finSide[k] = side;
                    c.finCellX[k] = cx; c.finCellY[k] = cy; c.finLayer[k] = s.layer;
                }
            }
        }
    }
    static Hit columnHitRC(inout Column c, float z0, float sigma) {
        Hit h;
        h.kind = 0; h.type = 0; h.side = 0; h.layer = 0; h.cellX = 0; h.cellY = 0; h.u = 0.0f; h.frac = 0.0f; h.hx = 0.0f; h.hy = 0.0f; h.dist = 0.0f;
        float scale = sqrt(1.0f + sigma * sigma);
        float planeD = sigma < 0 ? z0 / -sigma : (sigma > 0 ? (1.0f - z0) / sigma : 3.402823466e+38f);
        int floorPlane = sigma < 0;
        float nearest = min(min(c.wallDist, planeD), c.exitD);
        for (int k = 0; k < c.finCount; k++) {
            float d = c.finDist[k];
            if (d >= nearest) break;
            float z = z0 + sigma * d;
            if (z <= 0.5f) {
                h.kind = RC_HIT_WALL; h.type = 2; h.side = c.finSide[k]; h.u = c.finU[k];
                h.cellX = c.finCellX[k]; h.cellY = c.finCellY[k]; h.layer = c.finLayer[k];
                h.dist = d * scale;
                h.frac = clamp((0.5f - z) / 0.5f, 0.0f, 0.999999f);
                return h;
            }
        }
        if (c.wallDist < planeD && c.wallDist < c.exitD) {
            float z = z0 + sigma * c.wallDist;
            h.kind = RC_HIT_WALL; h.type = 1; h.side = c.wallSide; h.u = c.wallU;
            h.cellX = c.wallCellX; h.cellY = c.wallCellY; h.layer = c.wallLayer;
            h.dist = c.wallDist * scale;
            h.frac = clamp(1.0f - z, 0.0f, 0.999999f);
            return h;
        }
        if (isfinite(planeD) && planeD < c.exitD && planeD < RC_MAX_DIST) {
            int k = 0;
            for (int j = 1; j < c.segCount && c.segStartDist[j] <= planeD; j++) k = j;
            float along = planeD - c.segStartDist[k];
            h.kind = floorPlane ? RC_HIT_FLOOR : RC_HIT_CEIL;
            h.hx = c.segStartX[k] + c.segDirX[k] * along;
            h.hy = c.segStartY[k] + c.segDirY[k] * along;
            h.dist = planeD * scale;
            h.layer = c.segLayer[k];
            return h;
        }
        return h;
    }
    static Hit marchExactRC(float x, float y, float z, float dx, float dy, float dz, int floors, float maxDistance, MAPARGS) {
        Hit h;
        h.kind = 0; h.type = 0; h.side = 0; h.layer = 0; h.cellX = 0; h.cellY = 0; h.u = 0.0f; h.frac = 0.0f; h.hx = 0.0f; h.hy = 0.0f; h.dist = 0.0f;
        Ray s;
        s.x = x; s.y = y; s.dx = dx; s.dy = dy; s.layer = 0; s.hops = 0;
        float hl = sqrt(dx * dx + dy * dy);
        if (hl < 1e-9f) {
            float t = dz < 0 ? z / -dz : (dz > 0 ? (1.0f - z) / dz : 3.402823466e+38f);
            if (!(t <= maxDistance)) return withDirRC(h, s.dx, s.dy, dz);
            h.kind = dz < 0 ? RC_HIT_FLOOR : RC_HIT_CEIL;
            h.hx = x; h.hy = y; h.dist = t;
            return withDirRC(h, s.dx, s.dy, dz);
        }
        float scale = 1.0f / hl;
        float sigma = dz / hl;
        float maxH = maxDistance / scale;
        float d = 0.0f, zc = z;
        int cx = (int)floor(s.x), cy = (int)floor(s.y);
        int side = 0;
        for (int guard = 0; guard < 8192 && d < maxH; guard++) {
            int mo = meta[3 * s.layer], mw = meta[3 * s.layer + 1], mh = meta[3 * s.layer + 2];
            if (cx < 0 || cy < 0 || cx >= mw || cy >= mh) return withDirRC(h, s.dx, s.dy, dz);
            float ux = s.dx / hl, uy = s.dy / hl;
            float tX = ux > 0 ? (cx + 1 - s.x) / ux : (ux < 0 ? (s.x - cx) / -ux : 3.402823466e+38f);
            float tY = uy > 0 ? (cy + 1 - s.y) / uy : (uy < 0 ? (s.y - cy) / -uy : 3.402823466e+38f);
            int corner = abs(tX - tY) <= 1e-5f;
            int alongX = tX < tY;
            float boundary = min(tX, tY);
            float seg = min(boundary, maxH - d);
            float tPlane = sigma < 0 ? zc / -sigma : (sigma > 0 ? (1.0f - zc) / sigma : 3.402823466e+38f);
            if (tPlane <= seg) {
                s.x += ux * tPlane; s.y += uy * tPlane;
                h.kind = sigma < 0 ? RC_HIT_FLOOR : RC_HIT_CEIL;
                h.hx = s.x; h.hy = s.y; h.dist = (d + tPlane) * scale; h.layer = s.layer;
                return withDirRC(h, s.dx, s.dy, dz);
            }
            s.x += ux * seg; s.y += uy * seg;
            zc += sigma * seg;
            d += seg;
            if (d >= maxH) return withDirRC(h, s.dx, s.dy, dz);
            if (corner) {
                cx += ux > 0 ? 1 : -1; cy += uy > 0 ? 1 : -1;
                s.x = ux > 0 ? cx : cx + 1;
                s.y = uy > 0 ? cy : cy + 1;
                side = 0;
            }
            else if (alongX) {
                cx += ux > 0 ? 1 : -1; side = 0;
                s.x = ux > 0 ? cx : cx + 1;
            }
            else {
                cy += uy > 0 ? 1 : -1; side = 1;
                s.y = uy > 0 ? cy : cy + 1;
            }
            if (cx < 0 || cy < 0 || cx >= mw || cy >= mh) return withDirRC(h, s.dx, s.dy, dz);
            int type = maps[mo + cy * mw + cx];
            if (type == RC_PORTAL && enterPortalRC(s, cx, cy, floors, MAPCALL)) {
                cx = (int)floor(s.x); cy = (int)floor(s.y);
                continue;
            }
            float wallH = type == 2 ? 0.5f : 1.0f;
            if ((type == 1 || type == 2) && zc <= wallH) {
                h.kind = RC_HIT_WALL; h.type = type; h.side = side; h.layer = s.layer;
                h.cellX = cx; h.cellY = cy;
                h.dist = d * scale;
                float u = side == 0 ? s.y - floor(s.y) : s.x - floor(s.x);
                if ((side == 0 && s.dx < 0) || (side == 1 && s.dy > 0)) u = 1 - u;
                h.u = clamp(u, 0.0f, 0.999999f);
                h.frac = clamp((wallH - zc) / wallH, 0.0f, 0.999999f);
                return withDirRC(h, s.dx, s.dy, dz);
            }
        }
        return withDirRC(h, s.dx, s.dy, dz);
    }
    static int shadeHitRC(Hit h, float light, int tinted, int sky, float skyTime, MAPARGS, TEXARGS) {
        if (h.kind == 0) return sky ? skyDirGpu(h.dx, h.dy, h.dz, skyTime) : RC_CEIL_BASE;
        if (h.kind == RC_HIT_WALL) {
            int finish = h.type == 2;
            int tw = finish ? fw : ww, th = finish ? fh : wh;
            int color;
            if (tw > 0 && th > 0) {
                int tx = min((int)(h.u * tw), tw - 1);
                int ty = min((int)(h.frac * th), th - 1);
                color = finish ? finishTex[ty * tw + tx] : wallTex[ty * tw + tx];
            }
            else color = finish ? RC_FINISH_BASE : RC_WALL_BASE;
            color = decalColorRC(color, decalSlots, decalAtlas, atlasCount, meta, h.layer, h.cellX, h.cellY,
                                 finish ? 3 : 0, h.u, h.frac);
            float b = clamp(1.0f - h.dist / light, 0.03f, 1.0f);
            if (h.side == 1) b *= 0.85f;
            return applyBrightnessRC(color, b);
        }
        int isFloor = h.kind == RC_HIT_FLOOR;
        if (!isFloor && sky) return skyDirGpu(h.dx, h.dy, h.dz, skyTime);
        int color = isFloor ? sampleNearestRC(floorTex, flw, flh, h.hx, h.hy, RC_FLOOR_BASE) : sampleNearestRC(ceilTex, clw, clh, h.hx, h.hy, RC_CEIL_BASE);
        color = decalColorRC(color, decalSlots, decalAtlas, atlasCount, meta, h.layer, (int)floor(h.hx), (int)floor(h.hy),
                             isFloor ? 1 : 2, h.hx, h.hy);
        if (isFloor && tinted) color = tintStairsRC(color, h.hx, h.hy, h.layer, maps, meta);
        float b = clamp(1.0f - h.dist / light, 0.05f, 1.0f);
        return applyBrightnessRC(color, b);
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
StructuredBuffer<float> dp : register(t11);
StructuredBuffer<int> ip : register(t12);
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
[numthreads(8,8,1)] void src_render(uint3 id : SV_DispatchThreadID) {
        int x = id.x, y0 = id.y + rowTile.x;
        int W = ip[0], H = ip[1], floors = ip[2], tinted = ip[3];
        int ww = ip[4], wh = ip[5], fw = ip[6], fh = ip[7], flw = ip[8], flh = ip[9], clw = ip[10], clh = ip[11];
        int mode = ip[12];
        int sky = ip[13], atlasCount = ip[14]; float skyTime = dp[12];
        if (x >= W) return;
        float playerX = dp[0], playerY = dp[1], camZ = dp[2];
        float dirX = dp[3], dirY = dp[4], planeLength = dp[5];
        float pitchSin = dp[6], pitchCos = dp[7], halfHeight = dp[8], focal = dp[9];
        float light = dp[10], maxDist = dp[11];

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
        Hit h = marchExactRC(playerX, playerY, camZ, rx / len, ry / len, rz / len, floors, maxDist, MAPCALL);
        outBuf[y * W + x] = shadeHitRC(h, light, tinted, sky, skyTime, MAPCALL, TEXCALL);
    }