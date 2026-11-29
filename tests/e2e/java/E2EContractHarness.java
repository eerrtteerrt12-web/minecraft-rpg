import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.DefenseHitRequest;
import com.isekai.rpg.defense.DefenseHitResult;
import com.isekai.rpg.defense.HitLocation;
import com.isekai.rpg.defense.UnifiedDefenseService;
import com.isekai.rpg.entity.DoomCounterSnapshot;
import com.isekai.rpg.entity.EntityIntelligenceService;

import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Opaque-box Java 21 E2E Contract Harness for IsekaiRpg-0.1.0.jar.
 *
 * Strictly binds ONLY to public PROJECT.md § Interface Contracts, docs/RPG-세부-설계.md,
 * and TEST_INFRA.md standalone SPIs (zero private reflection / setAccessible).
 */
public final class E2EContractHarness {

    private static final class CaseOutcome {
        final String id;
        final boolean passed;
        final String detail;

        CaseOutcome(String id, boolean passed, String detail) {
            this.id = id;
            this.passed = passed;
            this.detail = detail;
        }
    }

    @FunctionalInterface
    private interface CheckBody {
        String run() throws Exception;
    }

    private final List<CaseOutcome> outcomes = new ArrayList<>();
    private final Path rootDataDir;
    private final double expectedSpawnX;
    private final double expectedSpawnY;
    private final double expectedSpawnZ;
    private boolean capM3Combat = false;
    private boolean capM3Entity = false;
    private boolean capM3Endgame = false;

    private E2EContractHarness(Path rootDataDir, double spawnX, double spawnY, double spawnZ) {
        this.rootDataDir = rootDataDir;
        this.expectedSpawnX = spawnX;
        this.expectedSpawnY = spawnY;
        this.expectedSpawnZ = spawnZ;
    }

    public static void main(String[] args) throws Exception {
        System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
        Path dataDir = null;
        Path outPath = null;
        double spawnX = 363.0;
        double spawnY = 69.0;
        double spawnZ = 116.0;

        for (int i = 0; i < args.length; i++) {
            if ("--data-dir".equals(args[i]) && i + 1 < args.length) {
                dataDir = Paths.get(args[++i]);
            } else if ("--out".equals(args[i]) && i + 1 < args.length) {
                outPath = Paths.get(args[++i]);
            } else if ("--spawn-x".equals(args[i]) && i + 1 < args.length) {
                spawnX = Double.parseDouble(args[++i]);
            } else if ("--spawn-y".equals(args[i]) && i + 1 < args.length) {
                spawnY = Double.parseDouble(args[++i]);
            } else if ("--spawn-z".equals(args[i]) && i + 1 < args.length) {
                spawnZ = Double.parseDouble(args[++i]);
            }
        }
        if (dataDir == null) {
            dataDir = Files.createTempDirectory("isekai-e2e-harness-");
        }
        Files.createDirectories(dataDir);

        E2EContractHarness harness = new E2EContractHarness(dataDir, spawnX, spawnY, spawnZ);
        harness.runAll();
        String json = harness.buildJson();
        if (outPath != null) {
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath, json, StandardCharsets.UTF_8);
        } else {
            System.out.print(json);
        }
    }

    private Object createRuntime(String subName) throws Exception {
        Path sub = rootDataDir.resolve(subName);
        Files.createDirectories(sub);
        String[] factories = {
            "com.isekai.rpg.core.IsekaiRpgRuntime",
            "com.isekai.rpg.api.IsekaiRpgApi",
            "com.isekai.rpg.IsekaiRpgPlugin"
        };
        String[] methods = {"create", "createStandaloneServices"};
        for (String clsName : factories) {
            try {
                Class<?> cls = Class.forName(clsName);
                for (String mName : methods) {
                    try {
                        Method m = cls.getMethod(mName, Path.class);
                        return m.invoke(null, sub);
                    } catch (NoSuchMethodException ignored) {
                    }
                }
            } catch (ClassNotFoundException ignored) {
            }
        }
        throw new IllegalStateException("No public standalone runtime factory (IsekaiRpgRuntime.create(Path)) found.");
    }

    private static Method findPublicMethod(Class<?> cls, String methodName, Class<?>... paramTypes) {
        if (cls == null) return null;
        if (Modifier.isPublic(cls.getModifiers())) {
            try {
                Method m = cls.getMethod(methodName, paramTypes);
                if (Modifier.isPublic(m.getDeclaringClass().getModifiers())) {
                    return m;
                }
            } catch (NoSuchMethodException ignored) {
            }
        }
        for (Class<?> iface : cls.getInterfaces()) {
            Method m = findPublicMethod(iface, methodName, paramTypes);
            if (m != null) return m;
        }
        return findPublicMethod(cls.getSuperclass(), methodName, paramTypes);
    }

    private static Object invokePublic(Object target, Method m, Object... args) throws Exception {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw ite;
        }
    }

    private static Object call(Object target, String methodName, Class<?>[] paramTypes, Object... args) throws Exception {
        Method m = findPublicMethod(target.getClass(), methodName, paramTypes);
        if (m == null) {
            m = target.getClass().getMethod(methodName, paramTypes);
        }
        return invokePublic(target, m, args);
    }

    private static Object callNoArg(Object target, String... candidateNames) throws Exception {
        for (String name : candidateNames) {
            Method m = findPublicMethod(target.getClass(), name);
            if (m != null) {
                return invokePublic(target, m);
            }
        }
        throw new NoSuchMethodException("None of methods " + String.join("/", candidateNames) + " found on " + target.getClass().getName());
    }

    private static double asDouble(Object val) {
        return ((Number) val).doubleValue();
    }

    private static int asInt(Object val) {
        return ((Number) val).intValue();
    }

    private static long asLong(Object val) {
        return ((Number) val).longValue();
    }

    private static boolean asBool(Object val) {
        return (Boolean) val;
    }

    private static Object enumVal(Class<?> enumCls, String name) {
        @SuppressWarnings({"unchecked", "rawtypes"})
        Object res = Enum.valueOf((Class<Enum>) enumCls, name);
        return res;
    }

    private static void require(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static double round2(double x) {
        return Math.round(x * 100.0) / 100.0;
    }

    private void record(String id, CheckBody body) {
        try {
            String detail = body.run();
            outcomes.add(new CaseOutcome(id, true, detail == null ? "OK" : detail));
        } catch (Throwable t) {
            Throwable root = t.getCause() != null ? t.getCause() : t;
            String msg = root.getClass().getSimpleName() + ": " + (root.getMessage() == null ? "" : root.getMessage());
            outcomes.add(new CaseOutcome(id, false, msg));
        }
    }

    private void probeCapabilities() {
        try {
            Object rt = createRuntime("cap-probe");
            try { capM3Combat = callNoArg(rt, "combatService") != null; } catch (Exception ignored) {}
            try { capM3Entity = callNoArg(rt, "entityIntelligenceService", "intelligenceService") != null; } catch (Exception ignored) {}
            try { capM3Endgame = callNoArg(rt, "endgameService") != null; } catch (Exception ignored) {}
        } catch (Exception ignored) {
        }
    }

    private void runAll() {
        probeCapabilities();
        runF3Prologue();
        runF4StatsAndHuman();
        runF5UnifiedDefense();
        runF6Translation();
        runF7ClassesAndCodex();
        runF8QuestAndReputation();
        runF9CombatAndHook();
        runF10EntityIntelligenceAndDoom();
        runF11Endgame();
        runTier3CrossFeature();
        runTier4Scenarios();
    }

    // -----------------------------------------------------------------------
    // F3: Prologue & Arrival
    // -----------------------------------------------------------------------
    private void runF3Prologue() {
        record("T1-F3-01", () -> {
            Object rt = createRuntime("t1-f3-01");
            Object pro = callNoArg(rt, "prologueService");
            UUID id = UUID.randomUUID();
            String state = String.valueOf(call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id));
            require(state.toUpperCase().contains("PROLOGUE"), "Expected PROLOGUE state on first join, got " + state);
            return "First join entered state=" + state;
        });

        record("T1-F3-02", () -> {
            Object rt = createRuntime("t1-f3-02");
            Object pro = callNoArg(rt, "prologueService");
            UUID id = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            call(pro, "completePrologue", new Class<?>[]{UUID.class}, id);
            double[] spawn = (double[]) call(pro, "getArrivalSpawn", new Class<?>[]{UUID.class}, id);
            require(spawn.length >= 3, "Spawn array len >= 3");
            require(Math.abs(spawn[0] - expectedSpawnX) < 0.01
                    && Math.abs(spawn[1] - expectedSpawnY) < 0.01
                    && Math.abs(spawn[2] - expectedSpawnZ) < 0.01,
                "Expected spawn (" + expectedSpawnX + "," + expectedSpawnY + "," + expectedSpawnZ + "), got ("
                    + spawn[0] + "," + spawn[1] + "," + spawn[2] + ")");
            return "Arrival spawn=(" + spawn[0] + "," + spawn[1] + "," + spawn[2] + ")";
        });

        record("T1-F3-03", () -> {
            Object rt = createRuntime("t1-f3-03");
            Object pro = callNoArg(rt, "prologueService");
            UUID id = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            call(pro, "completePrologue", new Class<?>[]{UUID.class}, id);
            String second = String.valueOf(call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id));
            require(!second.toUpperCase().contains("PROLOGUE_START") && asBool(call(pro, "isPrologueCompleted", new Class<?>[]{UUID.class}, id)),
                "Returning player must skip prologue, got " + second);
            return "Returning state=" + second;
        });

        record("T1-F3-04", () -> {
            Object rt1 = createRuntime("t1-f3-04");
            Object pro1 = callNoArg(rt1, "prologueService");
            UUID id = UUID.randomUUID();
            call(pro1, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            call(pro1, "completePrologue", new Class<?>[]{UUID.class}, id);
            Object rt2 = createRuntime("t1-f3-04");
            Object pro2 = callNoArg(rt2, "prologueService");
            boolean done = asBool(call(pro2, "isPrologueCompleted", new Class<?>[]{UUID.class}, id));
            require(done, "prologueCompleted did not persist across runtime reload");
            return "Persisted prologueCompleted=true";
        });

        record("T1-F3-05", () -> {
            Object rt = createRuntime("t1-f3-05");
            Object pro = callNoArg(rt, "prologueService");
            UUID id = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            String prompt = String.valueOf(call(pro, "getProloguePrompt", new Class<?>[]{UUID.class}, id));
            require(!prompt.isBlank(), "Prologue prompt must not be blank");
            String[] spoilers = {"패배한 과학자", "실험장", "차원 루프", "멸망의 천사", "제로스 발렌", "세라 아크라이트"};
            for (String sp : spoilers) {
                require(!prompt.contains(sp), "Prologue leaked spoiler: " + sp);
            }
            return "No-spoiler prologue verified";
        });

        record("T2-F3-01", () -> {
            Object rt1 = createRuntime("t2-f3-01");
            Object pro1 = callNoArg(rt1, "prologueService");
            UUID id = UUID.randomUUID();
            call(pro1, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            Object rt2 = createRuntime("t2-f3-01");
            Object pro2 = callNoArg(rt2, "prologueService");
            String resume = String.valueOf(call(pro2, "onPlayerJoin", new Class<?>[]{UUID.class}, id));
            require(resume.toUpperCase().contains("PROLOGUE") && !asBool(call(pro2, "isPrologueCompleted", new Class<?>[]{UUID.class}, id)),
                "Mid-prologue disconnect must resume safely, got " + resume);
            return "Mid-prologue reconnect resumed";
        });

        record("T2-F3-02", () -> {
            Object rt = createRuntime("t2-f3-02");
            Object pro = callNoArg(rt, "prologueService");
            Object prof = callNoArg(rt, "profileService");
            UUID id = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            call(pro, "completePrologue", new Class<?>[]{UUID.class}, id);
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            call(prof, "grantStatPoints", new Class<?>[]{UUID.class, int.class}, id, 3);
            call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "STR", 2);
            double strBefore = asDouble(call(prof, "getStat", new Class<?>[]{UUID.class, String.class}, id, "STR"));
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            double strAfter = asDouble(call(prof, "getStat", new Class<?>[]{UUID.class, String.class}, id, "STR"));
            require(Math.abs(strAfter - strBefore) < 1e-6, "Duplicate join reset STR");
            return "Duplicate join kept stats intact";
        });

        record("T2-F3-03", () -> {
            Object rt = createRuntime("t2-f3-03");
            Object pro = callNoArg(rt, "prologueService");
            UUID id = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            String prompt = String.valueOf(call(pro, "getProloguePrompt", new Class<?>[]{UUID.class}, id)).toLowerCase();
            require(!prompt.contains("scientist") && !prompt.contains("apocalypse") && !prompt.contains("실험자"),
                "Prologue prompt leaked secret plot");
            return "Spoiler keyword scan clean";
        });

        record("T2-F3-04", () -> {
            Object rt = createRuntime("t2-f3-04");
            Object pro = callNoArg(rt, "prologueService");
            UUID id = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            call(pro, "completePrologue", new Class<?>[]{UUID.class}, id);
            double[] spawn = (double[]) call(pro, "getArrivalSpawn", new Class<?>[]{UUID.class}, id);
            require(spawn[1] > -64.0 && spawn[1] < 320.0, "Unsafe spawn Y=" + spawn[1]);
            return "Spawn Y within safe world bounds";
        });

        record("T2-F3-05", () -> {
            Object rt = createRuntime("t2-f3-05");
            Object pro = callNoArg(rt, "prologueService");
            UUID u1 = UUID.randomUUID();
            UUID u2 = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, u1);
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, u2);
            call(pro, "completePrologue", new Class<?>[]{UUID.class}, u1);
            require(asBool(call(pro, "isPrologueCompleted", new Class<?>[]{UUID.class}, u1)), "u1 should be complete");
            require(!asBool(call(pro, "isPrologueCompleted", new Class<?>[]{UUID.class}, u2)), "u2 should stay incomplete");
            return "Per-UUID prologue isolation verified";
        });
    }

    // -----------------------------------------------------------------------
    // F4: Status UI & 6 Core Stats + Human Condition
    // -----------------------------------------------------------------------
    private void runF4StatsAndHuman() {
        final String[] stats = {"STR", "AGI", "MANA", "VIT", "DEX", "DEF"};

        record("T1-F4-01", () -> {
            Object rt = createRuntime("t1-f4-01");
            Object prof = callNoArg(rt, "profileService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            for (String s : stats) {
                double val = asDouble(call(prof, "getStat", new Class<?>[]{UUID.class, String.class}, id, s));
                require(Math.abs(val - 10.0) < 1e-6 && Double.isFinite(val),
                    "Expected initial stat " + s + " == 10.0, got " + val);
            }
            return "All 6 stats initialized to 10.0";
        });

        record("T1-F4-03", () -> {
            Object rt1 = createRuntime("t1-f4-03");
            Object prof1 = callNoArg(rt1, "profileService");
            UnifiedDefenseService def1 = (UnifiedDefenseService) callNoArg(rt1, "defenseService");
            UUID id = UUID.randomUUID();
            call(prof1, "createOrLoad", new Class<?>[]{UUID.class}, id);
            double defBefore = asDouble(call(prof1, "getStat", new Class<?>[]{UUID.class, String.class}, id, "DEF"));
            double maxDefBefore = def1.getMaxDefense(id);
            require(Math.abs(maxDefBefore - 50.0) < 1e-6, "Expected Lv.1 maxDefense=50.0, got " + maxDefBefore);
            call(prof1, "grantStatPoints", new Class<?>[]{UUID.class, int.class}, id, 5);
            call(prof1, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "DEF", 5);
            double defAfter = asDouble(call(prof1, "getStat", new Class<?>[]{UUID.class, String.class}, id, "DEF"));
            double maxDefAfter = def1.getMaxDefense(id);
            require(defAfter == defBefore + 5.0, "DEF did not increase by 5");
            require(Math.abs(maxDefAfter - 100.0) < 1e-6 && maxDefAfter > maxDefBefore,
                "Expected maxDefense=100.0 after +5 DEF, got " + maxDefAfter);
            call(prof1, "saveAll", new Class<?>[]{});

            Object rt2 = createRuntime("t1-f4-03");
            Object prof2 = callNoArg(rt2, "profileService");
            double defReloaded = asDouble(call(prof2, "getStat", new Class<?>[]{UUID.class, String.class}, id, "DEF"));
            require(Math.abs(defReloaded - defAfter) < 1e-6, "DEF did not persist");
            return "DEF scaled maxDefense " + maxDefBefore + " -> " + maxDefAfter + " and persisted";
        });

        record("T1-F4-04", () -> {
            Object rt = createRuntime("t1-f4-04");
            Object prof = callNoArg(rt, "profileService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            call(prof, "setLevel", new Class<?>[]{UUID.class, int.class}, id, 25);
            double h0 = asDouble(call(prof, "getHunger", new Class<?>[]{UUID.class}, id));
            call(prof, "applyExertion", new Class<?>[]{UUID.class, double.class}, id, 6.0);
            double h1 = asDouble(call(prof, "getHunger", new Class<?>[]{UUID.class}, id));
            require(h1 < h0, "High-level player hunger did not decrease on exertion");
            call(prof, "eatFood", new Class<?>[]{UUID.class, double.class}, id, 4.0);
            double h2 = asDouble(call(prof, "getHunger", new Class<?>[]{UUID.class}, id));
            require(h2 > h1, "Eating food did not restore hunger");
            return "Hunger " + h0 + " -> " + h1 + " -> " + h2;
        });

        record("T1-F4-05", () -> {
            Object rt = createRuntime("t1-f4-05");
            Object prof = callNoArg(rt, "profileService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            call(prof, "setLevel", new Class<?>[]{UUID.class, int.class}, id, 30);
            double hp0 = asDouble(call(prof, "getHp", new Class<?>[]{UUID.class}, id));
            call(prof, "applyDirectHpDamage", new Class<?>[]{UUID.class, double.class}, id, 5.0);
            double hp1 = asDouble(call(prof, "getHp", new Class<?>[]{UUID.class}, id));
            require(hp1 < hp0, "High-level human HP must still take direct damage");
            return "HP " + hp0 + " -> " + hp1;
        });

        record("T1-F4-06", () -> {
            Object rt = createRuntime("t1-f4-06");
            Object prof = callNoArg(rt, "profileService");
            Object cls = callNoArg(rt, "classService");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            String ui0 = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, id));
            for (String label : new String[]{"힘", "민첩", "마나", "체력", "손재주", "방어도"}) {
                require(ui0.contains(label), "Status UI missing Korean stat label: " + label);
            }
            // Mutate stats, defense, and class and verify rendered text dynamically updates
            call(prof, "grantStatPoints", new Class<?>[]{UUID.class, int.class}, id, 10);
            call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "STR", 5);
            call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "DEF", 5);
            call(cls, "selectStarterClass", new Class<?>[]{UUID.class, String.class}, id, "VANGUARD");
            def.restoreDefense(id, 1000.0);
            String ui1 = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, id));
            require(!ui1.equals(ui0), "Status UI remained static after stat/class changes: " + ui1);
            long strInt = Math.round(asDouble(call(prof, "getStat", new Class<?>[]{UUID.class, String.class}, id, "STR")));
            require(strInt >= 15L, "Expected STR >= 15 after +5 allocation, got " + strInt);
            Pattern strPat = Pattern.compile("(?:힘|STR)\\s*[:=]?\\s*" + strInt + "(?:\\.0+)?(?![0-9])");
            require(strPat.matcher(ui1).find(), "Status UI did not reflect allocated STR (" + strInt + "): " + ui1);
            require(!ui1.contains("방어도:0/0") && !ui1.contains("힘:0"), "Status UI returned stub zeros: " + ui1);
            def.applyHit(new DefenseHitRequest(id, 20.0, HitLocation.TORSO, "ui-check"), ArmorGrade.NONE_SHIRT);
            String ui2 = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, id));
            require(!ui2.equals(ui1), "Status UI did not reflect defense drain: " + ui2);
            return "Dynamic Status UI verified across stats, class, and defense drain";
        });

        record("T2-F4-01", () -> {
            Object rt = createRuntime("t2-f4-01");
            Object prof = callNoArg(rt, "profileService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            call(prof, "grantStatPoints", new Class<?>[]{UUID.class, int.class}, id, 5);
            double before = asDouble(call(prof, "getStat", new Class<?>[]{UUID.class, String.class}, id, "STR"));
            boolean rejected = false;
            try {
                boolean ok = asBool(call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "STR", -3));
                rejected = !ok;
            } catch (Exception ex) {
                rejected = true;
            }
            double after = asDouble(call(prof, "getStat", new Class<?>[]{UUID.class, String.class}, id, "STR"));
            require(rejected && Math.abs(after - before) < 1e-6, "Negative stat allocation mutated STR");
            return "Negative stat allocation rejected safely";
        });

        record("T2-F4-02", () -> {
            Object rt = createRuntime("t2-f4-02");
            Object prof = callNoArg(rt, "profileService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            double before = asDouble(call(prof, "getStat", new Class<?>[]{UUID.class, String.class}, id, "STR"));
            boolean rejected = false;
            try {
                boolean ok = asBool(call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "STR", 1));
                rejected = !ok;
            } catch (Exception ex) {
                rejected = true;
            }
            double after = asDouble(call(prof, "getStat", new Class<?>[]{UUID.class, String.class}, id, "STR"));
            require(rejected && Math.abs(after - before) < 1e-6, "Spent stat with 0 availablePoints");
            return "Zero-point stat spend rejected";
        });

        record("T2-F4-03", () -> {
            Object rt = createRuntime("t2-f4-03");
            Object prof = callNoArg(rt, "profileService");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            call(prof, "grantStatPoints", new Class<?>[]{UUID.class, int.class}, id, 2000);
            call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "DEF", 500);
            call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "VIT", 500);
            double maxDef = def.getMaxDefense(id);
            double maxHp = asDouble(call(prof, "getMaxHp", new Class<?>[]{UUID.class}, id));
            require(Double.isFinite(maxDef) && maxDef > 500.0 && Double.isFinite(maxHp) && maxHp >= 20.0 && maxHp <= 40.0,
                "Expected finite maxDef and humanMaxHp capped <= 40.0, got maxDef=" + maxDef + ", maxHp=" + maxHp);
            return "Extreme stat safe & humanMaxHp capped: maxDef=" + maxDef + ", maxHp=" + maxHp;
        });

        record("T2-F4-04", () -> {
            Object rt = createRuntime("t2-f4-04");
            Object prof = callNoArg(rt, "profileService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            call(prof, "setLevel", new Class<?>[]{UUID.class, int.class}, id, 50);
            call(prof, "applyExertion", new Class<?>[]{UUID.class, double.class}, id, 50.0);
            double hunger = asDouble(call(prof, "getHunger", new Class<?>[]{UUID.class}, id));
            require(hunger == 0.0, "Expected hunger clamped to 0.0, got " + hunger);
            return "Max-level hunger clamps cleanly to 0.0";
        });

        record("T2-F4-05", () -> {
            Object rt = createRuntime("t2-f4-05");
            Object prof = callNoArg(rt, "profileService");
            String msg = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, (Object) null));
            require(msg != null && !msg.isBlank(), "Console/null target status must return graceful message");
            return "Null/console status handled gracefully";
        });

        record("T2-F4-06", () -> {
            Object rt = createRuntime("t2-f4-06");
            Object prof = callNoArg(rt, "profileService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            String ui0 = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, id));
            require(ui0.contains("방어도") && ui0.contains("체력") && ui0.contains("50"), "Initial Lv.1 status text missing defense 50");
            call(prof, "grantStatPoints", new Class<?>[]{UUID.class, int.class}, id, 5);
            call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "VIT", 5);
            String ui1 = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, id));
            require(!ui1.equals(ui0) && ui1.contains("15"), "Self status did not reflect VIT allocation");
            return "Player non-op self status dynamically verified";
        });
    }

    // -----------------------------------------------------------------------
    // F5: Unified Defense Contracts (Direct static bindings!)
    // -----------------------------------------------------------------------
    private void runF5UnifiedDefense() {
        record("T1-F5-01", () -> {
            Object rt = createRuntime("t1-f5-01");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            double d0 = def.getDefense(id);
            DefenseHitResult r1 = def.applyHit(new DefenseHitRequest(id, 10.0, HitLocation.HEAD, "t1"), ArmorGrade.LIGHT);
            require(r1.remainingDefense() < d0, "HEAD hit did not drain pool");
            DefenseHitResult r2 = def.applyHit(new DefenseHitRequest(id, 10.0, HitLocation.TORSO, "t2"), ArmorGrade.LIGHT);
            require(r2.remainingDefense() < r1.remainingDefense(), "TORSO hit did not drain SAME pool");
            DefenseHitResult r3 = def.applyHit(new DefenseHitRequest(id, 10.0, HitLocation.LIMBS, "t3"), ArmorGrade.LIGHT);
            require(r3.remainingDefense() < r2.remainingDefense(), "LIMBS hit did not drain SAME pool");
            return "Single pool drained monotonically: " + d0 + " -> " + r1.remainingDefense() + " -> " + r2.remainingDefense() + " -> " + r3.remainingDefense();
        });

        record("T1-F5-02", () -> {
            Object rt = createRuntime("t1-f5-02");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID pHead = UUID.randomUUID();
            UUID pTorso = UUID.randomUUID();
            UUID pLimbs = UUID.randomUUID();
            DefenseHitResult rh = def.applyHit(new DefenseHitRequest(pHead, 10.0, HitLocation.HEAD, "cmp"), ArmorGrade.MEDIUM);
            DefenseHitResult rtRes = def.applyHit(new DefenseHitRequest(pTorso, 10.0, HitLocation.TORSO, "cmp"), ArmorGrade.MEDIUM);
            DefenseHitResult rl = def.applyHit(new DefenseHitRequest(pLimbs, 10.0, HitLocation.LIMBS, "cmp"), ArmorGrade.MEDIUM);
            double drainH = rh.maxDefense() - rh.remainingDefense();
            double drainT = rtRes.maxDefense() - rtRes.remainingDefense();
            double drainL = rl.maxDefense() - rl.remainingDefense();
            require(drainH > drainT && drainT > drainL,
                "Expected HEAD > TORSO > LIMBS drain, got " + drainH + ", " + drainT + ", " + drainL);
            require(Math.abs((drainH / drainT) - 1.50) < 0.05 && Math.abs((drainL / drainT) - 0.75) < 0.05,
                "HitLocation weights mismatch M1 (1.50/1.00/0.75): ratios " + (drainH / drainT) + ", " + (drainL / drainT));
            return "Drains HEAD=" + drainH + " > TORSO=" + drainT + " > LIMBS=" + drainL;
        });

        record("T1-F5-03", () -> {
            Object rt = createRuntime("t1-f5-03");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            ArmorGrade[] grades = {ArmorGrade.HEAVY, ArmorGrade.MEDIUM, ArmorGrade.LIGHT, ArmorGrade.NONE_SHIRT};
            double[] drains = new double[grades.length];
            for (int i = 0; i < grades.length; i++) {
                UUID pid = UUID.randomUUID();
                DefenseHitResult res = def.applyHit(new DefenseHitRequest(pid, 15.0, HitLocation.TORSO, "amp"), grades[i]);
                drains[i] = res.maxDefense() - res.remainingDefense();
            }
            require(drains[0] < drains[1] && drains[1] < drains[2] && drains[2] < drains[3],
                "Expected drain HEAVY < MEDIUM < LIGHT < NONE_SHIRT, got " + drains[0] + "," + drains[1] + "," + drains[2] + "," + drains[3]);
            // Verify M1 ArmorGrade amps: 2.40, 1.80, 1.35, 1.00
            require(Math.abs(drains[0] - 6.25) < 0.05 && Math.abs(drains[3] - 15.0) < 0.05,
                "Expected HEAVY drain~6.25 (2.40x) and NONE_SHIRT=15.0, got " + drains[0] + ", " + drains[3]);
            return "Armor amp verified (drain HEAVY=" + drains[0] + " < NONE_SHIRT=" + drains[3] + ")";
        });

        record("T1-F5-04", () -> {
            Object rt = createRuntime("t1-f5-04");
            Object prof = callNoArg(rt, "profileService");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            call(prof, "grantStatPoints", new Class<?>[]{UUID.class, int.class}, id, 50);
            call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "DEF", 50);
            def.restoreDefense(id, 10000.0);
            double start = def.getDefense(id);
            DefenseHitResult res = def.applyHit(new DefenseHitRequest(id, 20.0, HitLocation.TORSO, "shirt"), ArmorGrade.NONE_SHIRT);
            require(res.absorbedByDefense() > 0.0 && res.overflowHpDamage() == 0.0 && !res.defenseExhausted() && res.remainingDefense() < start,
                "High-defense shirt failed full absorption: " + res);
            return "High-DEF shirt absorbed full blow; remaining=" + res.remainingDefense();
        });

        record("T1-F5-05", () -> {
            Object rt = createRuntime("t1-f5-05");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            double max = def.getMaxDefense(id);
            DefenseHitResult res = def.applyHit(new DefenseHitRequest(id, max * 5.0 + 50.0, HitLocation.HEAD, "break"), ArmorGrade.NONE_SHIRT);
            require(res.remainingDefense() == 0.0 && res.defenseExhausted() && res.overflowHpDamage() > 0.0,
                "Exhaustion must trigger overflowHpDamage > 0, got " + res);
            return "Overflow HP damage=" + res.overflowHpDamage();
        });

        record("T1-F5-06", () -> {
            Object rt = createRuntime("t1-f5-06");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            def.applyHit(new DefenseHitRequest(id, 20.0, HitLocation.TORSO, "drain"), ArmorGrade.NONE_SHIRT);
            double mid = def.getDefense(id);
            double max = def.getMaxDefense(id);
            def.restoreDefense(id, 5.0);
            double afterSmall = def.getDefense(id);
            require(afterSmall > mid && afterSmall <= max, "restoreDefense(5) failed");
            def.restoreDefense(id, max * 100.0);
            require(Math.abs(def.getDefense(id) - max) < 1e-6, "restoreDefense did not clamp to max");
            return "restoreDefense clamped cleanly to " + max;
        });

        record("T2-F5-01", () -> {
            Object rt = createRuntime("t2-f5-01");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            double max = def.getMaxDefense(id);
            def.applyHit(new DefenseHitRequest(id, max * 10.0, HitLocation.HEAD, "deplete"), ArmorGrade.NONE_SHIRT);
            require(def.getDefense(id) == 0.0, "Defense not depleted to 0");
            DefenseHitResult res = def.applyHit(new DefenseHitRequest(id, 12.0, HitLocation.TORSO, "empty"), ArmorGrade.HEAVY);
            require(res.absorbedByDefense() == 0.0 && res.overflowHpDamage() > 0.0 && res.defenseExhausted(),
                "At defense==0, expected absorbed=0 and overflow>0, got " + res);
            return "Empty defense overflow=" + res.overflowHpDamage();
        });

        record("T2-F5-02", () -> {
            Object rt = createRuntime("t2-f5-02");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            double max = def.getMaxDefense(id);
            def.applyHit(new DefenseHitRequest(id, max * 0.85, HitLocation.TORSO, "prep"), ArmorGrade.NONE_SHIRT);
            double before = def.getDefense(id);
            double raw = max * 2.0;
            DefenseHitResult res = def.applyHit(new DefenseHitRequest(id, raw, HitLocation.HEAD, "cross"), ArmorGrade.NONE_SHIRT);
            double totalConserved = res.absorbedByDefense() + res.overflowHpDamage();
            require(before > 0.0 && res.remainingDefense() == 0.0 && res.defenseExhausted()
                    && res.absorbedByDefense() > 0.0 && res.overflowHpDamage() > 0.0
                    && Math.abs(totalConserved - round2(raw)) < 1e-9,
                "Boundary crossing or conservation invariant failed: " + res);
            return "Partial absorb=" + res.absorbedByDefense() + ", overflow=" + res.overflowHpDamage();
        });

        record("T2-F5-03", () -> {
            Object rt = createRuntime("t2-f5-03");
            Object prof = callNoArg(rt, "profileService");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID pShirt = UUID.randomUUID();
            UUID pHeavy = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, pShirt);
            call(prof, "grantStatPoints", new Class<?>[]{UUID.class, int.class}, pShirt, 80);
            call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, pShirt, "DEF", 80);
            def.restoreDefense(pShirt, 10000.0);

            double heavyMax = def.getMaxDefense(pHeavy);
            def.applyHit(new DefenseHitRequest(pHeavy, heavyMax * 2.0, HitLocation.HEAD, "prep"), ArmorGrade.NONE_SHIRT);
            def.restoreDefense(pHeavy, 2.0);

            DefenseHitResult rShirt = def.applyHit(new DefenseHitRequest(pShirt, 25.0, HitLocation.TORSO, "cmp"), ArmorGrade.NONE_SHIRT);
            DefenseHitResult rHeavy = def.applyHit(new DefenseHitRequest(pHeavy, 25.0, HitLocation.TORSO, "cmp"), ArmorGrade.HEAVY);
            require(rShirt.overflowHpDamage() == 0.0 && !rShirt.defenseExhausted(), "High-DEF shirt should absorb 25");
            require(rHeavy.defenseExhausted() && rHeavy.overflowHpDamage() > 0.0, "Low-DEF heavy should break");
            return "High-DEF shirt intact; low-DEF heavy exhausted";
        });

        record("T2-F5-04", () -> {
            Object rt = createRuntime("t2-f5-04");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            double d0 = def.getDefense(id);
            DefenseHitResult z = def.applyHit(new DefenseHitRequest(id, 0.0, HitLocation.TORSO, "zero"), ArmorGrade.LIGHT);
            require(z.absorbedByDefense() == 0.0 && z.overflowHpDamage() == 0.0 && Math.abs(def.getDefense(id) - d0) < 1e-6,
                "Zero damage changed defense or overflow");
            boolean negRejected = false;
            try {
                DefenseHitResult neg = def.applyHit(new DefenseHitRequest(id, -5.0, HitLocation.TORSO, "neg"), ArmorGrade.LIGHT);
                negRejected = (def.getDefense(id) <= d0 + 1e-6 && neg.absorbedByDefense() == 0.0 && neg.overflowHpDamage() == 0.0);
            } catch (IllegalArgumentException ex) {
                negRejected = true;
            }
            require(negRejected, "Negative rawDamage healed or corrupted state");
            return "Zero/negative rawDamage safe";
        });

        record("T2-F5-05", () -> {
            Object rt = createRuntime("t2-f5-05");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            def.applyHit(new DefenseHitRequest(id, 10.0, HitLocation.TORSO, "prep"), ArmorGrade.NONE_SHIRT);
            double mid = def.getDefense(id);
            try {
                def.restoreDefense(id, -10.0);
            } catch (IllegalArgumentException ignored) {
            }
            require(def.getDefense(id) >= mid - 1e-6, "Negative restore reduced defense");
            def.restoreDefense(id, 999999.0);
            require(Math.abs(def.getDefense(id) - def.getMaxDefense(id)) < 1e-6, "Over-max restore not clamped");
            return "Negative/over-max restore handled safely";
        });

        record("T2-F5-06", () -> {
            Object rt = createRuntime("t2-f5-06");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID p2 = UUID.randomUUID();
            UUID p3 = UUID.randomUUID();
            UUID pBonus = UUID.randomUUID();
            double d = def.getDefense(p2);
            double m = def.getMaxDefense(p2);
            require(Double.isFinite(d) && Double.isFinite(m) && m > 0.0, "Unknown UUID returned invalid defense");
            // Verify 2-arg vs 3-arg applyHit bit-exact parity at bonusMultiplier = 1.0
            DefenseHitResult r2 = def.applyHit(new DefenseHitRequest(p2, 17.3, HitLocation.HEAD, "p2"), ArmorGrade.LIGHT);
            DefenseHitResult r3 = def.applyHit(new DefenseHitRequest(p3, 17.3, HitLocation.HEAD, "p3"), ArmorGrade.LIGHT, 1.0);
            require(Double.compare(r2.absorbedByDefense(), r3.absorbedByDefense()) == 0
                    && Double.compare(r2.overflowHpDamage(), r3.overflowHpDamage()) == 0
                    && Double.compare(r2.remainingDefense(), r3.remainingDefense()) == 0,
                "2-arg vs 3-arg(1.0) applyHit parity failed: " + r2 + " vs " + r3);
            DefenseHitResult rB = def.applyHit(new DefenseHitRequest(pBonus, 17.3, HitLocation.HEAD, "pb"), ArmorGrade.LIGHT, 1.25);
            require(rB.remainingDefense() > r3.remainingDefense(), "3-arg bonusMultiplier > 1.0 did not reduce defense drain");
            return "Unknown UUID + 2-arg/3-arg applyHit parity verified";
        });
    }

    // -----------------------------------------------------------------------
    // F6: Voice-Only Translation & Raw Preservation (TranslationChannel)
    // -----------------------------------------------------------------------
    private void runF6Translation() {
        record("T1-F6-01", () -> {
            Object rt = createRuntime("t1-f6-01");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            Object voice = enumVal(chCls, "VOICE_PLAYER_CHAT");
            String out = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                voice, "도움이 필요합니다", "ko", "en"));
            require(!out.equals("도움이 필요합니다") && !out.isBlank(), "Cross-language VOICE_PLAYER_CHAT was not translated: " + out);
            return "Voice translated: " + out;
        });

        record("T1-F6-02", () -> {
            Object rt = createRuntime("t1-f6-02");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            Object npcVoice = enumVal(chCls, "VOICE_NPC_DIALOGUE");
            String out = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                npcVoice, "Kaelith-vorna!", "k2_native", "ko"));
            require(!out.equals("Kaelith-vorna!") && !out.isBlank(), "VOICE_NPC_DIALOGUE was not translated: " + out);
            return "NPC voice translated: " + out;
        });

        record("T1-F6-03", () -> {
            Object rt = createRuntime("t1-f6-03");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            Object sign = enumVal(chCls, "TEXT_SIGN");
            String raw = "§#Kaelith-Vorna // 12";
            String out = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                sign, raw, "k2_native", "ko"));
            require(raw.equals(out), "TEXT_SIGN text MUST stay raw verbatim, got: " + out);
            return "TEXT_SIGN preserved verbatim";
        });

        record("T1-F6-04", () -> {
            Object rt = createRuntime("t1-f6-04");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            Object book = enumVal(chCls, "TEXT_BOOK_LETTER");
            String raw = "Vorna-tel-arx: 77";
            String out = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                book, raw, "k2_native", "ko"));
            require(raw.equals(out), "TEXT_BOOK_LETTER text MUST stay raw verbatim, got: " + out);
            return "TEXT_BOOK_LETTER preserved verbatim";
        });

        record("T1-F6-05", () -> {
            Object rt = createRuntime("t1-f6-05");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            Object dev = enumVal(chCls, "TEXT_ANCIENT_DEVICE");
            String raw = "◈ ⌬⍙⍜-Ⅶ  [ 004,312 ]  ⏣ ⎊⍧";
            String out = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                dev, raw, "ancient", "ko"));
            require(raw.equals(out) && out.contains("004,312") && out.contains("⌬⍙⍜-Ⅶ"),
                "TEXT_ANCIENT_DEVICE glyphs must stay raw and digits readable, got: " + out);
            return "Device glyphs raw & 004,312 readable";
        });

        record("T2-F6-01", () -> {
            Object rt = createRuntime("t2-f6-01");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            String emptyOut = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "VOICE_PLAYER_CHAT"), "", "ko", "en"));
            String wsOut = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "TEXT_SIGN"), "   ", "ancient", "ko"));
            require("".equals(emptyOut) && "   ".equals(wsOut), "Empty/whitespace handling failed");
            return "Empty/whitespace handled safely";
        });

        record("T2-F6-02", () -> {
            Object rt = createRuntime("t2-f6-02");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            String s = "Help us";
            String voiceOut = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "VOICE_PLAYER_CHAT"), s, "en", "ko"));
            String signOut = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "TEXT_SIGN"), s, "en", "ko"));
            require(!voiceOut.equals(s) && signOut.equals(s),
                "Same text must translate for VOICE_PLAYER_CHAT (" + voiceOut + ") and preserve raw for TEXT_SIGN (" + signOut + ")");
            return "Channel discrimination verified";
        });

        record("T2-F6-03", () -> {
            Object rt = createRuntime("t2-f6-03");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            Object book = enumVal(chCls, "TEXT_BOOK_LETTER");
            String[] pages = {"Page1: ⟁⟊ 10", "Page2: Vorna 205", "Page3: ◈ 99"};
            for (String p : pages) {
                String out = String.valueOf(call(tr, "renderForPlayer",
                    new Class<?>[]{chCls, String.class, String.class, String.class},
                    book, p, "ancient", "ko"));
                require(p.equals(out), "Multi-page TEXT_BOOK_LETTER altered page: " + out);
            }
            return "Multi-page book preserved raw";
        });

        record("T2-F6-04", () -> {
            Object rt = createRuntime("t2-f6-04");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            Object dev = enumVal(chCls, "TEXT_ANCIENT_DEVICE");
            for (String num : new String[]{"0", "999999"}) {
                String raw = "⟊◈:" + num;
                String out = String.valueOf(call(tr, "renderForPlayer",
                    new Class<?>[]{chCls, String.class, String.class, String.class},
                    dev, raw, "ancient", "ko"));
                require(raw.equals(out) && out.contains(num), "Device counter " + num + " altered");
            }
            return "Ancient Device boundary numbers 0 and 999999 preserved";
        });

        record("T2-F6-05", () -> {
            Object rt = createRuntime("t2-f6-05");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            String msg = "안녕하세요, 촌락으로 이동합니다.";
            String out = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "VOICE_PLAYER_CHAT"), msg, "ko", "ko"));
            require(out.contains(msg), "Same-language message corrupted: " + out);
            return "Same-language voice delivered cleanly";
        });
    }

    // -----------------------------------------------------------------------
    // F7: Starter Classes, Advancement, Hidden Class, Codex, Mastery
    // -----------------------------------------------------------------------
    private void runF7ClassesAndCodex() {
        record("T1-F7-01", () -> {
            Object rt = createRuntime("t1-f7-01");
            Object cls = callNoArg(rt, "classService");
            String[] starters = {"SWORDSMAN", "SCOUT", "APPRENTICE_MAGE", "VANGUARD", "ARTISAN"};
            for (String sc : starters) {
                UUID id = UUID.randomUUID();
                boolean ok = asBool(call(cls, "selectStarterClass", new Class<?>[]{UUID.class, String.class}, id, sc));
                String cur = String.valueOf(call(cls, "getCurrentClass", new Class<?>[]{UUID.class}, id));
                require(ok && sc.equalsIgnoreCase(cur), "Starter class selection failed for " + sc + ": " + cur);
            }
            return "All 5 M1 starter classes selected cleanly";
        });

        record("T1-F7-02", () -> {
            Object rt = createRuntime("t1-f7-02");
            Object cls = callNoArg(rt, "classService");
            Object prof = callNoArg(rt, "profileService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            call(cls, "selectStarterClass", new Class<?>[]{UUID.class, String.class}, id, "SWORDSMAN");
            call(prof, "setLevel", new Class<?>[]{UUID.class, int.class}, id, 15);
            boolean adv2 = asBool(call(cls, "advanceClass", new Class<?>[]{UUID.class, String.class}, id, "KNIGHT"));
            String cur2 = String.valueOf(call(cls, "getCurrentClass", new Class<?>[]{UUID.class}, id));
            require(adv2 && "KNIGHT".equalsIgnoreCase(cur2), "Tier-2 advancement failed at Lv.15: " + cur2);
            call(prof, "setLevel", new Class<?>[]{UUID.class, int.class}, id, 30);
            boolean adv3 = asBool(call(cls, "advanceClass", new Class<?>[]{UUID.class, String.class}, id, "BASTION_KNIGHT"));
            String cur3 = String.valueOf(call(cls, "getCurrentClass", new Class<?>[]{UUID.class}, id));
            require(adv3 && "BASTION_KNIGHT".equalsIgnoreCase(cur3), "Tier-3 advancement failed at Lv.30: " + cur3);
            return "Advanced SWORDSMAN -> KNIGHT(15) -> BASTION_KNIGHT(30)";
        });

        record("T1-F7-03", () -> {
            Object rt = createRuntime("t1-f7-03");
            Object cls = callNoArg(rt, "classService");
            Object prof = callNoArg(rt, "profileService");
            String[][] hiddenPairs = {
                {"RELIC_SCHOLAR", "INSIGHT"},
                {"SPIRIT_BOUND", "RESONANCE"},
                {"SSS_ARCHMAGE", "AETHER_AUTHORITY"},
            };
            for (String[] pair : hiddenPairs) {
                UUID id = UUID.randomUUID();
                call(cls, "selectStarterClass", new Class<?>[]{UUID.class, String.class}, id, "APPRENTICE_MAGE");
                if ("SSS_ARCHMAGE".equals(pair[0])) {
                    call(prof, "setLevel", new Class<?>[]{UUID.class, int.class}, id, 45);
                    require(asBool(call(cls, "advanceClass", new Class<?>[]{UUID.class, String.class}, id, "ARCHMAGE")),
                            "SSS candidate must reach ARCHMAGE first");
                    require(asBool(call(cls, "recordCassianTrialRecognition", new Class<?>[]{UUID.class}, id)),
                            "SSS candidate must be recognized before returning");
                }
                boolean unlocked = asBool(call(cls, "unlockHiddenClass", new Class<?>[]{UUID.class, String.class}, id, pair[0]));
                @SuppressWarnings("unchecked")
                Map<String, Double> extra = (Map<String, Double>) call(cls, "getExtraStats", new Class<?>[]{UUID.class}, id);
                require(unlocked && extra.containsKey(pair[1]),
                    "Hidden class " + pair[0] + " did not unlock expected stat " + pair[1] + ": " + extra);
            }
            return "All 3 M1 hidden classes & unique extra stats verified";
        });

        record("T1-F7-04", () -> {
            Object rt1 = createRuntime("t1-f7-04");
            Object cls1 = callNoArg(rt1, "classService");
            UUID id = UUID.randomUUID();
            boolean first = asBool(call(cls1, "recordCodex", new Class<?>[]{UUID.class, String.class}, id, "LIZARDMAN"));
            boolean dup = asBool(call(cls1, "recordCodex", new Class<?>[]{UUID.class, String.class}, id, "LIZARDMAN"));
            require(first && !dup, "Codex failed idempotency check");

            Object rt2 = createRuntime("t1-f7-04");
            Object cls2 = callNoArg(rt2, "classService");
            Collection<?> entries = (Collection<?>) call(cls2, "getCodexEntries", new Class<?>[]{UUID.class}, id);
            require(entries.size() == 1 && entries.contains("LIZARDMAN"), "Codex did not persist");
            return "Codex persisted size=" + entries.size();
        });

        record("T1-F7-05", () -> {
            Object rt = createRuntime("t1-f7-05");
            Object cls = callNoArg(rt, "classService");
            UUID id = UUID.randomUUID();
            call(cls, "addCraftingMasteryXp", new Class<?>[]{UUID.class, int.class}, id, 50);
            int xp = asInt(call(cls, "getCraftingMasteryXp", new Class<?>[]{UUID.class}, id));
            require(xp == 50, "Expected crafting mastery XP=50, got " + xp);
            return "Crafting mastery XP=" + xp;
        });

        record("T2-F7-01", () -> {
            Object rt = createRuntime("t2-f7-01");
            Object cls = callNoArg(rt, "classService");
            Object prof = callNoArg(rt, "profileService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            call(cls, "selectStarterClass", new Class<?>[]{UUID.class, String.class}, id, "SWORDSMAN");
            boolean adv1 = asBool(call(cls, "advanceClass", new Class<?>[]{UUID.class, String.class}, id, "KNIGHT"));
            require(!adv1 && "SWORDSMAN".equalsIgnoreCase(String.valueOf(call(cls, "getCurrentClass", new Class<?>[]{UUID.class}, id))),
                "Lv.1 player should not advance to Tier-2");
            call(prof, "setLevel", new Class<?>[]{UUID.class, int.class}, id, 14);
            boolean adv14 = asBool(call(cls, "advanceClass", new Class<?>[]{UUID.class, String.class}, id, "KNIGHT"));
            String cur14 = String.valueOf(call(cls, "getCurrentClass", new Class<?>[]{UUID.class}, id));
            require(!adv14 && "SWORDSMAN".equalsIgnoreCase(cur14),
                "Lv.14 player must NOT advance to Tier-2 (requires Lv.15), got class=" + cur14);
            call(prof, "setLevel", new Class<?>[]{UUID.class, int.class}, id, 15);
            require(asBool(call(cls, "advanceClass", new Class<?>[]{UUID.class, String.class}, id, "KNIGHT")),
                "Lv.15 should advance to KNIGHT");
            call(prof, "setLevel", new Class<?>[]{UUID.class, int.class}, id, 29);
            boolean adv29 = asBool(call(cls, "advanceClass", new Class<?>[]{UUID.class, String.class}, id, "BASTION_KNIGHT"));
            require(!adv29 && "KNIGHT".equalsIgnoreCase(String.valueOf(call(cls, "getCurrentClass", new Class<?>[]{UUID.class}, id))),
                "Lv.29 player must NOT advance to Tier-3 (requires Lv.30)");
            return "Lv.1/14 Tier-2 and Lv.29 Tier-3 boundaries enforced";
        });

        record("T2-F7-02", () -> {
            Object rt = createRuntime("t2-f7-02");
            Object cls = callNoArg(rt, "classService");
            UUID id = UUID.randomUUID();
            for (int i = 0; i < 5; i++) {
                call(cls, "recordCodex", new Class<?>[]{UUID.class, String.class}, id, "SLIME");
            }
            Collection<?> entries = (Collection<?>) call(cls, "getCodexEntries", new Class<?>[]{UUID.class}, id);
            require(entries.size() == 1, "Duplicate codex entries stored: " + entries.size());
            return "Codex deduplicated across 5 discoveries";
        });

        record("T2-F7-03", () -> {
            Object rt = createRuntime("t2-f7-03");
            Object cls = callNoArg(rt, "classService");
            UUID id = UUID.randomUUID();
            call(cls, "selectStarterClass", new Class<?>[]{UUID.class, String.class}, id, "SWORDSMAN");
            for (String bad : new String[]{"GOD_MODE", "SQUIRE"}) {
                boolean rejected = false;
                try {
                    rejected = !asBool(call(cls, "selectStarterClass", new Class<?>[]{UUID.class, String.class}, id, bad));
                } catch (Exception ex) {
                    rejected = true;
                }
                String cur = String.valueOf(call(cls, "getCurrentClass", new Class<?>[]{UUID.class}, id));
                require(rejected && "SWORDSMAN".equalsIgnoreCase(cur), "Invalid class " + bad + " corrupted profile");
            }
            return "Unknown/legacy class IDs rejected cleanly";
        });

        record("T2-F7-04", () -> {
            Object rt = createRuntime("t2-f7-04");
            Object cls = callNoArg(rt, "classService");
            UUID id = UUID.randomUUID();
            call(cls, "selectStarterClass", new Class<?>[]{UUID.class, String.class}, id, "SWORDSMAN");
            Map<?, ?> extra = (Map<?, ?>) call(cls, "getExtraStats", new Class<?>[]{UUID.class}, id);
            require(extra.isEmpty(), "Regular class should have no hidden extra stats");
            return "Hidden stats isolated for non-hidden class";
        });

        record("T2-F7-05", () -> {
            Object rt = createRuntime("t2-f7-05");
            Object cls = callNoArg(rt, "classService");
            UUID id = UUID.randomUUID();
            try {
                call(cls, "addCraftingMasteryXp", new Class<?>[]{UUID.class, int.class}, id, -20);
            } catch (IllegalArgumentException ignored) {
            }
            int xp = asInt(call(cls, "getCraftingMasteryXp", new Class<?>[]{UUID.class}, id));
            require(xp >= 0, "Negative mastery XP corrupted value: " + xp);
            return "Negative mastery XP safe: xp=" + xp;
        });
    }

    // -----------------------------------------------------------------------
    // F8: First Quest & Native Faction Reputation (valentia_crown, Q001_SOLEIL_WELCOME)
    // -----------------------------------------------------------------------
    private void runF8QuestAndReputation() {
        record("T1-F8-01", () -> {
            Object rt = createRuntime("t1-f8-01");
            Object q = callNoArg(rt, "questService");
            UUID id = UUID.randomUUID();
            String st = String.valueOf(call(q, "acceptFirstQuest", new Class<?>[]{UUID.class}, id));
            String qState = String.valueOf(call(q, "getQuestState", new Class<?>[]{UUID.class, String.class}, id, "Q001_SOLEIL_WELCOME"));
            require("ACTIVE".equalsIgnoreCase(st) && "ACTIVE".equalsIgnoreCase(qState),
                "Expected ACTIVE Q001_SOLEIL_WELCOME, got " + st + " / " + qState);
            return "Q001_SOLEIL_WELCOME state=" + st;
        });

        record("T1-F8-02", () -> {
            Object rt = createRuntime("t1-f8-02");
            Object q = callNoArg(rt, "questService");
            UUID id = UUID.randomUUID();
            int rep0 = asInt(call(q, "getReputation", new Class<?>[]{UUID.class, String.class}, id, "valentia_crown"));
            call(q, "acceptFirstQuest", new Class<?>[]{UUID.class}, id);
            boolean done = asBool(call(q, "completeFirstQuest", new Class<?>[]{UUID.class, boolean.class}, id, true));
            String st = String.valueOf(call(q, "getQuestState", new Class<?>[]{UUID.class, String.class}, id, "Q001_SOLEIL_WELCOME"));
            int rep1 = asInt(call(q, "getReputation", new Class<?>[]{UUID.class, String.class}, id, "valentia_crown"));
            require(done && "COMPLETED".equalsIgnoreCase(st) && rep1 > rep0,
                "Q001_SOLEIL_WELCOME completion failed: done=" + done + ", state=" + st + ", rep=" + rep0 + "->" + rep1);
            return "Q001_SOLEIL_WELCOME COMPLETED; valentia_crown rep " + rep0 + " -> " + rep1;
        });

        record("T1-F8-03", () -> {
            Object rt = createRuntime("t1-f8-03");
            Object q = callNoArg(rt, "questService");
            UUID id = UUID.randomUUID();
            String[] factions = {
                "valentia_crown", "orden_theocracy", "varka_league",
                "drakengard_march", "skalkin_tribes", "elemental_conclave", "pioneer_guild"
            };
            for (String fac : factions) {
                int r0 = asInt(call(q, "getReputation", new Class<?>[]{UUID.class, String.class}, id, fac));
                int rPlus = asInt(call(q, "adjustReputation", new Class<?>[]{UUID.class, String.class, int.class}, id, fac, 25));
                int rMinus = asInt(call(q, "adjustReputation", new Class<?>[]{UUID.class, String.class, int.class}, id, fac, -60));
                require(rPlus > r0 && rMinus < r0, "Reputation shift failed for faction " + fac);
            }
            return "All 7 M1 factions reputation shift verified";
        });

        record("T1-F8-04", () -> {
            Object rt = createRuntime("t1-f8-04");
            Object q = callNoArg(rt, "questService");
            UUID friendly = UUID.randomUUID();
            UUID wary = UUID.randomUUID();
            call(q, "adjustReputation", new Class<?>[]{UUID.class, String.class, int.class}, friendly, "valentia_crown", 60);
            call(q, "adjustReputation", new Class<?>[]{UUID.class, String.class, int.class}, wary, "valentia_crown", -60);
            double pFriendly = asDouble(call(q, "getMerchantPriceMultiplier", new Class<?>[]{UUID.class, String.class}, friendly, "valentia_crown"));
            double pWary = asDouble(call(q, "getMerchantPriceMultiplier", new Class<?>[]{UUID.class, String.class}, wary, "valentia_crown"));
            require(Math.abs(pFriendly - 0.90) < 1e-6 && Math.abs(pWary - 1.25) < 1e-6,
                "Expected FRIENDLY=0.90 & WARY=1.25, got " + pFriendly + " vs " + pWary);
            return "Price multiplier FRIENDLY=0.90 < WARY=1.25";
        });

        record("T1-F8-05", () -> {
            Object rt1 = createRuntime("t1-f8-05");
            Object q1 = callNoArg(rt1, "questService");
            UUID id = UUID.randomUUID();
            int saved = asInt(call(q1, "adjustReputation", new Class<?>[]{UUID.class, String.class, int.class}, id, "valentia_crown", 35));
            call(q1, "saveAll", new Class<?>[]{});

            Object rt2 = createRuntime("t1-f8-05");
            Object q2 = callNoArg(rt2, "questService");
            int loaded = asInt(call(q2, "getReputation", new Class<?>[]{UUID.class, String.class}, id, "valentia_crown"));
            require(saved == loaded, "Reputation did not persist: " + saved + " vs " + loaded);
            return "valentia_crown reputation persisted=" + loaded;
        });

        record("T2-F8-01", () -> {
            Object rt = createRuntime("t2-f8-01");
            Object q = callNoArg(rt, "questService");
            UUID id = UUID.randomUUID();
            String s1 = String.valueOf(call(q, "acceptFirstQuest", new Class<?>[]{UUID.class}, id));
            String s2 = String.valueOf(call(q, "acceptFirstQuest", new Class<?>[]{UUID.class}, id));
            require("ACTIVE".equalsIgnoreCase(s1) && "ACTIVE".equalsIgnoreCase(s2), "Duplicate quest accept changed state");
            return "Duplicate quest accept idempotent";
        });

        record("T2-F8-02", () -> {
            Object rt = createRuntime("t2-f8-02");
            Object q = callNoArg(rt, "questService");
            UUID id = UUID.randomUUID();
            call(q, "acceptFirstQuest", new Class<?>[]{UUID.class}, id);
            boolean done = asBool(call(q, "completeFirstQuest", new Class<?>[]{UUID.class, boolean.class}, id, false));
            String st = String.valueOf(call(q, "getQuestState", new Class<?>[]{UUID.class, String.class}, id, "Q001_SOLEIL_WELCOME"));
            require(!done && "ACTIVE".equalsIgnoreCase(st), "Incomplete objectives allowed quest completion");
            return "Incomplete quest turn-in denied";
        });

        record("T2-F8-03", () -> {
            Object rt = createRuntime("t2-f8-03");
            Object q = callNoArg(rt, "questService");
            UUID id = UUID.randomUUID();
            int hi = asInt(call(q, "adjustReputation", new Class<?>[]{UUID.class, String.class, int.class}, id, "valentia_crown", 999999));
            int lo = asInt(call(q, "adjustReputation", new Class<?>[]{UUID.class, String.class, int.class}, id, "valentia_crown", -999999));
            require(hi <= 1000 && lo >= -1000, "Reputation bounds not clamped: hi=" + hi + ", lo=" + lo);
            return "Reputation clamped cleanly: [" + lo + ", " + hi + "]";
        });

        record("T2-F8-04", () -> {
            Object rt = createRuntime("t2-f8-04");
            Object q = callNoArg(rt, "questService");
            UUID id = UUID.randomUUID();
            int rep = asInt(call(q, "getReputation", new Class<?>[]{UUID.class, String.class}, id, "UNKNOWN_FACTION"));
            double mult = asDouble(call(q, "getMerchantPriceMultiplier", new Class<?>[]{UUID.class, String.class}, id, "UNKNOWN_FACTION"));
            require(rep == 0 && Math.abs(mult - 1.0) < 1e-6, "Unknown faction did not default to 0 / 1.0");
            return "Unknown faction defaulted cleanly to 0 / 1.0";
        });

        record("T2-F8-05", () -> {
            Object rt = createRuntime("t2-f8-05");
            Object q = callNoArg(rt, "questService");
            UUID id = UUID.randomUUID();
            double mult = asDouble(call(q, "getMerchantPriceMultiplier", new Class<?>[]{UUID.class, String.class}, id, "valentia_crown"));
            require(Math.abs(mult - 1.0) < 1e-6, "Neutral rep price multiplier expected 1.0, got " + mult);
            return "Neutral rep multiplier=1.0";
        });
    }

    // -----------------------------------------------------------------------
    // F9: Realistic Combat, Hit Location & RpgModuleHook / CombatIntegrationHook
    // -----------------------------------------------------------------------
    private void runF9CombatAndHook() {
        record("T1-F9-01", () -> {
            Object rt = createRuntime("t1-f9-01");
            Object cmb = callNoArg(rt, "combatService");
            HitLocation loc = (HitLocation) call(cmb, "resolveHitLocation", new Class<?>[]{double.class}, 0.85);
            require(loc == HitLocation.HEAD, "Upper band 0.85 expected HEAD, got " + loc);
            return "0.85 -> HEAD";
        });

        record("T1-F9-02", () -> {
            Object rt = createRuntime("t1-f9-02");
            Object cmb = callNoArg(rt, "combatService");
            HitLocation loc = (HitLocation) call(cmb, "resolveHitLocation", new Class<?>[]{double.class}, 0.55);
            require(loc == HitLocation.TORSO, "Mid band 0.55 expected TORSO, got " + loc);
            return "0.55 -> TORSO";
        });

        record("T1-F9-03", () -> {
            Object rt = createRuntime("t1-f9-03");
            Object cmb = callNoArg(rt, "combatService");
            HitLocation loc = (HitLocation) call(cmb, "resolveHitLocation", new Class<?>[]{double.class}, 0.20);
            require(loc == HitLocation.LIMBS, "Lower band 0.20 expected LIMBS, got " + loc);
            return "0.20 -> LIMBS";
        });

        record("T1-F9-04", () -> {
            Object rt = createRuntime("t1-f9-04");
            Object cmb = callNoArg(rt, "combatService");
            double kbLight = asDouble(call(cmb, "computeKnockbackMagnitude", new Class<?>[]{double.class, ArmorGrade.class}, 10.0, ArmorGrade.NONE_SHIRT));
            double kbHeavy = asDouble(call(cmb, "computeKnockbackMagnitude", new Class<?>[]{double.class, ArmorGrade.class}, 10.0, ArmorGrade.HEAVY));
            require(kbLight > kbHeavy && kbHeavy >= 0.0 && Double.isFinite(kbLight),
                "Realistic weight knockback failed: light=" + kbLight + ", heavy=" + kbHeavy);
            return "Knockback NONE_SHIRT=" + kbLight + " > HEAVY=" + kbHeavy;
        });

        record("T1-F9-05", () -> {
            Object rt = createRuntime("t1-f9-05");
            Class<?> modHookCls = Class.forName("com.isekai.rpg.core.RpgModuleHook");
            Class<?> cmbHookCls = Class.forName("com.isekai.rpg.core.CombatIntegrationHook");
            require(modHookCls.isInstance(rt), "IsekaiRpgRuntime must implement RpgModuleHook");
            boolean hasCombat = asBool(callNoArg(rt, "hasCombatHook"));
            require(hasCombat, "RpgModuleHook.hasCombatHook() must be true");
            Object proxy = Proxy.newProxyInstance(
                cmbHookCls.getClassLoader(),
                new Class<?>[]{cmbHookCls},
                (p, m, a) -> "resolveHitLocation".equals(m.getName()) ? HitLocation.TORSO : 0.0
            );
            call(rt, "registerCombatHook", new Class<?>[]{cmbHookCls}, proxy);
            require(asBool(callNoArg(rt, "hasCombatHook")), "registerCombatHook cleared hasCombatHook()");
            return "RpgModuleHook & CombatIntegrationHook contract verified";
        });

        record("T2-F9-01", () -> {
            Object rt = createRuntime("t2-f9-01");
            Object cmb = callNoArg(rt, "combatService");
            // Exact M1 §10.2 thresholds: HEAD >= 0.78, TORSO in [0.42, 0.78), LIMBS < 0.42
            require(call(cmb, "resolveHitLocation", new Class<?>[]{double.class}, 0.78) == HitLocation.HEAD, "0.78 must be HEAD");
            require(call(cmb, "resolveHitLocation", new Class<?>[]{double.class}, 0.779) == HitLocation.TORSO, "0.779 must be TORSO");
            require(call(cmb, "resolveHitLocation", new Class<?>[]{double.class}, 0.42) == HitLocation.TORSO, "0.42 must be TORSO");
            require(call(cmb, "resolveHitLocation", new Class<?>[]{double.class}, 0.419) == HitLocation.LIMBS, "0.419 must be LIMBS");
            require(call(cmb, "resolveHitLocation", new Class<?>[]{double.class}, 0.0) == HitLocation.LIMBS, "0.0 must be LIMBS");
            require(call(cmb, "resolveHitLocation", new Class<?>[]{double.class}, 1.0) == HitLocation.HEAD, "1.0 must be HEAD");
            return "Exact M1 HitLocation thresholds (0.78 / 0.42) verified";
        });

        record("T2-F9-02", () -> {
            Object rt = createRuntime("t2-f9-02");
            Object cmb = callNoArg(rt, "combatService");
            UUID id = UUID.randomUUID();
            for (String cause : new String[]{"FALL", "FIRE", "LAVA", "POISON", "FALLING_BLOCK"}) {
                DefenseHitResult res = (DefenseHitResult) call(cmb, "resolveEnvironmentalDamage",
                    new Class<?>[]{UUID.class, double.class, String.class, ArmorGrade.class}, id, 4.0, cause, ArmorGrade.LIGHT);
                require(res != null, "Environmental cause " + cause + " returned null");
            }
            return "Environmental damage causes routed cleanly";
        });

        record("T2-F9-03", () -> {
            Object rt = createRuntime("t2-f9-03");
            Object cmb = callNoArg(rt, "combatService");
            double kbZero = asDouble(call(cmb, "computeKnockbackMagnitude", new Class<?>[]{double.class, ArmorGrade.class}, 0.0, ArmorGrade.HEAVY));
            require(Double.isFinite(kbZero) && kbZero == 0.0, "Zero weight produced non-zero or NaN knockback: " + kbZero);
            return "Zero knockback finite 0.0";
        });

        record("T2-F9-04", () -> {
            Object rt = createRuntime("t2-f9-04");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            for (int i = 0; i < 5; i++) {
                DefenseHitResult res = def.applyHit(new DefenseHitRequest(id, 40.0, HitLocation.HEAD, "burst-" + i), ArmorGrade.NONE_SHIRT);
                require(res.remainingDefense() >= 0.0, "Defense went negative in burst");
            }
            require(def.getDefense(id) >= 0.0, "Final defense < 0");
            return "5-hit rapid burst kept defense >= 0";
        });

        record("T2-F9-05", () -> {
            Object rt = createRuntime("t2-f9-05");
            Object cmb = callNoArg(rt, "combatService");
            UUID attacker = UUID.randomUUID();
            UUID target = UUID.randomUUID();
            DefenseHitResult res = (DefenseHitResult) call(cmb, "processCombatHit",
                new Class<?>[]{UUID.class, UUID.class, double.class, double.class, ArmorGrade.class},
                attacker, target, 8.0, 0.6, ArmorGrade.MEDIUM);
            require(res != null && res.absorbedByDefense() >= 0.0, "Combat hit failed");
            return "Combat hook hit processed cleanly";
        });
    }

    // -----------------------------------------------------------------------
    // F10: Entity Intelligence & Doom Counter (10000L threshold, full lists)
    // -----------------------------------------------------------------------
    private void runF10EntityIntelligenceAndDoom() {
        record("T1-F10-01", () -> {
            Object rt = createRuntime("t1-f10-01");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            String[] nonSentient = {
                "SLIME", "KING_SLIME", "MAGMA_CUBE", "SILVERFISH", "ZOMBIE", "SKELETON",
                "SPIDER", "CREEPER", "IRON_GOLEM", "COW", "ANGEL_OF_DOOM", "SCIENTIST_BOSS"
            };
            for (String k : nonSentient) {
                require(!ei.isSentient(k), k + " must be non-sentient (false)");
            }
            return "Non-sentient list (" + nonSentient.length + " keys) -> false";
        });

        record("T1-F10-02", () -> {
            Object rt = createRuntime("t1-f10-02");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            String[] sentient = {
                "PLAYER", "VILLAGER", "WANDERING_TRADER", "PILLAGER", "VINDICATOR", "EVOKER",
                "ILLUSIONER", "WITCH", "PIGLIN", "PIGLIN_BRUTE", "LIZARDMAN", "SKALKIN_WARRIOR",
                "SKALKIN_SHAMAN", "SPIRIT", "FOREST_SPIRIT", "AETHER_SPIRIT", "NPC_HUMAN",
                "BANDIT", "CULTIST", "GOBLIN", "ORC"
            };
            for (String key : sentient) {
                require(ei.isSentient(key), key + " must be sentient (true)");
            }
            return "All " + sentient.length + " M1 sentient entity types -> true";
        });

        record("T1-F10-03", () -> {
            Object rt = createRuntime("t1-f10-03");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            long before = ei.getCounterSnapshot().sentientDeaths();
            for (int i = 0; i < 10; i++) {
                ei.recordEntityDeath("SLIME");
            }
            long after = ei.getCounterSnapshot().sentientDeaths();
            require(after == before, "Non-sentient SLIME incremented sentientDeaths: " + before + " -> " + after);
            return "10 SLIME kills left sentientDeaths=" + after;
        });

        record("T1-F10-04", () -> {
            Object rt = createRuntime("t1-f10-04");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            long before = ei.getCounterSnapshot().sentientDeaths();
            ei.recordEntityDeath("LIZARDMAN");
            ei.recordEntityDeath("SPIRIT");
            long after = ei.getCounterSnapshot().sentientDeaths();
            require(after == before + 2, "Expected +2 sentient deaths, got " + (after - before));
            return "LIZARDMAN + SPIRIT incremented counter by 2";
        });

        record("T1-F10-05", () -> {
            Object rt = createRuntime("t1-f10-05");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            DoomCounterSnapshot snap = ei.getCounterSnapshot();
            require(snap.threshold() > 0 && snap.sentientDeaths() < snap.threshold()
                && !snap.apocalypseTriggered() && !snap.loopStopped(),
                "Below-threshold world state unexpected: " + snap);
            return "Below threshold normal: " + snap.sentientDeaths() + "/" + snap.threshold();
        });

        record("T1-F10-06", () -> {
            Object rt = createRuntime("t1-f10-06");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) {
                ei.recordEntityDeath("LIZARDMAN");
            }
            DoomCounterSnapshot snap = ei.getCounterSnapshot();
            require(snap.sentientDeaths() == thresh && snap.apocalypseTriggered(),
                "Reaching exact threshold " + thresh + " did not set apocalypseTriggered=true: " + snap);
            return "Threshold " + thresh + " triggered apocalypse";
        });

        record("T2-F10-01", () -> {
            Object rt = createRuntime("t2-f10-01");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            require(!ei.isSentient("minecraft:slime") && !ei.isSentient("isekai:king_slime") && !ei.isSentient("SLIME"),
                "Case/namespace normalization failed for slime");
            require(ei.isSentient("isekai:lizardman") && ei.isSentient("minecraft:villager"),
                "Case/namespace normalization failed for sentient entity");
            return "Namespace (minecraft:/isekai:) & case normalization verified";
        });

        record("T2-F10-02", () -> {
            Object rt = createRuntime("t2-f10-02");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            boolean res = ei.isSentient("UNKNOWN_CUSTOM_MOB_XYZ");
            require(!res, "Unknown custom mob defaulted to sentient=true");
            return "Unknown mob safe default=false";
        });

        record("T2-F10-03", () -> {
            Object rt = createRuntime("t2-f10-03");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh - 1; i++) {
                ei.recordEntityDeath("VILLAGER");
            }
            DoomCounterSnapshot snap = ei.getCounterSnapshot();
            require(snap.sentientDeaths() == thresh - 1 && !snap.apocalypseTriggered(),
                "Apocalypse triggered early at threshold-1");
            return "threshold-1 (" + (thresh - 1) + ") stayed normal";
        });

        record("T2-F10-04", () -> {
            Object rt = createRuntime("t2-f10-04");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh - 1; i++) {
                ei.recordEntityDeath("VILLAGER");
            }
            require(!ei.getCounterSnapshot().apocalypseTriggered(), "Early trigger");
            ei.recordEntityDeath("VILLAGER");
            require(ei.getCounterSnapshot().apocalypseTriggered(), "Exact threshold failed to trigger");
            return "Exact threshold boundary verified";
        });

        record("T2-F10-05", () -> {
            Object rt = createRuntime("t2-f10-05");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh + 10; i++) {
                ei.recordEntityDeath("PILLAGER");
            }
            DoomCounterSnapshot snap = ei.getCounterSnapshot();
            require(snap.apocalypseTriggered() && snap.sentientDeaths() >= thresh,
                "Post-threshold state failed: " + snap);
            return "Post-threshold count=" + snap.sentientDeaths();
        });

        record("T2-F10-06", () -> {
            Object rt = createRuntime("t2-f10-06");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService", "intelligenceService");
            long thresh = ei.getCounterSnapshot().threshold();
            require(thresh == 10000L, "Default threshold must be 10000L per M1 §5.3, got " + thresh);
            return "Default M1 threshold validated: " + thresh;
        });
    }

    // -----------------------------------------------------------------------
    // F11: 7 Angels, Scientist, Loop Stop, STAY/RETURN, Join Closure
    // -----------------------------------------------------------------------
    private void runF11Endgame() {
        record("T1-F11-01", () -> {
            Object rt = createRuntime("t1-f11-01");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) {
                ei.recordEntityDeath("LIZARDMAN");
            }
            double corr = asDouble(callNoArg(end, "getCorrosionLevel"));
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            require(corr > 0.0 && angels == 7, "Expected corrosion > 0 and 7 Angels of Doom, got corr=" + corr + ", angels=" + angels);
            return "Corrosion=" + corr + ", angels=" + angels;
        });

        record("T1-F11-02", () -> {
            Object rt = createRuntime("t1-f11-02");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) ei.recordEntityDeath("LIZARDMAN");
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            require(angels == 7, "Expected 7 angels");
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            boolean summoned = asBool(call(end, "summonScientist", new Class<?>[]{boolean.class}, true));
            require(summoned, "Scientist failed to summon after all 7 Angels defeated + remnants/core offered");
            return "Scientist summoned after 7 Angels";
        });

        record("T1-F11-03", () -> {
            Object rt = createRuntime("t1-f11-03");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) ei.recordEntityDeath("LIZARDMAN");
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            call(end, "summonScientist", new Class<?>[]{boolean.class}, true);
            callNoArg(end, "defeatScientist");
            DoomCounterSnapshot snap = ei.getCounterSnapshot();
            boolean persistedDamage = asBool(callNoArg(end, "isWorldDamagePersisted"));
            require(snap.loopStopped() && persistedDamage, "Defeating Scientist must set loopStopped=true and keep damage");
            return "loopStopped=true, damagePersisted=true";
        });

        record("T1-F11-04", () -> {
            Object rt = createRuntime("t1-f11-04");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            UUID pRet = UUID.randomUUID();
            UUID pStay = UUID.randomUUID();
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) ei.recordEntityDeath("LIZARDMAN");
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            call(end, "summonScientist", new Class<?>[]{boolean.class}, true);
            callNoArg(end, "defeatScientist");
            boolean retOk = asBool(call(end, "chooseEndingBranch", new Class<?>[]{UUID.class, String.class, boolean.class}, pRet, "RETURN", true));
            boolean stayOk = asBool(call(end, "chooseEndingBranch", new Class<?>[]{UUID.class, String.class, boolean.class}, pStay, "STAY", false));
            require(retOk && stayOk, "Ending branch selection (RETURN / STAY) failed");
            return "Ending branches RETURN & STAY verified";
        });

        record("T1-F11-05", () -> {
            Object rt = createRuntime("t1-f11-05");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) ei.recordEntityDeath("LIZARDMAN");
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            call(end, "summonScientist", new Class<?>[]{boolean.class}, true);
            callNoArg(end, "defeatScientist");
            UUID brandNew = UUID.randomUUID();
            boolean allowed = asBool(call(end, "canPlayerJoin", new Class<?>[]{UUID.class}, brandNew));
            require(!allowed, "Post-ending new player join must be locked");
            return "Post-ending new-player join locked";
        });

        record("T2-F11-01", () -> {
            Object rt = createRuntime("t2-f11-01");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) ei.recordEntityDeath("LIZARDMAN");
            boolean summoned = asBool(call(end, "summonScientist", new Class<?>[]{boolean.class}, true));
            require(!summoned, "Scientist must NOT summon while Angels remain");
            return "Scientist summon blocked while Angels remain";
        });

        record("T2-F11-02", () -> {
            Object rt = createRuntime("t2-f11-02");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) ei.recordEntityDeath("LIZARDMAN");
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            boolean summoned = asBool(call(end, "summonScientist", new Class<?>[]{boolean.class}, false));
            require(!summoned, "Scientist must NOT summon without remnants & anchor core");
            return "Scientist summon blocked without remnants/core";
        });

        record("T2-F11-03", () -> {
            Object rt = createRuntime("t2-f11-03");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) ei.recordEntityDeath("LIZARDMAN");
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            call(end, "summonScientist", new Class<?>[]{boolean.class}, true);
            callNoArg(end, "defeatScientist");
            ei.recordEntityDeath("VILLAGER");
            require(ei.getCounterSnapshot().loopStopped(), "Loop did not remain stopped after post-ending death");
            return "Loop stayed stopped";
        });

        record("T2-F11-04", () -> {
            Object rt = createRuntime("t2-f11-04");
            Object prof = callNoArg(rt, "profileService");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            UUID existing = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, existing);
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) ei.recordEntityDeath("LIZARDMAN");
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            call(end, "summonScientist", new Class<?>[]{boolean.class}, true);
            callNoArg(end, "defeatScientist");
            boolean existingOk = asBool(call(end, "canPlayerJoin", new Class<?>[]{UUID.class}, existing));
            UUID brandNew = UUID.randomUUID();
            boolean newOk = asBool(call(end, "canPlayerJoin", new Class<?>[]{UUID.class}, brandNew));
            require(existingOk && !newOk, "Existing player should rejoin while brand-new player is blocked");
            return "Existing player allowed, new player blocked";
        });

        record("T2-F11-05", () -> {
            Object rt = createRuntime("t2-f11-05");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            UUID id = UUID.randomUUID();
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) ei.recordEntityDeath("LIZARDMAN");
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            call(end, "summonScientist", new Class<?>[]{boolean.class}, true);
            callNoArg(end, "defeatScientist");
            boolean ok = asBool(call(end, "chooseEndingBranch", new Class<?>[]{UUID.class, String.class, boolean.class}, id, "RETURN", false));
            require(!ok, "Return branch must require SSS-rank Mage availability");
            return "Return branch blocked without SSS-rank Mage";
        });
    }

    // -----------------------------------------------------------------------
    // Tier 3: Cross-Feature Pairwise Interactions
    // -----------------------------------------------------------------------
    private void runTier3CrossFeature() {
        record("T3-01", () -> {
            Object rt = createRuntime("t3-01");
            Object prof = callNoArg(rt, "profileService");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID pShirt = UUID.randomUUID();
            UUID pHeavy = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, pShirt);
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, pHeavy);
            DefenseHitResult rShirt = def.applyHit(new DefenseHitRequest(pShirt, 10.0, HitLocation.HEAD, "t3"), ArmorGrade.NONE_SHIRT);
            DefenseHitResult rHeavy = def.applyHit(new DefenseHitRequest(pHeavy, 10.0, HitLocation.LIMBS, "t3"), ArmorGrade.HEAVY);
            double drainS = rShirt.maxDefense() - rShirt.remainingDefense();
            double drainH = rHeavy.maxDefense() - rHeavy.remainingDefense();
            require(drainS > drainH, "HEAD+NONE_SHIRT must drain more than LIMBS+HEAVY");
            DefenseHitResult brk = def.applyHit(new DefenseHitRequest(pShirt, 10000.0, HitLocation.HEAD, "brk"), ArmorGrade.NONE_SHIRT);
            require(brk.overflowHpDamage() > 0.0, "Overflow HP expected");
            call(prof, "applyExertion", new Class<?>[]{UUID.class, double.class}, pShirt, 3.0);
            require(asDouble(call(prof, "getHunger", new Class<?>[]{UUID.class}, pShirt)) < 20.0, "Hunger must decay");
            return "T3-01 passed";
        });

        record("T3-02", () -> {
            Object rt = createRuntime("t3-02");
            Object prof = callNoArg(rt, "profileService");
            Object cls = callNoArg(rt, "classService");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            String ui0 = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, id));
            call(cls, "selectStarterClass", new Class<?>[]{UUID.class, String.class}, id, "VANGUARD");
            double m0 = def.getMaxDefense(id);
            call(prof, "grantStatPoints", new Class<?>[]{UUID.class, int.class}, id, 10);
            call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, id, "DEF", 10);
            double m1 = def.getMaxDefense(id);
            String ui1 = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, id));
            require(m1 > m0 && ui1.contains("방어도") && !ui1.equals(ui0) && !ui1.contains("방어도:0/0"),
                "DEF scaling not reflected dynamically in maxDefense/status: " + ui1);
            return "maxDefense " + m0 + " -> " + m1;
        });

        record("T3-03", () -> {
            Object rt = createRuntime("t3-03");
            Object q = callNoArg(rt, "questService");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            UUID id = UUID.randomUUID();
            call(q, "acceptFirstQuest", new Class<?>[]{UUID.class}, id);
            String npcLine = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "VOICE_NPC_DIALOGUE"), "Go to the farm", "k2_native", "ko"));
            String signRaw = "§K2-BOARD: 6 Farms";
            String signOut = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "TEXT_SIGN"), signRaw, "k2_native", "ko"));
            require(!npcLine.equals("Go to the farm") && signOut.equals(signRaw), "Quest voice vs sign rule failed");
            return "T3-03 passed";
        });

        record("T3-05", () -> {
            Object rt = createRuntime("t3-05");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object tr = callNoArg(rt, "translationService");
            Object end = callNoArg(rt, "endgameService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            ei.recordEntityDeath("SLIME");
            long c1 = ei.getCounterSnapshot().sentientDeaths();
            ei.recordEntityDeath("LIZARDMAN");
            long c2 = ei.getCounterSnapshot().sentientDeaths();
            require(c1 == 0 && c2 == 1, "Slime vs Lizardman count mismatch");
            String devRaw = "◈ ⌬⍙⍜-Ⅶ  [ 000,00" + c2 + " ]  ⏣ ⎊⍧";
            String devOut = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "TEXT_ANCIENT_DEVICE"), devRaw, "ancient", "ko"));
            require(devOut.equals(devRaw) && devOut.contains("1"), "Device readability/raw check failed");
            long thresh = ei.getCounterSnapshot().threshold();
            long startDeaths = ei.getCounterSnapshot().sentientDeaths();
            long steps = Math.max(0L, thresh - startDeaths);
            for (long i = 0; i < steps; i++) {
                ei.recordEntityDeath("SPIRIT");
            }
            DoomCounterSnapshot snap = ei.getCounterSnapshot();
            require(snap.sentientDeaths() == thresh && snap.apocalypseTriggered(),
                "Expected sentientDeaths==" + thresh + " and apocalypseTriggered=true, got " + snap);
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            require(angels == 7, "Expected 7 angels");
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            call(end, "summonScientist", new Class<?>[]{boolean.class}, true);
            callNoArg(end, "defeatScientist");
            require(ei.getCounterSnapshot().loopStopped() && !asBool(call(end, "canPlayerJoin", new Class<?>[]{UUID.class}, UUID.randomUUID())),
                "Endgame join lock failed");
            return "T3-05 passed";
        });

        record("T3-06", () -> {
            Object rt = createRuntime("t3-06");
            Object pro = callNoArg(rt, "prologueService");
            Object q = callNoArg(rt, "questService");
            UUID id = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            call(pro, "completePrologue", new Class<?>[]{UUID.class}, id);
            double[] sp = (double[]) call(pro, "getArrivalSpawn", new Class<?>[]{UUID.class}, id);
            String qs = String.valueOf(call(q, "acceptFirstQuest", new Class<?>[]{UUID.class}, id));
            require(Math.abs(sp[0] - expectedSpawnX) < 0.01 && Math.abs(sp[2] - expectedSpawnZ) < 0.01 && "ACTIVE".equalsIgnoreCase(qs),
                "Prologue -> Quest flow failed");
            return "T3-06 passed";
        });

        record("T3-07", () -> {
            Object rt = createRuntime("t3-07");
            Object pro = callNoArg(rt, "prologueService");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            UUID id = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            String prompt = String.valueOf(call(pro, "getProloguePrompt", new Class<?>[]{UUID.class}, id));
            String sign = "⟁⟊-404";
            String signOut = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "TEXT_SIGN"), sign, "ancient", "ko"));
            require(!prompt.isBlank() && signOut.equals(sign), "Prologue vs sign preservation failed");
            return "T3-07 passed";
        });

        record("T3-08", () -> {
            Object rt = createRuntime("t3-08");
            Object cmb = callNoArg(rt, "combatService");
            Object q = callNoArg(rt, "questService");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            UUID attacker = UUID.randomUUID();
            UUID villagerId = UUID.randomUUID();
            int rep0 = asInt(call(q, "getReputation", new Class<?>[]{UUID.class, String.class}, attacker, "valentia_crown"));
            call(cmb, "processCombatHit", new Class<?>[]{UUID.class, UUID.class, double.class, double.class, ArmorGrade.class},
                attacker, villagerId, 5.0, 0.5, ArmorGrade.NONE_SHIRT);
            int rep1 = asInt(call(q, "adjustReputation", new Class<?>[]{UUID.class, String.class, int.class}, attacker, "valentia_crown", -20));
            long d0 = ei.getCounterSnapshot().sentientDeaths();
            ei.recordEntityDeath("VILLAGER");
            long d1 = ei.getCounterSnapshot().sentientDeaths();
            require(rep1 < rep0 && d1 == d0 + 1, "Attacking villager cross-feature failed");
            return "T3-08 passed";
        });

        record("T3-09", () -> {
            Object rt = createRuntime("t3-09");
            Object prof = callNoArg(rt, "profileService");
            Object cls = callNoArg(rt, "classService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            String ui0 = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, id));
            call(cls, "unlockHiddenClass", new Class<?>[]{UUID.class, String.class}, id, "RELIC_SCHOLAR");
            @SuppressWarnings("unchecked")
            Map<String, Double> extra = (Map<String, Double>) call(cls, "getExtraStats", new Class<?>[]{UUID.class}, id);
            String ui1 = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, id));
            require(extra.containsKey("INSIGHT") && ui1.contains("방어도") && !ui1.equals(ui0),
                "RELIC_SCHOLAR INSIGHT + dynamic status UI failed");
            return "T3-09 passed";
        });

        record("T3-10", () -> {
            Object rt = createRuntime("t3-10");
            Object cmb = callNoArg(rt, "combatService");
            UUID pA = UUID.randomUUID();
            UUID pB = UUID.randomUUID();
            UUID att = UUID.randomUUID();
            DefenseHitResult rHeavy = (DefenseHitResult) call(cmb, "processCombatHit",
                new Class<?>[]{UUID.class, UUID.class, double.class, double.class, ArmorGrade.class},
                att, pA, 15.0, 0.55, ArmorGrade.HEAVY);
            DefenseHitResult rShirt = (DefenseHitResult) call(cmb, "processCombatHit",
                new Class<?>[]{UUID.class, UUID.class, double.class, double.class, ArmorGrade.class},
                att, pB, 15.0, 0.55, ArmorGrade.NONE_SHIRT);
            double dH = rHeavy.maxDefense() - rHeavy.remainingDefense();
            double dS = rShirt.maxDefense() - rShirt.remainingDefense();
            require(dS > dH, "TORSO drain shirt > heavy failed");
            return "T3-10 passed";
        });

        record("T3-11", () -> {
            // Real cross-feature hamlet arrival + Q001_SOLEIL_WELCOME PATROL_SLIME (0 sentient deaths) vs sentient kill
            Object rt = createRuntime("t3-11");
            Object pro = callNoArg(rt, "prologueService");
            Object q = callNoArg(rt, "questService");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            UUID id = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            call(pro, "completePrologue", new Class<?>[]{UUID.class}, id);
            double[] sp = (double[]) call(pro, "getArrivalSpawn", new Class<?>[]{UUID.class}, id);
            require(Math.abs(sp[0] - expectedSpawnX) < 0.01 && Math.abs(sp[2] - expectedSpawnZ) < 0.01, "Spawn mismatch");
            call(q, "acceptFirstQuest", new Class<?>[]{UUID.class}, id);
            for (int i = 0; i < 3; i++) {
                ei.recordEntityDeath("SLIME");
            }
            require(ei.getCounterSnapshot().sentientDeaths() == 0 && !ei.getCounterSnapshot().apocalypseTriggered(),
                "Q001 PATROL_SLIME kills must NOT increment sentientDeaths");
            require(asBool(call(q, "completeFirstQuest", new Class<?>[]{UUID.class, boolean.class}, id, true)),
                "Q001 completion failed after PATROL_SLIME");
            ei.recordEntityDeath("VILLAGER");
            require(ei.getCounterSnapshot().sentientDeaths() == 1, "Sentient villager death not recorded");
            return "Hamlet Q001 PATROL_SLIME (0 sentient) vs VILLAGER (1 sentient) verified";
        });

        record("T3-12", () -> {
            Object rt = createRuntime("t3-12");
            Object prof = callNoArg(rt, "profileService");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            UUID oldP = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, oldP);
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh; i++) ei.recordEntityDeath("LIZARDMAN");
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            call(end, "summonScientist", new Class<?>[]{boolean.class}, true);
            callNoArg(end, "defeatScientist");
            UUID newP = UUID.randomUUID();
            require(asBool(call(end, "canPlayerJoin", new Class<?>[]{UUID.class}, oldP))
                && !asBool(call(end, "canPlayerJoin", new Class<?>[]{UUID.class}, newP)),
                "Post-ending existing vs new player rule failed");
            return "T3-12 passed";
        });

        record("T3-14", () -> {
            Object rt = createRuntime("t3-14");
            Object prof = callNoArg(rt, "profileService");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID id = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            def.applyHit(new DefenseHitRequest(id, 15.0, HitLocation.TORSO, "t3"), ArmorGrade.NONE_SHIRT);
            double dBefore = def.getDefense(id);
            call(prof, "applyExertion", new Class<?>[]{UUID.class, double.class}, id, 5.0);
            call(prof, "eatFood", new Class<?>[]{UUID.class, double.class}, id, 5.0);
            def.restoreDefense(id, 10.0);
            require(def.getDefense(id) > dBefore, "Defense recovery failed");
            return "T3-14 passed";
        });
    }

    // -----------------------------------------------------------------------
    // Tier 4: Real-World Java Scenarios (S1..S4)
    // -----------------------------------------------------------------------
    private void runTier4Scenarios() {
        record("T4-S1-JAVA", () -> {
            Object rt = createRuntime("t4-s1");
            Object pro = callNoArg(rt, "prologueService");
            Object prof = callNoArg(rt, "profileService");
            Object cls = callNoArg(rt, "classService");
            Object q = callNoArg(rt, "questService");
            UUID id = UUID.randomUUID();
            call(pro, "onPlayerJoin", new Class<?>[]{UUID.class}, id);
            call(pro, "completePrologue", new Class<?>[]{UUID.class}, id);
            double[] spawn = (double[]) call(pro, "getArrivalSpawn", new Class<?>[]{UUID.class}, id);
            require(Math.abs(spawn[0] - expectedSpawnX) < 0.01 && Math.abs(spawn[2] - expectedSpawnZ) < 0.01, "Spawn mismatch");
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, id);
            call(cls, "selectStarterClass", new Class<?>[]{UUID.class, String.class}, id, "SWORDSMAN");
            String ui = String.valueOf(call(prof, "renderStatusText", new Class<?>[]{UUID.class}, id));
            String qs = String.valueOf(call(q, "acceptFirstQuest", new Class<?>[]{UUID.class}, id));
            String qSt = String.valueOf(call(q, "getQuestState", new Class<?>[]{UUID.class, String.class}, id, "Q001_SOLEIL_WELCOME"));
            require(ui.contains("방어도") && "ACTIVE".equalsIgnoreCase(qs) && "ACTIVE".equalsIgnoreCase(qSt),
                "S1 status/quest flow failed");
            return "T4-S1 Java flow passed";
        });

        record("T4-S2", () -> {
            Object rt = createRuntime("t4-s2");
            Object prof = callNoArg(rt, "profileService");
            UnifiedDefenseService def = (UnifiedDefenseService) callNoArg(rt, "defenseService");
            UUID pShirt = UUID.randomUUID();
            UUID pHeavy = UUID.randomUUID();
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, pShirt);
            call(prof, "createOrLoad", new Class<?>[]{UUID.class}, pHeavy);
            call(prof, "grantStatPoints", new Class<?>[]{UUID.class, int.class}, pShirt, 40);
            call(prof, "allocateStat", new Class<?>[]{UUID.class, String.class, int.class}, pShirt, "DEF", 40);
            def.restoreDefense(pShirt, 10000.0);

            DefenseHitResult sLimbs = def.applyHit(new DefenseHitRequest(pShirt, 10.0, HitLocation.LIMBS, "s2"), ArmorGrade.NONE_SHIRT);
            DefenseHitResult sTorso = def.applyHit(new DefenseHitRequest(pShirt, 10.0, HitLocation.TORSO, "s2"), ArmorGrade.NONE_SHIRT);
            DefenseHitResult sHead = def.applyHit(new DefenseHitRequest(pShirt, 10.0, HitLocation.HEAD, "s2"), ArmorGrade.NONE_SHIRT);
            require(sLimbs.overflowHpDamage() == 0.0 && sTorso.overflowHpDamage() == 0.0 && sHead.overflowHpDamage() == 0.0,
                "High-DEF shirt should absorb initial hits");

            DefenseHitResult hHead = def.applyHit(new DefenseHitRequest(pHeavy, 10.0, HitLocation.HEAD, "s2"), ArmorGrade.HEAVY);
            double dHeavyHead = hHead.maxDefense() - hHead.remainingDefense();
            double dShirtHead = sTorso.remainingDefense() - sHead.remainingDefense();
            require(dShirtHead > dHeavyHead, "Shirt should drain faster per rawDamage than Heavy");

            def.applyHit(new DefenseHitRequest(pShirt, 100000.0, HitLocation.HEAD, "s2-brk"), ArmorGrade.NONE_SHIRT);
            DefenseHitResult afterBreak = def.applyHit(new DefenseHitRequest(pShirt, 12.0, HitLocation.TORSO, "s2-after"), ArmorGrade.NONE_SHIRT);
            require(afterBreak.defenseExhausted() && afterBreak.overflowHpDamage() > 0.0, "Post-break hit must overflow to HP");
            return "T4-S2 scenario passed";
        });

        record("T4-S3", () -> {
            Object rt = createRuntime("t4-s3");
            EntityIntelligenceService ei = (EntityIntelligenceService) callNoArg(rt, "entityIntelligenceService");
            Object end = callNoArg(rt, "endgameService");
            for (int i = 0; i < 25; i++) {
                ei.recordEntityDeath("SLIME");
                ei.recordEntityDeath("MAGMA_CUBE");
            }
            require(ei.getCounterSnapshot().sentientDeaths() == 0, "50 non-sentient kills changed counter");
            long thresh = ei.getCounterSnapshot().threshold();
            for (long i = 0; i < thresh - 1; i++) {
                ei.recordEntityDeath(i % 2 == 0 ? "LIZARDMAN" : "SPIRIT");
            }
            require(!ei.getCounterSnapshot().apocalypseTriggered(), "Triggered before threshold");
            ei.recordEntityDeath("PILLAGER");
            require(ei.getCounterSnapshot().apocalypseTriggered() && asDouble(callNoArg(end, "getCorrosionLevel")) > 0.0,
                "Apocalypse + corrosion failed at threshold");
            int angels = asInt(callNoArg(end, "getRemainingAngels"));
            require(angels == 7, "Expected 7 angels");
            for (int i = 0; i < angels; i++) callNoArg(end, "defeatAngel");
            call(end, "summonScientist", new Class<?>[]{boolean.class}, true);
            callNoArg(end, "defeatScientist");
            require(ei.getCounterSnapshot().loopStopped() && asBool(callNoArg(end, "isWorldDamagePersisted")),
                "Loop stop / damage persist failed");
            require(!asBool(call(end, "canPlayerJoin", new Class<?>[]{UUID.class}, UUID.randomUUID())), "New join not locked");
            return "T4-S3 scenario passed";
        });

        record("T4-S4", () -> {
            Object rt = createRuntime("t4-s4");
            Object tr = callNoArg(rt, "translationService");
            Class<?> chCls = Class.forName("com.isekai.rpg.content.TranslationChannel");
            String chat = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "VOICE_PLAYER_CHAT"), "마을 우물 앞에서 만나자", "ko", "en"));
            String npc = String.valueOf(call(tr, "renderForPlayer",
                new Class<?>[]{chCls, String.class, String.class, String.class},
                enumVal(chCls, "VOICE_NPC_DIALOGUE"), "Vorna kel-tara", "k2_native", "ko"));
            String sign = "◈K2-NOTICE-14";
            String book = "Tel-vorna-archive 7";
            String dev = "◈ ⌬⍙⍜-Ⅶ  [ 004,312 ]  ⏣ ⎊⍧";
            require(!chat.equals("마을 우물 앞에서 만나자") && !npc.equals("Vorna kel-tara"), "Voice translation failed");
            require(sign.equals(call(tr, "renderForPlayer", new Class<?>[]{chCls, String.class, String.class, String.class}, enumVal(chCls, "TEXT_SIGN"), sign, "k2_native", "ko")),
                "Sign altered");
            require(book.equals(call(tr, "renderForPlayer", new Class<?>[]{chCls, String.class, String.class, String.class}, enumVal(chCls, "TEXT_BOOK_LETTER"), book, "k2_native", "ko")),
                "Book altered");
            String devOut = String.valueOf(call(tr, "renderForPlayer", new Class<?>[]{chCls, String.class, String.class, String.class}, enumVal(chCls, "TEXT_ANCIENT_DEVICE"), dev, "ancient", "ko"));
            require(dev.equals(devOut) && devOut.contains("004,312"), "Device altered or unreadable digits");
            return "T4-S4 scenario passed";
        });
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    private String buildJson() {
        boolean allOk = outcomes.stream().allMatch(o -> o.passed);
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"harness_ok\": ").append(allOk).append(",\n");
        sb.append("  \"capabilities\": {")
          .append("\"m3_combat\": ").append(capM3Combat).append(", ")
          .append("\"m3_entity\": ").append(capM3Entity).append(", ")
          .append("\"m3_endgame\": ").append(capM3Endgame)
          .append("},\n");
        sb.append("  \"total\": ").append(outcomes.size()).append(",\n");
        sb.append("  \"cases\": [\n");
        for (int i = 0; i < outcomes.size(); i++) {
            CaseOutcome o = outcomes.get(i);
            sb.append("    {\"id\": \"").append(escapeJson(o.id))
              .append("\", \"passed\": ").append(o.passed)
              .append(", \"detail\": \"").append(escapeJson(o.detail)).append("\"}");
            if (i + 1 < outcomes.size()) sb.append(",");
            sb.append("\n");
        }
        sb.append("  ]\n");
        sb.append("}\n");
        return sb.toString();
    }
}
