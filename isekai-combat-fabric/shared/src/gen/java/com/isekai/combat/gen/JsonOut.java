package com.isekai.combat.gen;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.isekai.combat.shared.math.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** geo.json / animation.json 작성 도우미 */
final class JsonOut {
    private JsonOut() {}

    static JsonArray arr(double... v) {
        JsonArray a = new JsonArray();
        for (double d : v) a.add(Math.round(d * 10000.0) / 10000.0);
        return a;
    }

    static JsonArray arr(Vec3 v) { return arr(v.x(), v.y(), v.z()); }

    static void write(Path p, JsonObject o) {
        try {
            Files.createDirectories(p.getParent());
            Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(o), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    // ---------------- geo ----------------
    static final class Geo {
        final String id;
        final int tw, th;
        final List<JsonObject> bones = new ArrayList<>();

        Geo(String id, int tw, int th) { this.id = id; this.tw = tw; this.th = th; }

        JsonObject bone(String name, String parent, Vec3 pivot, Vec3 rot) {
            JsonObject b = new JsonObject();
            b.addProperty("name", name);
            if (parent != null) b.addProperty("parent", parent);
            b.add("pivot", arr(pivot));
            if (rot != null && rot.lengthSq() > 0) b.add("rotation", arr(rot));
            b.add("cubes", new JsonArray());
            bones.add(b);
            return b;
        }

        static void cube(JsonObject bone, Vec3 origin, Vec3 size, int[] region) {
            cube(bone, origin, size, region, region, region, region, region, region);
        }

        /** 면별 UV 영역 {x,y,w,h}: north(뒤) south(앞) east(오른쪽) west up down */
        static void cube(JsonObject bone, Vec3 origin, Vec3 size, int[] n, int[] s, int[] e, int[] w, int[] u, int[] d) {
            JsonObject c = new JsonObject();
            c.add("origin", arr(origin));
            c.add("size", arr(size));
            JsonObject uv = new JsonObject();
            face(uv, "north", n); face(uv, "south", s); face(uv, "east", e);
            face(uv, "west", w); face(uv, "up", u); face(uv, "down", d);
            c.add("uv", uv);
            bone.getAsJsonArray("cubes").add(c);
        }

        private static void face(JsonObject uv, String name, int[] r) {
            JsonObject f = new JsonObject();
            f.add("uv", arr(r[0], r[1]));
            f.add("uv_size", arr(r[2], r[3]));
            uv.add(name, f);
        }

        static void locator(JsonObject bone, String name, Vec3 pos) {
            if (!bone.has("locators")) bone.add("locators", new JsonObject());
            bone.getAsJsonObject("locators").add(name, arr(pos));
        }

        JsonObject toJson() {
            JsonObject root = new JsonObject();
            root.addProperty("format_version", "1.12.0");
            JsonArray geos = new JsonArray();
            JsonObject g = new JsonObject();
            JsonObject desc = new JsonObject();
            desc.addProperty("identifier", id);
            desc.addProperty("texture_width", tw);
            desc.addProperty("texture_height", th);
            desc.addProperty("visible_bounds_width", 6);
            desc.addProperty("visible_bounds_height", 5);
            desc.add("visible_bounds_offset", arr(0, 1.5, 0));
            g.add("description", desc);
            JsonArray ba = new JsonArray();
            for (JsonObject b : bones) {
                if (b.getAsJsonArray("cubes").isEmpty()) b.remove("cubes");
                ba.add(b);
            }
            g.add("bones", ba);
            geos.add(g);
            root.add("minecraft:geometry", geos);
            return root;
        }
    }

    // ---------------- animation ----------------
    static final class Anim {
        final Map<String, JsonObject> clips = new LinkedHashMap<>();

        ClipOut clip(String name, double lengthTicks, boolean loop) {
            ClipOut c = new ClipOut(lengthTicks, loop);
            clipsOut.put(name, c);
            return c;
        }

        final Map<String, ClipOut> clipsOut = new LinkedHashMap<>();

        JsonObject toJson() {
            JsonObject root = new JsonObject();
            root.addProperty("format_version", "1.8.0");
            JsonObject anims = new JsonObject();
            for (Map.Entry<String, ClipOut> e : clipsOut.entrySet()) anims.add(e.getKey(), e.getValue().toJson());
            root.add("animations", anims);
            return root;
        }
    }

    static final class ClipOut {
        final double lengthTicks;
        final boolean loop;
        final Map<String, TreeMap<Double, Vec3>> rot = new LinkedHashMap<>();
        final Map<String, TreeMap<Double, Vec3>> pos = new LinkedHashMap<>();
        final TreeMap<Double, List<String>> markers = new TreeMap<>();

        ClipOut(double lengthTicks, boolean loop) { this.lengthTicks = lengthTicks; this.loop = loop; }

        ClipOut rot(String bone, double tick, Vec3 v) { rot.computeIfAbsent(bone, k -> new TreeMap<>()).put(tick, v); return this; }
        ClipOut pos(String bone, double tick, Vec3 v) { pos.computeIfAbsent(bone, k -> new TreeMap<>()).put(tick, v); return this; }
        ClipOut marker(double tick, String name) { markers.computeIfAbsent(tick, k -> new ArrayList<>()).add(name); return this; }

        JsonObject toJson() {
            JsonObject c = new JsonObject();
            c.addProperty("loop", loop);
            c.addProperty("animation_length", lengthTicks / 20.0);
            JsonObject bones = new JsonObject();
            java.util.Set<String> names = new java.util.LinkedHashSet<>(rot.keySet());
            names.addAll(pos.keySet());
            for (String n : names) {
                JsonObject b = new JsonObject();
                if (rot.containsKey(n)) b.add("rotation", keys(rot.get(n)));
                if (pos.containsKey(n)) b.add("position", keys(pos.get(n)));
                bones.add(n, b);
            }
            c.add("bones", bones);
            if (!markers.isEmpty()) {
                JsonObject tl = new JsonObject();
                for (Map.Entry<Double, List<String>> m : markers.entrySet()) {
                    tl.addProperty(time(m.getKey()), String.join(";", m.getValue()) + ";");
                }
                c.add("timeline", tl);
            }
            return c;
        }

        private static JsonObject keys(TreeMap<Double, Vec3> m) {
            JsonObject o = new JsonObject();
            for (Map.Entry<Double, Vec3> e : m.entrySet()) o.add(time(e.getKey()), arr(e.getValue()));
            return o;
        }

        static String time(double tick) {
            return String.format(java.util.Locale.ROOT, "%.4f", tick / 20.0);
        }
    }
}
