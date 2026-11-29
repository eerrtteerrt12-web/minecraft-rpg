package com.isekai.combat.plugin.combat;

import com.isekai.combat.plugin.Net;
import com.isekai.combat.shared.protocol.Proto;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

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
    private final java.util.logging.Logger logger;

    public JudgmentLog(java.util.logging.Logger logger) {
        this.logger = logger;
    }

    public void add(boolean byBoss, String line) {
        String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        Entry e = new Entry(time, byBoss, line);
        entries.add(e);
        if (entries.size() > 500) entries.remove(0);
        logger.info("[판정] " + time + " " + line);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isOp() || p.hasPermission("isekaicombat.train")) {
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
