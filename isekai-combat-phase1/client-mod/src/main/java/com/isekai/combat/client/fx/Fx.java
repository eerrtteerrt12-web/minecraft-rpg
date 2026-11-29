package com.isekai.combat.client.fx;

import com.isekai.combat.client.config.ClientConfig;
import com.isekai.combat.client.render.CubeRenderer;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.protocol.Proto;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** 07번 FX: 불꽃·피·패링 고리·크로스 카운터 섬광·흙먼지·쇳물·충격파·파편 (임시 스프라이트 사용) */
public final class Fx {

    record Sheet(Identifier tex, int frames) {}

    static final Sheet SPARK = new Sheet(Identifier.of("isekaicombat", "textures/fx/fx_02_metal_sparks.png"), 4);
    static final Sheet BLOOD = new Sheet(Identifier.of("isekaicombat", "textures/fx/fx_03_blood.png"), 4);
    static final Sheet RING = new Sheet(Identifier.of("isekaicombat", "textures/fx/fx_04_parry_ring.png"), 1);
    static final Sheet CROSS = new Sheet(Identifier.of("isekaicombat", "textures/fx/fx_05_cross_counter_flash.png"), 1);
    static final Sheet DUST = new Sheet(Identifier.of("isekaicombat", "textures/fx/fx_07_dust.png"), 4);
    static final Sheet MOLTEN = new Sheet(Identifier.of("isekaicombat", "textures/fx/fx_08_molten.png"), 4);
    static final Sheet SHOCK = new Sheet(Identifier.of("isekaicombat", "textures/fx/fx_09_shockwave_ring.png"), 1);
    static final Sheet SHARDS = new Sheet(Identifier.of("isekaicombat", "textures/fx/fx_10_shell_shards.png"), 4);

    static final class P {
        Sheet sheet;
        Vec3 pos, vel;
        double size, grow;
        int age, life;
        boolean ground;
        float gravity;
        int frame;
    }

    private static final List<P> parts = new ArrayList<>();
    private static final Random rng = new Random();

    private Fx() {}

    public static void spawn(int kind, Vec3 pos, Vec3 dir, double strength) {
        switch (kind) {
            case Proto.FX_SPARK, Proto.FX_WALL_SPARK -> burst(SPARK, pos, dir, (int) (6 + 4 * strength), 0.25 * strength + 0.1, 0.12, 8, 0.03f);
            case Proto.FX_BLOOD -> { if (ClientConfig.get().gore) burst(BLOOD, pos, dir, (int) (4 + 4 * strength), 0.12, 0.16, 12, 0.04f); }
            case Proto.FX_PARRY -> { single(RING, pos, 0.3, 0.12 * strength + 0.08, 8); burst(SPARK, pos, Vec3.UP, 12, 0.35, 0.14, 8, 0.03f); }
            case Proto.FX_CROSS, Proto.FX_GOLD_FLASH -> single(CROSS, pos, 0.6, 0.06, 6);
            case Proto.FX_HIT_FLASH -> {
                // 피드백 3: 맞은 지점에 짧고 큰 섬광 + 불꽃 파편
                single(CROSS, pos, 0.55 * strength, 0.22 * strength, 4);
                single(RING, pos, 0.25, 0.18 * strength, 5);
                burst(SPARK, pos, dir, (int) (10 + 8 * strength), 0.32 * strength + 0.1, 0.12, 7, 0.03f);
            }
            case Proto.FX_SHARDS -> burst(SHARDS, pos, Vec3.UP, 10, 0.25, 0.25, 20, 0.05f);
            case Proto.FX_DUST -> burst(DUST, pos.add(0, 0.1, 0), dir.scale(-1), 6, 0.06, 0.35, 14, -0.002f);
            case Proto.FX_MOLTEN, Proto.FX_STEAM -> burst(kind == Proto.FX_STEAM ? DUST : MOLTEN, pos, Vec3.UP, 14, 0.15, 0.4, 24, kind == Proto.FX_STEAM ? -0.01f : 0.03f);
            case Proto.FX_SHOCKWAVE -> {
                P p = new P();
                p.sheet = SHOCK; p.pos = pos.add(0, 0.05, 0); p.vel = Vec3.ZERO; p.size = 2; p.grow = 1.6; p.life = 8; p.ground = true;
                parts.add(p);
            }
            default -> {}
        }
    }

    private static void single(Sheet s, Vec3 pos, double size, double grow, int life) {
        P p = new P();
        p.sheet = s; p.pos = pos; p.vel = Vec3.ZERO; p.size = size; p.grow = grow; p.life = life;
        parts.add(p);
    }

    private static void burst(Sheet s, Vec3 pos, Vec3 dir, int n, double speed, double size, int life, float gravity) {
        Vec3 d = dir.lengthSq() < 1e-6 ? Vec3.UP : dir.normalize();
        for (int i = 0; i < n; i++) {
            P p = new P();
            p.sheet = s;
            p.pos = pos;
            Vec3 rnd = new Vec3(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian()).scale(0.6);
            p.vel = d.add(rnd).normalize().scale(speed * (0.5 + rng.nextDouble()));
            p.size = size * (0.6 + rng.nextDouble() * 0.8);
            p.life = life / 2 + rng.nextInt(life / 2 + 1);
            p.gravity = gravity;
            p.frame = rng.nextInt(Math.max(1, s.frames()));
            parts.add(p);
        }
    }

    public static void tick() {
        for (int i = parts.size() - 1; i >= 0; i--) {
            P p = parts.get(i);
            p.age++;
            p.pos = p.pos.add(p.vel);
            p.vel = p.vel.scale(0.85).add(0, -p.gravity, 0);
            p.size += p.grow;
            if (p.age >= p.life) parts.remove(i);
        }
    }

    public static void render(MatrixStack.Entry e, VertexConsumerProvider vcp, Vec3d cam, Quaternionf camRot) {
        Vector3f r = new Vector3f(1, 0, 0).rotate(camRot), u = new Vector3f(0, 1, 0).rotate(camRot);
        Vec3 right = new Vec3(r.x, r.y, r.z), up = new Vec3(u.x, u.y, u.z);
        for (P p : parts) {
            VertexConsumer vc = vcp.getBuffer(RenderLayer.getEntityTranslucent(p.sheet.tex()));
            int alpha = (int) (255 * (1 - p.age / (double) p.life));
            int argb = (alpha << 24) | 0xFFFFFF;
            float f0 = p.frame / (float) p.sheet.frames(), f1 = (p.frame + 1) / (float) p.sheet.frames();
            double s = p.size / 2;
            if (p.ground) {
                Vec3 a = p.pos.add(-s, 0, -s), b = p.pos.add(s, 0, -s), c = p.pos.add(s, 0, s), d = p.pos.add(-s, 0, s);
                CubeRenderer.quad(vc, e, cam, a, b, c, d, 0, 0, 1, 1, argb, LightmapTextureManager.MAX_LIGHT_COORDINATE);
            } else {
                Vec3 a = p.pos.sub(right.scale(s)).add(up.scale(s)), b = p.pos.add(right.scale(s)).add(up.scale(s));
                Vec3 c = p.pos.add(right.scale(s)).sub(up.scale(s)), d = p.pos.sub(right.scale(s)).sub(up.scale(s));
                CubeRenderer.quad(vc, e, cam, a, b, c, d, f0, 0, f1, 1, argb, LightmapTextureManager.MAX_LIGHT_COORDINATE);
            }
        }
    }
}
