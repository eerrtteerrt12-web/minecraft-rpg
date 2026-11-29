package com.isekai.combat.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 01번 3.3·05번 4장 조작 탭: config/isekaicombat-client.json (재접속·재실행 뒤에도 유지) */
public final class ClientConfig {
    /** 피드백 3: 전투가 잘 보이게 3.2 → 4.3, 오른쪽 0.55 → 0.6, 높이 0.15 → 0.25 */
    public double cameraDistance = 4.3;
    public double shoulderRight = 0.6;
    public double shoulderUp = 0.25;
    /** 소울라이크 분리 카메라(마우스 = 카메라, 몸 = 이동 방향) */
    public boolean decoupledCamera = true;
    /** 설정 파일 판(옛 값 자동 갱신용) */
    public int configVersion = 0;
    public boolean cameraShake = true;
    public double curveSensitivity = 0.25;
    public boolean hudNumbers = true;
    public boolean parryText = true;
    public boolean curveArc = true;
    public boolean gore = true;
    public boolean invertWheel = false;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static ClientConfig instance;

    public static ClientConfig get() {
        if (instance == null) load();
        return instance;
    }

    private static Path path() { return FabricLoader.getInstance().getConfigDir().resolve("isekaicombat-client.json"); }

    public static void load() {
        try {
            Path p = path();
            if (Files.exists(p)) instance = GSON.fromJson(Files.readString(p, StandardCharsets.UTF_8), ClientConfig.class);
        } catch (Exception ignored) {}
        if (instance == null) instance = new ClientConfig();
        if (instance.configVersion < 2) {
            // 피드백 3: 카메라 기본값 갱신(옛 설정 3.2/0.55/0.15 → 4.3/0.6/0.25)
            ClientConfig d = new ClientConfig();
            instance.cameraDistance = d.cameraDistance;
            instance.shoulderRight = d.shoulderRight;
            instance.shoulderUp = d.shoulderUp;
            instance.decoupledCamera = true;
            instance.configVersion = 2;
        }
        save();
    }

    public static void save() {
        try {
            Files.writeString(path(), GSON.toJson(instance), StandardCharsets.UTF_8);
        } catch (Exception ignored) {}
    }

    public static void reset() {
        instance = new ClientConfig();
        save();
    }
}
