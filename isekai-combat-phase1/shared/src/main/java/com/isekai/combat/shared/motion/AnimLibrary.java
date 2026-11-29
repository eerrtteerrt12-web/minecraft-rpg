package com.isekai.combat.shared.motion;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.isekai.combat.shared.math.Vec3;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Blockbench/GeckoLib 형식 {@code .animation.json} 판독기. 회전(도)·위치(픽셀) 키프레임을 Catmull-Rom 곡선으로 샘플링한다
 * (02번 12장: 체크포인트 사이를 직선으로 잇지 않고 모션 곡선을 그대로 샘플링).
 * 시간은 틱(20틱 = 1초) 단위로 다룬다. {@code timeline}의 표식(active_start, active_end 등)도 읽는다.
 */
public final class AnimLibrary {

    public record Key(double tick, Vec3 value, boolean linear) {}

    public record Channel(List<Key> keys) {
        public static final Channel EMPTY = new Channel(List.of());

        public boolean isEmpty() { return keys.isEmpty(); }

        public Vec3 sample(double t) {
            int n = keys.size();
            if (n == 0) return Vec3.ZERO;
            if (n == 1 || t <= keys.get(0).tick()) return keys.get(0).value();
            if (t >= keys.get(n - 1).tick()) return keys.get(n - 1).value();
            int seg = 0;
            for (int i = 0; i < n - 1; i++) {
                if (t <= keys.get(i + 1).tick()) { seg = i; break; }
            }
            Key k1 = keys.get(seg), k2 = keys.get(seg + 1);
            double span = Math.max(1e-9, k2.tick() - k1.tick());
            double u = Math.max(0, Math.min(1, (t - k1.tick()) / span));
            Vec3 p1 = k1.value(), p2 = k2.value();
            if (k2.linear() || p1.distanceTo(p2) < 1e-9) return Vec3.lerp(p1, p2, u);
            // 끝 키는 같은 간격으로 연장(Blockbench 방식과 같은 결과)
            Vec3 p0 = seg > 0 ? keys.get(seg - 1).value() : p1.add(p1.sub(p2));
            Vec3 p3 = seg + 2 < n ? keys.get(seg + 2).value() : p2.add(p2.sub(p1));
            return catmull(p0, p1, p2, p3, u);
        }

        private static Vec3 catmull(Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, double u) {
            double u2 = u * u, u3 = u2 * u;
            return new Vec3(c(p0.x(), p1.x(), p2.x(), p3.x(), u, u2, u3),
                    c(p0.y(), p1.y(), p2.y(), p3.y(), u, u2, u3),
                    c(p0.z(), p1.z(), p2.z(), p3.z(), u, u2, u3));
        }

        private static double c(double a, double b, double cc, double d, double u, double u2, double u3) {
            return 0.5 * ((2 * b) + (-a + cc) * u + (2 * a - 5 * b + 4 * cc - d) * u2 + (-a + 3 * b - 3 * cc + d) * u3);
        }
    }

    public record BoneTrack(Channel rotation, Channel position) {}

    public record Marker(double tick, String name) {}

    public static final class Clip {
        public final String name;
        public final double lengthTicks;
        public final boolean loop;
        public final Map<String, BoneTrack> bones;
        public final List<Marker> markers;

        Clip(String name, double lengthTicks, boolean loop, Map<String, BoneTrack> bones, List<Marker> markers) {
            this.name = name;
            this.lengthTicks = lengthTicks;
            this.loop = loop;
            this.bones = bones;
            this.markers = markers;
        }

        /** 첫 번째로 나오는 표식 시각(틱). 없으면 def */
        public double marker(String name, double def) {
            for (Marker m : markers) if (m.name().equals(name)) return m.tick();
            return def;
        }

        public boolean hasMarker(String name) {
            for (Marker m : markers) if (m.name().equals(name)) return true;
            return false;
        }

        public double activeStart() { return marker("active_start", 0); }
        public double activeEnd() { return marker("active_end", lengthTicks); }

        public BoneTrack track(String bone) { return bones.get(bone); }

        /** 한 자세짜리 클립(도구·혼합용) */
        public static Clip pose(String name, Map<String, Vec3> rotDeg, Map<String, Vec3> posPx) {
            Map<String, BoneTrack> b = new LinkedHashMap<>();
            java.util.Set<String> names = new java.util.LinkedHashSet<>();
            if (rotDeg != null) names.addAll(rotDeg.keySet());
            if (posPx != null) names.addAll(posPx.keySet());
            for (String n : names) {
                Channel r = rotDeg != null && rotDeg.containsKey(n) ? new Channel(List.of(new Key(0, rotDeg.get(n), false))) : Channel.EMPTY;
                Channel p = posPx != null && posPx.containsKey(n) ? new Channel(List.of(new Key(0, posPx.get(n), false))) : Channel.EMPTY;
                b.put(n, new BoneTrack(r, p));
            }
            return new Clip(name, 1, false, b, List.of());
        }

        /** 두 클립의 같은 뼈 값을 섞은 한 자세(막기 높이 혼합 등). w=0 → a, w=1 → b */
        public static Clip blend(Clip a, double ta, Clip b, double tb, double w) {
            Map<String, Vec3> rot = new LinkedHashMap<>();
            Map<String, Vec3> pos = new LinkedHashMap<>();
            java.util.Set<String> names = new java.util.LinkedHashSet<>(a.bones.keySet());
            names.addAll(b.bones.keySet());
            for (String n : names) {
                BoneTrack x = a.bones.get(n), y = b.bones.get(n);
                Vec3 rx = x == null || x.rotation().isEmpty() ? Vec3.ZERO : x.rotation().sample(ta);
                Vec3 ry = y == null || y.rotation().isEmpty() ? Vec3.ZERO : y.rotation().sample(tb);
                Vec3 px = x == null || x.position().isEmpty() ? Vec3.ZERO : x.position().sample(ta);
                Vec3 py = y == null || y.position().isEmpty() ? Vec3.ZERO : y.position().sample(tb);
                rot.put(n, RigPose.lerpAngles(rx, ry, w));
                pos.put(n, Vec3.lerp(px, py, w));
            }
            return pose(a.name + "+" + b.name, rot, pos);
        }
    }

    private final Map<String, Clip> clips;

    private AnimLibrary(Map<String, Clip> clips) {
        this.clips = clips;
    }

    public Clip clip(String name) { return clips.get(name); }
    public boolean has(String name) { return clips.containsKey(name); }
    public Map<String, Clip> clips() { return clips; }

    public static AnimLibrary loadResource(String path) {
        try (InputStream in = AnimLibrary.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("모션 파일이 없습니다: " + path);
            return parse(in);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("모션 파일 판독 실패(" + path + "): " + e.getMessage(), e);
        }
    }

    public static AnimLibrary parse(InputStream in) {
        JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject anims = root.getAsJsonObject("animations");
        if (anims == null) throw new IllegalStateException("animations 항목이 없습니다");
        Map<String, Clip> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : anims.entrySet()) {
            JsonObject a = e.getValue().getAsJsonObject();
            double len = a.has("animation_length") ? a.get("animation_length").getAsDouble() * 20.0 : 20.0;
            len = Math.round(len * 1000.0) / 1000.0;
            boolean loop = a.has("loop") && a.get("loop").isJsonPrimitive()
                    && (a.get("loop").getAsJsonPrimitive().isBoolean() ? a.get("loop").getAsBoolean() : "true".equals(a.get("loop").getAsString()));
            Map<String, BoneTrack> bones = new LinkedHashMap<>();
            if (a.has("bones")) {
                for (Map.Entry<String, JsonElement> be : a.getAsJsonObject("bones").entrySet()) {
                    JsonObject bo = be.getValue().getAsJsonObject();
                    bones.put(be.getKey(), new BoneTrack(channel(bo, "rotation"), channel(bo, "position")));
                }
            }
            List<Marker> markers = new ArrayList<>();
            if (a.has("timeline")) {
                for (Map.Entry<String, JsonElement> te : a.getAsJsonObject("timeline").entrySet()) {
                    double tick = Math.round(Double.parseDouble(te.getKey()) * 20.0 * 1000.0) / 1000.0;
                    JsonElement v = te.getValue();
                    List<String> items = new ArrayList<>();
                    if (v.isJsonArray()) for (JsonElement x : v.getAsJsonArray()) items.add(x.getAsString());
                    else items.add(v.getAsString());
                    for (String s : items) {
                        for (String part : s.split(";")) {
                            String p = part.trim();
                            if (!p.isEmpty()) markers.add(new Marker(tick, p));
                        }
                    }
                }
            }
            markers.sort(Comparator.comparingDouble(Marker::tick));
            out.put(e.getKey(), new Clip(e.getKey(), len, loop, Collections.unmodifiableMap(bones), Collections.unmodifiableList(markers)));
        }
        return new AnimLibrary(Collections.unmodifiableMap(out));
    }

    private static Channel channel(JsonObject bone, String key) {
        if (!bone.has(key)) return Channel.EMPTY;
        JsonElement el = bone.get(key);
        List<Key> keys = new ArrayList<>();
        if (el.isJsonArray()) {
            keys.add(new Key(0, arr(el.getAsJsonArray()), false));
        } else {
            for (Map.Entry<String, JsonElement> k : el.getAsJsonObject().entrySet()) {
                double tick = Double.parseDouble(k.getKey()) * 20.0;
                JsonElement v = k.getValue();
                boolean linear = false;
                JsonArray vec;
                if (v.isJsonArray()) {
                    vec = v.getAsJsonArray();
                } else {
                    JsonObject vo = v.getAsJsonObject();
                    vec = vo.has("post") ? vo.getAsJsonArray("post") : vo.getAsJsonArray("vector");
                    linear = vo.has("lerp_mode") && "linear".equals(vo.get("lerp_mode").getAsString());
                }
                keys.add(new Key(tick, arr(vec), linear));
            }
        }
        keys.sort(Comparator.comparingDouble(Key::tick));
        return new Channel(Collections.unmodifiableList(keys));
    }

    private static Vec3 arr(JsonArray a) {
        return new Vec3(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
    }
}
