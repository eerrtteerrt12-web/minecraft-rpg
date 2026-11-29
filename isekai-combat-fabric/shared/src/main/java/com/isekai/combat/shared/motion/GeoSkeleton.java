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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Blockbench/GeckoLib 형식 {@code .geo.json} 판독기. 서버(판정)와 클라이언트(그리기)가 같은 파일을 이 클래스로 읽는다.
 * <p>좌표 규칙(이 프로젝트의 모든 리그 공통, 00번 4장과 같음): 단위 = 픽셀(16 = 1블록), +x = 개체의 오른쪽,
 * +y = 위, +z = 개체가 바라보는 앞. 면 이름: north = -z(뒤), south = +z(앞), east = +x(오른쪽), west = -x, up, down.</p>
 */
public final class GeoSkeleton {

    public record FaceUv(double u, double v, double w, double h) {}

    public record Cube(Vec3 originPx, Vec3 sizePx, double inflate, Map<String, FaceUv> faceUv, int boxU, int boxV, boolean boxUv) {}

    public static final class Bone {
        public final String name;
        public final String parent;
        public final Vec3 pivotPx;
        public final Vec3 restRotDeg;
        public final List<Cube> cubes;
        public final Map<String, Vec3> locatorsPx;
        int index;
        int parentIndex = -1;

        Bone(String name, String parent, Vec3 pivotPx, Vec3 restRotDeg, List<Cube> cubes, Map<String, Vec3> locatorsPx) {
            this.name = name;
            this.parent = parent;
            this.pivotPx = pivotPx;
            this.restRotDeg = restRotDeg;
            this.cubes = cubes;
            this.locatorsPx = locatorsPx;
        }

        public int index() { return index; }
        public int parentIndex() { return parentIndex; }
    }

    private final String identifier;
    private final int textureWidth;
    private final int textureHeight;
    private final List<Bone> bones;
    private final Map<String, Bone> byName;
    private final Map<String, String> locatorOwner;

    private GeoSkeleton(String identifier, int tw, int th, List<Bone> bones) {
        this.identifier = identifier;
        this.textureWidth = tw;
        this.textureHeight = th;
        // 부모가 먼저 오도록 정렬
        List<Bone> ordered = new ArrayList<>();
        Map<String, Bone> map = new LinkedHashMap<>();
        for (Bone b : bones) map.put(b.name, b);
        for (Bone b : bones) addOrdered(b, map, ordered);
        for (int i = 0; i < ordered.size(); i++) ordered.get(i).index = i;
        for (Bone b : ordered) {
            if (b.parent != null && map.containsKey(b.parent)) b.parentIndex = map.get(b.parent).index;
        }
        this.bones = Collections.unmodifiableList(ordered);
        this.byName = Collections.unmodifiableMap(map);
        Map<String, String> owners = new LinkedHashMap<>();
        for (Bone b : ordered) for (String l : b.locatorsPx.keySet()) owners.put(l, b.name);
        this.locatorOwner = Collections.unmodifiableMap(owners);
    }

    private static void addOrdered(Bone b, Map<String, Bone> map, List<Bone> out) {
        if (out.contains(b)) return;
        if (b.parent != null && map.containsKey(b.parent)) addOrdered(map.get(b.parent), map, out);
        out.add(b);
    }

    public String identifier() { return identifier; }
    public int textureWidth() { return textureWidth; }
    public int textureHeight() { return textureHeight; }
    public List<Bone> bones() { return bones; }
    public Bone bone(String name) { return byName.get(name); }
    public boolean hasBone(String name) { return byName.containsKey(name); }
    /** 로케이터가 붙어 있는 뼈 이름 */
    public String locatorOwner(String locator) { return locatorOwner.get(locator); }
    public Vec3 locatorPx(String locator) {
        String owner = locatorOwner.get(locator);
        return owner == null ? null : byName.get(owner).locatorsPx.get(locator);
    }

    public static GeoSkeleton loadResource(String path) {
        try (InputStream in = GeoSkeleton.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("모델 파일이 없습니다: " + path);
            return parse(in);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("모델 파일 판독 실패(" + path + "): " + e.getMessage(), e);
        }
    }

    public static GeoSkeleton parse(InputStream in) {
        JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonArray geos = root.getAsJsonArray("minecraft:geometry");
        if (geos == null || geos.isEmpty()) throw new IllegalArgumentException("minecraft:geometry 가 비어 있습니다");
        JsonObject geo = geos.get(0).getAsJsonObject();
        JsonObject desc = geo.getAsJsonObject("description");
        String id = desc != null && desc.has("identifier") ? desc.get("identifier").getAsString() : "geometry.unknown";
        int tw = desc != null && desc.has("texture_width") ? desc.get("texture_width").getAsInt() : 64;
        int th = desc != null && desc.has("texture_height") ? desc.get("texture_height").getAsInt() : 64;
        List<Bone> bones = new ArrayList<>();
        JsonArray ba = geo.getAsJsonArray("bones");
        if (ba != null) {
            for (JsonElement be : ba) {
                JsonObject bo = be.getAsJsonObject();
                String name = bo.get("name").getAsString();
                String parent = bo.has("parent") ? bo.get("parent").getAsString() : null;
                Vec3 pivot = vec(bo, "pivot", Vec3.ZERO);
                Vec3 rot = vec(bo, "rotation", Vec3.ZERO);
                List<Cube> cubes = new ArrayList<>();
                if (bo.has("cubes")) {
                    for (JsonElement ce : bo.getAsJsonArray("cubes")) cubes.add(parseCube(ce.getAsJsonObject()));
                }
                Map<String, Vec3> locs = new LinkedHashMap<>();
                if (bo.has("locators")) {
                    for (Map.Entry<String, JsonElement> le : bo.getAsJsonObject("locators").entrySet()) {
                        JsonElement v = le.getValue();
                        JsonArray arr = v.isJsonArray() ? v.getAsJsonArray() : v.getAsJsonObject().getAsJsonArray("offset");
                        locs.put(le.getKey(), new Vec3(arr.get(0).getAsDouble(), arr.get(1).getAsDouble(), arr.get(2).getAsDouble()));
                    }
                }
                bones.add(new Bone(name, parent, pivot, rot, Collections.unmodifiableList(cubes), Collections.unmodifiableMap(locs)));
            }
        }
        return new GeoSkeleton(id, tw, th, bones);
    }

    private static Cube parseCube(JsonObject co) {
        Vec3 origin = vec(co, "origin", Vec3.ZERO);
        Vec3 size = vec(co, "size", Vec3.ZERO);
        double inflate = co.has("inflate") ? co.get("inflate").getAsDouble() : 0.0;
        Map<String, FaceUv> faces = new LinkedHashMap<>();
        int bu = 0, bv = 0;
        boolean box = false;
        if (co.has("uv")) {
            JsonElement uv = co.get("uv");
            if (uv.isJsonArray()) {
                box = true;
                bu = uv.getAsJsonArray().get(0).getAsInt();
                bv = uv.getAsJsonArray().get(1).getAsInt();
            } else {
                for (Map.Entry<String, JsonElement> fe : uv.getAsJsonObject().entrySet()) {
                    JsonObject f = fe.getValue().getAsJsonObject();
                    JsonArray p = f.getAsJsonArray("uv");
                    JsonArray s = f.has("uv_size") ? f.getAsJsonArray("uv_size") : null;
                    faces.put(fe.getKey(), new FaceUv(p.get(0).getAsDouble(), p.get(1).getAsDouble(),
                            s == null ? 0 : s.get(0).getAsDouble(), s == null ? 0 : s.get(1).getAsDouble()));
                }
            }
        }
        return new Cube(origin, size, inflate, Collections.unmodifiableMap(faces), bu, bv, box);
    }

    private static Vec3 vec(JsonObject o, String key, Vec3 def) {
        if (!o.has(key)) return def;
        JsonArray a = o.getAsJsonArray(key);
        return new Vec3(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
    }
}
