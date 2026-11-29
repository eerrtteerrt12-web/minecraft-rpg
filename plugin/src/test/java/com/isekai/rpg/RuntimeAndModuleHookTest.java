package com.isekai.rpg;

import com.isekai.rpg.core.CombatIntegrationHook;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.RpgModuleHook;
import com.isekai.rpg.defense.HitLocation;
import com.isekai.rpg.entity.DoomCounterSnapshot;
import com.isekai.rpg.entity.EntityIntelligenceService;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

public final class RuntimeAndModuleHookTest {

    public static final class TestCombatModuleHook implements RpgModuleHook {
        @Override
        public String id() {
            return "combat";
        }

        @Override
        public void onRegister(IsekaiRpgRuntime runtime) {
            runtime.registerCombatHook(new CombatIntegrationHook() {
                @Override
                public HitLocation resolveHitLocation(EntityDamageEvent event, Player victim) {
                    return HitLocation.HEAD;
                }

                @Override
                public double applyCombatWeightAndKnockback(EntityDamageEvent event, Player victim, HitLocation location) {
                    return 1.25;
                }
            });
            runtime.registerEntityIntelligenceService(new EntityIntelligenceService() {
                @Override
                public boolean isSentient(String entityKey) {
                    return "VILLAGER".equalsIgnoreCase(entityKey);
                }

                @Override
                public long recordEntityDeath(String entityKey) {
                    return isSentient(entityKey) ? 1L : 0L;
                }

                @Override
                public DoomCounterSnapshot getCounterSnapshot() {
                    return new DoomCounterSnapshot(0L, 10000L, false, false);
                }
            });
        }
    }

    private RuntimeAndModuleHookTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "Runtime.standaloneBootAndPersistenceReload", RuntimeAndModuleHookTest::testStandaloneBootAndReload);
        register(list, "Runtime.m2HasNoFakeCombatHook", RuntimeAndModuleHookTest::testNoFakeCombatHook);
        register(list, "Runtime.serviceLoaderDiscoversRpgModuleHook", RuntimeAndModuleHookTest::testServiceLoaderHookDiscovery);
        return list;
    }

    private static void testStandaloneBootAndReload() throws Exception {
        Path dir = createTempDir("isekai_rt_1_");
        UUID id = UUID.randomUUID();

        try (IsekaiRpgRuntime rt1 = IsekaiRpgPlugin.createStandaloneServices(dir)) {
            rt1.prologueService().onPlayerJoin(id);
            rt1.prologueService().completePrologue(id);
            rt1.profileService().grantStatPoints(id, 5);
            rt1.profileService().allocateStat(id, "VIT", 5);
            rt1.questService().adjustReputation(id, "KINGDOM_2", 75);
        }

        try (IsekaiRpgRuntime rt2 = IsekaiRpgRuntime.create(dir)) {
            assertTrue(rt2.prologueService().isPrologueCompleted(id), "Prologue state reloaded");
            assertEquals(15.0, rt2.profileService().getStat(id, "VIT"), 1e-9, "VIT reloaded");
            assertEquals(75, rt2.questService().getReputation(id, "KINGDOM_2"), "Reputation reloaded");
            assertEquals(0.90, rt2.questService().getMerchantPriceMultiplier(id, "KINGDOM_2"), 1e-9, "Price multiplier reloaded");
        }
    }

    private static void testNoFakeCombatHook() throws Exception {
        Path dir = createTempDir("isekai_rt_2_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            assertFalse(rt.hasModuleHook("combat"), "M2 must NOT fake combat module hook when no provider is present");
            assertTrue(rt.hooks().isEmpty(), "No ServiceLoader hooks loaded in M2-only classpath");
        }
    }

    private static void testServiceLoaderHookDiscovery() throws Exception {
        Path dir = createTempDir("isekai_rt_3_");
        String servicePath = "META-INF/services/com.isekai.rpg.core.RpgModuleHook";
        byte[] serviceBytes = (TestCombatModuleHook.class.getName() + "\n").getBytes(StandardCharsets.UTF_8);

        URL syntheticUrl = URL.of(URI.create("memory://localhost/" + servicePath), new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL u) {
                return new URLConnection(u) {
                    @Override
                    public void connect() {
                    }

                    @Override
                    public InputStream getInputStream() {
                        return new ByteArrayInputStream(serviceBytes);
                    }
                };
            }
        });

        ClassLoader customLoader = new ClassLoader(IsekaiRpgRuntime.class.getClassLoader()) {
            @Override
            public Enumeration<URL> getResources(String name) throws java.io.IOException {
                if (servicePath.equals(name)) {
                    return Collections.enumeration(List.of(syntheticUrl));
                }
                return super.getResources(name);
            }
        };

        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir, customLoader)) {
            assertTrue(rt.hasModuleHook("combat"), "ServiceLoader discovered combat RpgModuleHook");
            assertTrue(rt.combatHook() != null, "onRegister wired CombatIntegrationHook");
            assertTrue(rt.entityIntelligenceService() != null, "onRegister wired EntityIntelligenceService");
            assertTrue(rt.entityIntelligenceService().isSentient("VILLAGER"), "Registered intelligence service active");
        }
    }
}
