package com.isekai.combat.server.combat;

import com.isekai.combat.server.Net;
import com.isekai.combat.server.platform.GameServer;
import com.isekai.combat.shared.protocol.Proto;
import com.isekai.combat.server.platform.GamePlayer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 05번 4장 훈련장 판정 기록: 시각·공격자·동작·대상 부위·칼날 구역·배율·피해·결과 */
public final class JudgmentLog {

    public record Entry(String time, boolean byBoss, String line) {}

    private final List<Entry> entries = new ArrayList<>();
    private final GameServer server;

    public JudgmentLog(GameServer server) {
        this.server = server;
    }

    public void add(boolean byBoss, String line) {
        String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        Entry e = new Entry(time, byBoss, line);
        entries.add(e);
        if (entries.size() > 500) entries.remove(0);
        server.log().info("[판정] " + time + " " + line);
        for (GamePlayer p : server.online()) {
            if (p.privileged()) {
                Net.send(p, new Proto.Writer(Proto.S2C_LOG).s(time).bool(byBoss).s(line));
            }
        }
    }

    public List<Entry> entries() { return Collections.unmodifiableList(entries); }

    public void clear() { entries.clear(); }

    public Path save(Path serverRoot) throws IOException {
        Path dir = serverRoot.resolve("logs");
        Files.createDirectories(dir);
        Path f = dir.resolve("combat-judgment-" + LocalDate.now() + ".txt");
        List<String> lines = new ArrayList<>();
        for (Entry e : entries) lines.add(e.time() + (e.byBoss() ? " [보스] " : " [나] ") + e.line());
        Files.write(f, lines, StandardCharsets.UTF_8);
        return f;
    }
}
