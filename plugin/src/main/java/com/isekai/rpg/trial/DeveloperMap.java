package com.isekai.rpg.trial;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Rotation;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

final class DeveloperMap implements Listener {
    private static final int TILE_PIXELS = 128;
    private static final int COLUMNS = 3;
    private static final int ROWS = 2;
    private static final int WIDTH = COLUMNS * TILE_PIXELS;
    private static final int HEIGHT = ROWS * TILE_PIXELS;

    private final JavaPlugin plugin;
    private final NamespacedKey frameKey;
    private final Set<UUID> pending = new HashSet<>();
    private final MapProjection projection;
    private final MapProjection.ImageRect imageRect;
    private final BufferedImage canvas;
    private Board board;

    DeveloperMap(JavaPlugin plugin) {
        this.plugin = plugin;
        frameKey = new NamespacedKey(plugin, "developer_map_tile");
        board = readBoard();
        MapAsset asset = loadAsset();
        projection = asset == null ? null : asset.projection();
        imageRect = projection == null ? null : projection.rect(WIDTH, HEIGHT);
        canvas = asset == null ? null : scaleImage(asset.image());
        plugin.getServer().getScheduler().runTask(plugin, this::restoreLoadedFrames);
    }

    private MapAsset loadAsset() {
        Path data = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        Path image = data.resolve(plugin.getConfig().getString("trial.map.image", "continents-outline-map.png")).normalize();
        Path json = data.resolve(plugin.getConfig().getString("trial.map.projection", "outline-locations.json")).normalize();
        if (!image.startsWith(data) || !json.startsWith(data)) {
            plugin.getLogger().warning("개발 지도 자료는 IsekaiRpg 데이터 폴더에 두어야 합니다.");
            return null;
        }
        try (var reader = Files.newBufferedReader(json)) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            JsonObject origin = root.getAsJsonObject("map_origin");
            JsonObject axis = root.getAsJsonObject("axis");
            if (!"positive_x".equals(axis.get("right").getAsString())
                    || !"positive_z".equals(axis.get("down").getAsString())) {
                throw new IOException("지도는 오른쪽이 X 증가, 아래쪽이 Z 증가여야 합니다.");
            }
            MapProjection transform = new MapProjection(root.get("world").getAsString(),
                    origin.get("x").getAsInt(), origin.get("z").getAsInt(), root.get("width").getAsInt(),
                    root.get("depth").getAsInt(), root.get("pixels_to_blocks").getAsDouble());
            BufferedImage source = ImageIO.read(image.toFile());
            if (source == null || source.getWidth() != transform.sourceWidth() || source.getHeight() != transform.sourceDepth()) {
                throw new IOException("지도 이미지와 투영 자료의 크기가 일치하지 않습니다.");
            }
            return new MapAsset(transform, source);
        } catch (IOException | RuntimeException ex) {
            plugin.getLogger().warning("개발 지도 자료를 열 수 없습니다. " + ex.getMessage());
            return null;
        }
    }

    private BufferedImage scaleImage(BufferedImage source) {
        BufferedImage scaled = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, imageRect.left(), imageRect.top(), imageRect.width(), imageRect.height(), null);
        } finally {
            graphics.dispose();
        }
        return scaled;
    }

    private Board readBoard() {
        ConfigurationSection wall = plugin.getConfig().getConfigurationSection("trial.map.wall");
        if (wall == null || !wall.isString("world") || !wall.isInt("x") || !wall.isInt("y") || !wall.isInt("z")) {
            return null;
        }
        try {
            BlockFace face = BlockFace.valueOf(wall.getString("face", ""));
            if (!isWallFace(face)) {
                return null;
            }
            return new Board(wall.getString("world"), wall.getInt("x"), wall.getInt("y"), wall.getInt("z"), face);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    void install(Player player) {
        if (canvas == null) {
            player.sendMessage("개발 지도 PNG와 투영 자료를 먼저 넣고 서버를 다시 시작하세요.");
            return;
        }
        var ray = player.rayTraceBlocks(6);
        if (ray == null || ray.getHitBlock() == null || !isWallFace(ray.getHitBlockFace())) {
            player.sendMessage("3×2 벽의 좌상단 블록 앞면을 바라보세요.");
            return;
        }
        Block start = ray.getHitBlock();
        World world = start.getWorld();
        Board candidate = new Board(world.getName(), start.getX(), start.getY(), start.getZ(), ray.getHitBlockFace());
        if (board != null && !board.equals(candidate)) {
            player.sendMessage("이미 설치된 지도의 좌상단 벽 블록을 바라보세요.");
            return;
        }
        for (int row = 0; row < ROWS; row++) {
            for (int column = 0; column < COLUMNS; column++) {
                Block back = candidate.back(world, column, row);
                if (!back.getType().isSolid() || !back.getRelative(candidate.face()).getType().isAir()) {
                    player.sendMessage("벽은 3×2 크기의 단단한 블록과 빈 앞 공간이 필요합니다.");
                    return;
                }
            }
        }
        for (int row = 0; row < ROWS; row++) {
            for (int column = 0; column < COLUMNS; column++) {
                int index = row * COLUMNS + column;
                Block front = candidate.back(world, column, row).getRelative(candidate.face());
                Location center = front.getLocation().add(0.5, 0.5, 0.5);
                ItemFrame existing = world.getNearbyEntities(center, 0.55, 0.45, 0.55).stream()
                        .filter(ItemFrame.class::isInstance).map(ItemFrame.class::cast)
                        .filter(frame -> Integer.valueOf(index).equals(tileIndex(frame))).findFirst().orElse(null);
                if (existing != null) {
                    attachRenderer(existing, index);
                    continue;
                }
                world.spawn(center, ItemFrame.class, frame -> {
                    frame.setFacingDirection(candidate.face(), true);
                    frame.setFixed(true);
                    frame.setRotation(Rotation.NONE);
                    frame.getPersistentDataContainer().set(frameKey, PersistentDataType.INTEGER, index);
                    ItemStack item = new ItemStack(Material.FILLED_MAP);
                    MapMeta meta = (MapMeta) item.getItemMeta();
                    meta.setMapView(Bukkit.createMap(world));
                    item.setItemMeta(meta);
                    frame.setItem(item, false);
                    attachRenderer(frame, index);
                });
            }
        }
        board = candidate;
        String path = "trial.map.wall.";
        plugin.getConfig().set(path + "world", board.world());
        plugin.getConfig().set(path + "x", board.x());
        plugin.getConfig().set(path + "y", board.y());
        plugin.getConfig().set(path + "z", board.z());
        plugin.getConfig().set(path + "face", board.face().name());
        plugin.saveConfig();
        player.sendMessage("개발 지도를 설치했습니다. 지도 표면에서 이동할 지점을 우클릭하세요.");
    }

    void open(Player player) {
        World world = board == null ? null : Bukkit.getWorld(board.world());
        if (world == null || canvas == null) {
            player.sendMessage("개발 지도가 설치되지 않았습니다.");
            return;
        }
        Block center = board.back(world, 1, 1);
        for (int distance = 3; distance <= 5; distance++) {
            Block front = center.getRelative(board.face(), distance);
            for (int y = front.getY() - 1; y <= front.getY() + 1; y++) {
                Location stand = SafeArrival.standingAt(world, front.getX(), y, front.getZ());
                if (stand == null) {
                    continue;
                }
                restoreLoadedFrames();
                Vector aim = center.getLocation().add(0.5, 1, 0.5).toVector()
                        .subtract(stand.toVector().add(new Vector(0, player.getEyeHeight(), 0)));
                stand.setDirection(aim);
                if (player.teleport(stand)) {
                    player.sendMessage("지도 표면에서 이동할 지점을 우클릭하세요.");
                }
                return;
            }
        }
        player.sendMessage("지도 앞에 안전한 관람 공간이 없습니다.");
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFramePositionClick(PlayerInteractAtEntityEvent event) {
        if (!(event.getRightClicked() instanceof ItemFrame frame) || tileIndex(frame) == null) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND && onBoard(frame)) {
            click(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFrameUse(PlayerInteractEntityEvent event) {
        if (event.getRightClicked() instanceof ItemFrame frame && tileIndex(frame) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBetweenFrameClick(PlayerInteractEvent event) {
        if (!isBoardClick(event)) {
            return;
        }
        event.setUseItemInHand(Event.Result.DENY);
        event.setUseInteractedBlock(Event.Result.DENY);
        if (event.getHand() == EquipmentSlot.HAND) {
            click(event.getPlayer());
        }
    }

    boolean isBoardClick(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        return board != null && event.getAction() == Action.RIGHT_CLICK_BLOCK && block != null
                && board.contains(block) && event.getBlockFace() == board.face();
    }

    private void click(Player player) {
        if (!player.hasPermission(StarterTrial.DEV_PERMISSION)) {
            player.sendMessage("개발 권한이 필요합니다.");
            return;
        }
        if (projection == null || board == null || !player.getWorld().getName().equals(board.world())) {
            player.sendMessage("지도 범위와 대상 월드가 설정되지 않았습니다.");
            return;
        }
        Location eye = player.getEyeLocation();
        Vector direction = eye.getDirection();
        Vector normal = board.face().getDirection();
        double approach = normal.dot(direction);
        if (approach >= -0.01) {
            return;
        }
        Vector upperLeft = board.upperLeft();
        double distance = upperLeft.clone().subtract(eye.toVector()).dot(normal) / approach;
        if (distance < 0 || distance > 6) {
            return;
        }
        Vector point = eye.toVector().add(direction.multiply(distance)).subtract(upperLeft);
        MapProjection.Destination destination = projection.destination(
                point.dot(board.right()) * TILE_PIXELS, -point.getY() * TILE_PIXELS, imageRect);
        if (destination == null) {
            player.sendMessage("지도 그림 안의 지점을 선택하세요.");
            return;
        }
        World world = Bukkit.getWorld(projection.world());
        if (world == null || !world.getWorldBorder().isInside(new Location(world, destination.x() + 0.5, 0, destination.z() + 0.5))) {
            player.sendMessage("대상 월드가 열려 있지 않거나 월드 경계 밖입니다.");
            return;
        }
        if (!pending.add(player.getUniqueId())) {
            return;
        }
        world.getChunkAtAsync(destination.x() >> 4, destination.z() >> 4, false).whenComplete((chunk, error) -> {
            pending.remove(player.getUniqueId());
            if (!plugin.isEnabled() || !player.isOnline() || !player.hasPermission(StarterTrial.DEV_PERMISSION)) {
                return;
            }
            if (error != null || chunk == null) {
                player.sendMessage("대상 지형이 검증 월드에 내보내지지 않았습니다.");
                return;
            }
            Location landing = SafeArrival.surface(world, destination.x(), destination.z());
            if (landing == null) {
                player.sendMessage("바다 또는 위험한 지면입니다. 안전한 육지 지점을 선택하세요.");
                return;
            }
            landing.setYaw(player.getLocation().getYaw());
            if (player.teleport(landing)) {
                player.sendMessage("지도 이동 · " + world.getName() + " (" + landing.getBlockX()
                        + ", " + landing.getBlockY() + ", " + landing.getBlockZ() + ")");
            }
        });
    }

    @EventHandler
    public void onEntitiesLoaded(EntitiesLoadEvent event) {
        if (board != null && canvas != null && event.getWorld().getName().equals(board.world())) {
            for (var entity : event.getEntities()) {
                if (entity instanceof ItemFrame frame && onBoard(frame)) {
                    attachRenderer(frame, tileIndex(frame));
                }
            }
        }
    }

    private void restoreLoadedFrames() {
        if (board == null || canvas == null) {
            return;
        }
        World world = Bukkit.getWorld(board.world());
        if (world == null) {
            return;
        }
        Location center = board.back(world, 1, 1).getLocation().add(0.5, 0.5, 0.5);
        for (var entity : world.getNearbyEntities(center, 2, 2, 2)) {
            if (entity instanceof ItemFrame frame && onBoard(frame)) {
                attachRenderer(frame, tileIndex(frame));
            }
        }
    }

    private Integer tileIndex(ItemFrame frame) {
        return frame.getPersistentDataContainer().get(frameKey, PersistentDataType.INTEGER);
    }

    private boolean onBoard(ItemFrame frame) {
        Integer tile = tileIndex(frame);
        return board != null && tile != null && tile >= 0 && tile < COLUMNS * ROWS
                && frame.getWorld().getName().equals(board.world()) && frame.getFacing() == board.face()
                && board.back(frame.getWorld(), tile % COLUMNS, tile / COLUMNS).getRelative(board.face())
                    .equals(frame.getLocation().getBlock());
    }

    private void attachRenderer(ItemFrame frame, int index) {
        if (!(frame.getItem().getItemMeta() instanceof MapMeta meta) || !meta.hasMapView()) {
            return;
        }
        MapView view = meta.getMapView();
        if (view == null || view.getRenderers().stream().anyMatch(TileRenderer.class::isInstance)) {
            return;
        }
        for (MapRenderer renderer : view.getRenderers()) {
            view.removeRenderer(renderer);
        }
        view.setTrackingPosition(false);
        view.setLocked(true);
        view.addRenderer(new TileRenderer(canvas.getSubimage(index % COLUMNS * TILE_PIXELS,
                index / COLUMNS * TILE_PIXELS, TILE_PIXELS, TILE_PIXELS)));
    }

    private static boolean isWallFace(BlockFace face) {
        return face == BlockFace.NORTH || face == BlockFace.SOUTH || face == BlockFace.EAST || face == BlockFace.WEST;
    }

    private record MapAsset(MapProjection projection, BufferedImage image) {}

    private record Board(String world, int x, int y, int z, BlockFace face) {
        Vector right() { return new Vector(face.getModZ(), 0, -face.getModX()); }

        Vector upperLeft() {
            return new Vector(x + 0.5, y + 1.0, z + 0.5)
                    .add(face.getDirection().multiply(0.5625)).subtract(right().multiply(0.5));
        }

        Block back(World world, int column, int row) {
            return world.getBlockAt(x + face.getModZ() * column, y - row, z - face.getModX() * column);
        }

        boolean contains(Block block) {
            if (!block.getWorld().getName().equals(world)) {
                return false;
            }
            Vector offset = new Vector(block.getX() - x, block.getY() - y, block.getZ() - z);
            double column = offset.dot(right());
            return offset.dot(face.getDirection()) == 0 && offset.getY() <= 0 && offset.getY() > -ROWS
                    && column >= 0 && column < COLUMNS;
        }
    }

    private static final class TileRenderer extends MapRenderer {
        private final BufferedImage image;
        private boolean drawn;

        TileRenderer(BufferedImage image) {
            this.image = image;
        }

        @Override
        public void render(MapView view, MapCanvas canvas, Player player) {
            if (!drawn) {
                canvas.drawImage(0, 0, image);
                drawn = true;
            }
        }
    }
}
