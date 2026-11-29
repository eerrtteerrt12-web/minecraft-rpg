package com.isekai.combat.gen;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/**
 * 임시(절차적) 텍스처 생성: 견습 직검 3D 모델, 녹슨 수문장(돌·쇠 골렘). 나중에 텍스처 팩으로 바꾼다.
 * 영역은 geo.json 의 UV 와 같다(PlayerGen.swordGeo, GolemGen 아틀라스).
 */
final class TextureGen {
    private TextureGen() {}

    static void generate(Path assets) throws Exception {
        write(assets.resolve("textures/item/w01_apprentice_sword_model.png"), sword());
        write(assets.resolve("textures/entity/b01_hamlet_iron_golem.png"), golem());
    }

    private static void write(Path p, BufferedImage img) throws Exception {
        Files.createDirectories(p.getParent());
        ImageIO.write(img, "png", p.toFile());
    }

    static int rgb(int r, int g, int b) { return 0xFF000000 | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b); }
    static int clamp(int v) { return Math.max(0, Math.min(255, v)); }
    static int shade(int c, double f) {
        return rgb((int) (((c >> 16) & 255) * f), (int) (((c >> 8) & 255) * f), (int) ((c & 255) * f));
    }
    static int mix(int a, int b, double t) {
        return rgb((int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t),
                (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t),
                (int) ((a & 255) * (1 - t) + (b & 255) * t));
    }

    // ------------------------------------------------------------ 검
    static BufferedImage sword() {
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Random r = new Random(11);
        // 칼날 면 (u 0..7 = 폭, v 0 = 칼끝 ~ 47 = 가드)
        for (int v = 0; v < 48; v++) {
            for (int u = 0; u < 8; u++) {
                int base = rgb(206, 214, 224);
                double n = 0.96 + r.nextDouble() * 0.06;
                int c = shade(base, n);
                if (u == 0 || u == 7) c = rgb(246, 250, 255);                 // 날 끝 반짝임
                else if (u == 1 || u == 6) c = shade(rgb(226, 232, 240), n);   // 날 경사면
                if ((u == 3 || u == 4) && v > 6 && v < 46) c = shade(rgb(150, 162, 180), n); // 가운데 홈(풀러)
                if (u == 3 && v > 6 && v < 46) c = shade(rgb(120, 132, 152), n);
                img.setRGB(u, v, c);
            }
            for (int u = 8; u < 12; u++) img.setRGB(u, v, rgb(240, 245, 252)); // 옆날
        }
        // 가드 (16,0)-(40,6): 금색, 위 밝게 아래 어둡게
        for (int y = 0; y < 6; y++) for (int x = 16; x < 40; x++) {
            int c = rgb(222, 176, 70);
            if (y == 0) c = rgb(255, 226, 130);
            if (y == 5) c = rgb(150, 104, 34);
            if ((x - 16) % 6 == 0 && y > 0 && y < 5) c = rgb(186, 138, 48);
            img.setRGB(x, y, shade(c, 0.95 + r.nextDouble() * 0.08));
        }
        // 손잡이 (16,8)-(24,40): 가죽 + 사선 감김
        for (int y = 8; y < 40; y++) for (int x = 16; x < 24; x++) {
            int c = rgb(122, 74, 40);
            if (((x + y) % 4) == 0) c = rgb(84, 48, 24);
            if (((x + y) % 4) == 1) c = rgb(150, 96, 54);
            img.setRGB(x, y, shade(c, 0.95 + r.nextDouble() * 0.08));
        }
        // 폼멜 (28,8)-(36,16): 금색 + 가운데 보석
        for (int y = 8; y < 16; y++) for (int x = 28; x < 36; x++) {
            int c = rgb(214, 168, 64);
            if (x >= 31 && x <= 32 && y >= 11 && y <= 12) c = rgb(200, 40, 40);
            if (y == 8) c = rgb(255, 222, 120);
            img.setRGB(x, y, c);
        }
        return img;
    }

    // ------------------------------------------------------------ 골렘 (128x128 아틀라스)
    static BufferedImage golem() {
        BufferedImage img = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        Random r = new Random(23);
        plate(img, r, 0, 0, 32, 32, rgb(150, 156, 164), true);    // PLATE: 밝은 철판 + 리벳 + 녹
        plate(img, r, 32, 0, 32, 32, rgb(102, 108, 118), false);  // PLATE_B: 어두운 철판 + 이음새
        core(img, 64, 0, 32, 32);                                  // CORE: 빛나는 심장
        helmFace(img, r, 96, 0);                                   // HEAD_F
        helmSide(img, r, 112, 0);                                  // HEAD_S
        stone(img, r, 0, 32, 32, 32, rgb(128, 126, 120), true);   // ARM: 돌 + 철띠
        knuckles(img, r, 32, 32);                                  // FIST
        stone(img, r, 48, 32, 32, 32, rgb(146, 142, 134), true);  // LEG: 밝은 돌 블록 + 철띠
        trim(img, r, 80, 32, 48, 8);                               // TRIM: 놋쇠 띠
        molten(img, r, 80, 40, 48, 24);                            // MOLTEN: 금 간 돌 + 쇳물
        for (int y = 64; y < 72; y++) for (int x = 0; x < 16; x++) img.setRGB(x, y, (x % 8 == 0 || x % 8 == 7) ? rgb(255, 150, 40) : rgb(255, 214, 110)); // EYES
        return img;
    }

    static void plate(BufferedImage img, Random r, int x0, int y0, int w, int h, int base, boolean rivets) {
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double n = 0.92 + r.nextDouble() * 0.12;
            int c = shade(base, n);
            boolean edge = x == 0 || y == 0 || x == w - 1 || y == h - 1;
            boolean edge2 = x == 1 || y == 1 || x == w - 2 || y == h - 2;
            if (edge) c = shade(base, 0.55);
            else if (edge2) c = shade(base, 1.18);
            if (!rivets && (y == h / 2 || y == h / 2 + 1)) c = shade(base, y == h / 2 ? 0.6 : 1.15);
            // 녹 줄무늬
            if (r.nextDouble() < 0.03 + 0.05 * (y / (double) h)) c = mix(c, rgb(150, 82, 40), 0.55);
            img.setRGB(x0 + x, y0 + y, c);
        }
        if (rivets) {
            int[][] pts = {{4, 4}, {w - 5, 4}, {4, h - 5}, {w - 5, h - 5}, {w / 2, 4}, {w / 2, h - 5}};
            for (int[] p : pts) {
                img.setRGB(x0 + p[0], y0 + p[1], rgb(220, 224, 230));
                img.setRGB(x0 + p[0] + 1, y0 + p[1], shade(base, 0.6));
                img.setRGB(x0 + p[0], y0 + p[1] + 1, shade(base, 0.6));
            }
        }
    }

    static void core(BufferedImage img, int x0, int y0, int w, int h) {
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double dx = (x - w / 2.0 + 0.5) / (w / 2.0), dy = (y - h / 2.0 + 0.5) / (h / 2.0);
            double d = Math.sqrt(dx * dx + dy * dy);
            int c = mix(rgb(255, 236, 150), rgb(190, 50, 10), Math.min(1, d));
            if (d > 0.95) c = rgb(60, 40, 30);
            img.setRGB(x0 + x, y0 + y, c);
        }
    }

    static void helmFace(BufferedImage img, Random r, int x0, int y0) {
        int base = rgb(118, 124, 134);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            int c = shade(base, 0.92 + r.nextDouble() * 0.12);
            if (y >= 6 && y <= 7 && x >= 2 && x <= 13) c = rgb(20, 16, 14);          // 가로 눈구멍
            if (x >= 7 && x <= 8 && y >= 6 && y <= 13) c = rgb(26, 20, 18);          // 세로 숨구멍(T자)
            if (y == 0 || x == 0 || x == 15) c = shade(base, 0.6);
            if (y == 3) c = shade(base, 1.2);                                         // 이마 띠
            img.setRGB(x0 + x, y0 + y, c);
        }
    }

    static void helmSide(BufferedImage img, Random r, int x0, int y0) {
        int base = rgb(110, 116, 126);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            int c = shade(base, 0.92 + r.nextDouble() * 0.12);
            if (y == 3) c = shade(base, 1.2);
            if (y == 15 || x == 0 || x == 15) c = shade(base, 0.6);
            if ((x == 4 || x == 11) && y == 8) c = rgb(220, 224, 230);
            img.setRGB(x0 + x, y0 + y, c);
        }
    }

    static void stone(BufferedImage img, Random r, int x0, int y0, int w, int h, int base, boolean band) {
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int row = y / 8;
            int off = (row % 2) * 6;
            boolean mortar = y % 8 == 0 || (x + off) % 12 == 0;
            int c = shade(base, 0.88 + r.nextDouble() * 0.18);
            if (mortar) c = shade(base, 0.62);
            if (r.nextDouble() < 0.04) c = mix(c, rgb(96, 120, 70), 0.5); // 이끼 점
            if (band && y >= h / 2 - 2 && y <= h / 2 + 1) {
                c = shade(rgb(120, 126, 136), y == h / 2 - 2 ? 1.25 : y == h / 2 + 1 ? 0.6 : 1.0);
                if (x % 8 == 3 && y == h / 2) c = rgb(220, 224, 230);
            }
            img.setRGB(x0 + x, y0 + y, c);
        }
    }

    static void knuckles(BufferedImage img, Random r, int x0, int y0) {
        int base = rgb(96, 102, 112);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            int c = shade(base, 0.92 + r.nextDouble() * 0.12);
            if (x % 4 == 0) c = shade(base, 0.6);
            if (x % 4 == 1 && y < 4) c = shade(base, 1.3);
            img.setRGB(x0 + x, y0 + y, c);
        }
    }

    static void trim(BufferedImage img, Random r, int x0, int y0, int w, int h) {
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int c = shade(rgb(176, 132, 70), 0.92 + r.nextDouble() * 0.12);
            if (y == 0) c = rgb(226, 186, 110);
            if (y == h - 1) c = rgb(110, 76, 36);
            if (x % 8 == 4 && y == h / 2) c = rgb(240, 214, 150);
            img.setRGB(x0 + x, y0 + y, c);
        }
    }

    static void molten(BufferedImage img, Random r, int x0, int y0, int w, int h) {
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int c = shade(rgb(84, 80, 78), 0.85 + r.nextDouble() * 0.2);
            img.setRGB(x0 + x, y0 + y, c);
        }
        // 금(쇳물 줄)
        for (int k = 0; k < 7; k++) {
            double x = r.nextInt(w), y = r.nextInt(h);
            for (int s = 0; s < 18; s++) {
                int ix = (int) x, iy = (int) y;
                if (ix >= 0 && iy >= 0 && ix < w && iy < h) img.setRGB(x0 + ix, y0 + iy, s % 3 == 0 ? rgb(255, 210, 90) : rgb(255, 120, 30));
                x += r.nextInt(3) - 1;
                y += r.nextDouble() < 0.6 ? 1 : 0;
            }
        }
    }
}
