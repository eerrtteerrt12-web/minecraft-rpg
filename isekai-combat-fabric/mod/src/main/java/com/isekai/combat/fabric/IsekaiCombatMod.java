package com.isekai.combat.fabric;

import com.isekai.combat.server.CombatServer;
import com.isekai.combat.server.TrainCommand;
import com.isekai.combat.server.platform.GamePlayer;
import com.isekai.combat.server.platform.ModItem;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.serialization.Codec;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.world.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 공용 진입점(서버·클라이언트 둘 다에서 실행). 아이템·개체·소리·메시지를 등록하고,
 * 서버 이벤트를 서버 판정 코드(CombatServer, 예전 Paper 플러그인)로 넘긴다.
 * 싱글플레이(내장 서버)에서도 그대로 돌아간다.
 */
public final class IsekaiCombatMod implements ModInitializer {

    public static final String MOD_ID = "isekaicombat";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    /** 플레이어 성장 데이터(JSON 문자열). 플레이어 저장 파일에 같이 저장되고, 죽어도 유지 */
    public static final AttachmentType<String> PROFILE = AttachmentRegistry.create(Identifier.of(MOD_ID, "profile"),
            b -> b.persistent(Codec.STRING).copyOnDeath());

    private static FabricServer platform;
    private static CombatServer combat;
    /** 부활 위치 판단용: 죽은 위치가 경기장 근처였는가 */
    private static final Map<UUID, Boolean> diedNearArena = new HashMap<>();
    /** 바닐라 물병 사용 횟수(목마름 회복 판정) */
    private static final Map<UUID, Integer> potionUses = new HashMap<>();

    @Override
    public void onInitialize() {
        ModSounds.register();
        ModItems.register();
        ModEntities.register();
        Payloads.register();

        ServerLifecycleEvents.SERVER_STARTED.register(IsekaiCombatMod::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (combat != null) combat.stop();
            combat = null;
            platform = null;
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (combat == null) return;
            platform.tick();
            combat.tick();
            if (server.getTicks() % 10 == 0) checkDrinks(server);
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (combat != null) combat.onJoin(platform.wrap(handler.player));
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (combat == null) return;
            combat.onQuit(platform.wrap(handler.player));
            platform.forget(handler.player.getUuid());
        });

        ServerPlayNetworking.registerGlobalReceiver(Payloads.C2S.ID, (payload, ctx) -> {
            if (combat != null) combat.onClientMessage(platform.wrap(ctx.player()), payload.data());
        });

        // 00번 6장: 바닐라 피해 막기(우리 개체, 전투 모드 중 바닐라 근접 공격)
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (combat == null) return true;
            Entity attacker = source.getAttacker();
            GamePlayer ap = attacker instanceof ServerPlayerEntity sp ? platform.wrap(sp) : null;
            return combat.allowVanillaDamage(entity.getUuid(), attacker == null ? null : attacker.getUuid(), ap);
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (combat == null || !(entity instanceof ServerPlayerEntity sp)) return;
            GamePlayer p = platform.wrap(sp);
            diedNearArena.put(sp.getUuid(), combat.arena().inside(p.feet(), 6));
            combat.onDeath(p);
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (combat == null || alive) return;
            boolean near = Boolean.TRUE.equals(diedNearArena.remove(newPlayer.getUuid()));
            combat.onRespawn(platform.wrap(newPlayer), near);
        });
        EntitySleepEvents.STOP_SLEEPING.register((entity, pos) -> {
            if (combat != null && entity instanceof ServerPlayerEntity sp) combat.onWakeUp(platform.wrap(sp));
        });

        // 전투 모드 중에는 바닐라 공격·사용이 없다(01번 2장). 클라이언트 모드도 막지만 서버에서 한 번 더 막는다
        UseItemCallback.EVENT.register((player, world, hand) -> blockInCombat(player));
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> blockInCombat(player));
        AttackBlockCallback.EVENT.register((player, world, hand, pos, dir) -> blockInCombat(player));
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> blockInCombat(player));
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (entity instanceof ModEntities.PropEntity) return ActionResult.FAIL;
            return blockInCombat(player);
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> dispatcher.register(
                CommandManager.literal("train")
                        .requires(src -> src.hasPermissionLevel(2) || (combat != null && combat.config().train.allowAll))
                        .executes(ctx -> runTrain(ctx, ""))
                        .then(CommandManager.argument("args", StringArgumentType.greedyString())
                                .suggests((ctx, b) -> suggestTrain(b))
                                .executes(ctx -> runTrain(ctx, StringArgumentType.getString(ctx, "args"))))));
    }

    private static void start(MinecraftServer server) {
        platform = new FabricServer(server, LOG);
        combat = new CombatServer(platform);
        // 예전 플러그인: 죽어도 가방·경험치 유지
        server.getGameRules().get(GameRules.KEEP_INVENTORY).set(true, server);
        combat.start();
    }

    private static ActionResult blockInCombat(PlayerEntity player) {
        if (combat != null && player instanceof ServerPlayerEntity sp && combat.inCombat(platform.wrap(sp))) return ActionResult.FAIL;
        return ActionResult.PASS;
    }

    /** ModItems.IsekaiItem 우클릭(서버) */
    static boolean useItem(ServerPlayerEntity player, ModItem kind) {
        return combat != null && combat.useItem(platform.wrap(player), kind);
    }

    /** 바닐라 물약(물병)을 마시면 목마름 회복: 통계 "사용한 횟수"가 늘었는지 본다 */
    private static void checkDrinks(MinecraftServer server) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            int used = p.getStatHandler().getStat(Stats.USED, Items.POTION);
            Integer before = potionUses.put(p.getUuid(), used);
            if (before != null && used > before) combat.onDrinkWater(platform.wrap(p));
        }
    }

    // ------------------------------------------------------------ /train
    private static int runTrain(CommandContext<ServerCommandSource> ctx, String args) {
        if (combat == null) return 0;
        ServerCommandSource src = ctx.getSource();
        ServerPlayerEntity sp = src.getPlayer();
        GamePlayer player = sp == null ? null : platform.wrap(sp);
        TrainCommand.Sender sender = new TrainCommand.Sender() {
            @Override public GamePlayer player() { return player; }

            @Override
            public void reply(String text, GamePlayer.MsgColor color) {
                Formatting f = switch (color) {
                    case GREEN -> Formatting.GREEN;
                    case RED -> Formatting.RED;
                    case GOLD -> Formatting.GOLD;
                    case GRAY -> Formatting.GRAY;
                    default -> Formatting.WHITE;
                };
                Text t = Text.literal(text).formatted(f);
                if (color == GamePlayer.MsgColor.RED) src.sendError(t);
                else src.sendFeedback(() -> t, false);
            }
        };
        String trimmed = args.trim();
        combat.train().execute(sender, trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+"));
        return 1;
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestTrain(SuggestionsBuilder b) {
        if (combat == null) return b.buildFuture();
        String typed = b.getRemaining();
        int lastSpace = typed.lastIndexOf(' ');
        String[] words = (typed + "x").split("\\s+");
        words[words.length - 1] = words[words.length - 1].substring(0, words[words.length - 1].length() - 1);
        String current = words[words.length - 1];
        SuggestionsBuilder sb = b.createOffset(b.getStart() + lastSpace + 1);
        List<String> options = combat.train().complete(words);
        for (String o : options) if (o.startsWith(current)) sb.suggest(o);
        return sb.buildFuture();
    }
}
