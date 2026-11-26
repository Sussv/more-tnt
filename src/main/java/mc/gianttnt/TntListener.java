package mc.gianttnt;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Item;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

final class TntListener implements Listener {
    private static final Pattern BLOCK_MARK = Pattern.compile("block/(\\d{1,2})/(-?\\d{1,5})/(\\d{1,2})");

    private final GiantTntPlugin plugin;
    private final TntDisplays displays;
    private final String markNamespace;
    private final Map<SpawnPoint, PendingSpawn> pendingSpawns = new HashMap<>();
    private final Set<MiningDrop> miningDrops = new HashSet<>();
    private final Map<Block, Long> cleanup = new HashMap<>();
    private boolean scheduled;

    TntListener(GiantTntPlugin plugin) {
        this.plugin = plugin;
        this.displays = new TntDisplays(plugin);
        this.markNamespace = new NamespacedKey(plugin, "block").getNamespace();
    }

    void startDisplays() {
        for (var world : plugin.getServer().getWorlds()) {
            for (Chunk chunk : world.getLoadedChunks()) {
                forEachMarkedBlock(chunk, displays::track);
            }
        }
        plugin.getServer().getScheduler().runTaskTimer(plugin, displays::tick, 1L, 1L);
    }

    void stopDisplays() {
        displays.close();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        forEachMarkedBlock(event.getChunk(), displays::track);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        forEachMarkedBlock(event.getChunk(), displays::forget);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!event.canBuild()) {
            return;
        }
        Block block = event.getBlockPlaced();
        if (block.getType() == Material.TNT && plugin.isGiantTnt(event.getItemInHand())) {
            writeMark(block, ThreadLocalRandom.current().nextLong());
        } else {
            clearMark(block);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPrime(TNTPrimeEvent event) {
        Block block = event.getBlock();
        Long mark = readMark(block);
        if (mark == null) {
            return;
        }
        SpawnPoint point = new SpawnPoint(block.getWorld().getUID(),
                block.getX() + 0.5, block.getY(), block.getZ() + 0.5);
        pendingSpawns.put(point, new PendingSpawn(block, mark));
        queueCleanup(block, mark);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent event) {
        if (event.getBlock().getType() != Material.DISPENSER || !plugin.isGiantTnt(event.getItem())) {
            return;
        }
        // For TNT, Paper interprets the event vector as the absolute spawn position.
        Vector position = event.getVelocity();
        SpawnPoint point = new SpawnPoint(event.getBlock().getWorld().getUID(),
                position.getX(), position.getY(), position.getZ());
        pendingSpawns.put(point, new PendingSpawn(null, null));
        scheduleCleanup();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent event) {
        if (!(event.getEntity() instanceof TNTPrimed tnt)) {
            return;
        }
        Location location = event.getLocation();
        SpawnPoint point = new SpawnPoint(tnt.getWorld().getUID(), location.getX(), location.getY(), location.getZ());
        PendingSpawn pending = pendingSpawns.remove(point);
        if (pending == null) {
            return;
        }
        Block block = pending.block();
        if (block == null || pending.mark().equals(readMark(block))) {
            tnt.setYield(plugin.explosionPower());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Long mark = readMark(block);
        if (mark == null) {
            return;
        }
        if (block.getType() == Material.TNT && event.isDropItems()) {
            // Keep the identity from before the break, when this is still a TNT block.
            miningDrops.add(new MiningDrop(block, event.getPlayer().getUniqueId()));
        }
        queueCleanup(block, mark);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(BlockDropItemEvent event) {
        if (!miningDrops.remove(new MiningDrop(event.getBlock(), event.getPlayer().getUniqueId()))
                || event.getBlockState().getType() != Material.TNT) {
            return;
        }
        for (Item drop : event.getItems()) {
            var stack = drop.getItemStack();
            if (stack.getType() == Material.TNT) {
                plugin.markGiantTnt(stack);
                drop.setItemStack(stack);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        plugin.updateInventoryModels(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventorySlotChange(PlayerInventorySlotChangeEvent event) {
        if (plugin.needsItemModel(event.getNewItemStack())) {
            // Wait until Paper finishes delivering the original inventory update.
            var player = event.getPlayer();
            int slot = event.getSlot();
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    plugin.updateInventoryModel(player, slot);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        moveMarks(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        // Paper supplies the actual movement direction for a retraction that moves blocks.
        moveMarks(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        cleanExplosion(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        cleanExplosion(event.blockList());
    }

    private void cleanExplosion(List<Block> blocks) {
        for (Block block : blocks) {
            if (block.getType() == Material.TNT || block.getType() == Material.MOVING_PISTON) {
                queueCleanupIfMarked(block);
            }
        }
    }

    private void moveMarks(List<Block> blocks, BlockFace direction) {
        Map<Block, Long> destinations = new HashMap<>();
        for (Block source : blocks) {
            Long mark = readMark(source);
            if (source.getType() == Material.TNT) {
                destinations.put(source.getRelative(direction), mark);
            }
            if (mark != null) {
                clearMark(source);
            }
        }
        destinations.forEach((destination, mark) -> {
            if (mark == null) {
                clearMark(destination);
            } else {
                writeMark(destination, mark);
            }
        });
    }

    private void queueCleanupIfMarked(Block block) {
        Long mark = readMark(block);
        if (mark != null) {
            queueCleanup(block, mark);
        }
    }

    private void queueCleanup(Block block, long mark) {
        cleanup.put(block, mark);
        scheduleCleanup();
    }

    private void scheduleCleanup() {
        if (scheduled) {
            return;
        }
        scheduled = true;
        // Prime and dispense add the entity synchronously. The next tick can also
        // confirm whether the original block was removed, even if another plugin cancelled it.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            scheduled = false;
            pendingSpawns.clear();
            miningDrops.clear();
            cleanup.forEach((block, mark) -> {
                if (block.getWorld().isChunkLoaded(block.getX() >> 4, block.getZ() >> 4)
                        && block.getType() != Material.TNT
                        && block.getType() != Material.MOVING_PISTON
                        && mark.equals(readMark(block))) {
                    clearMark(block);
                }
            });
            cleanup.clear();
        });
    }

    private Long readMark(Block block) {
        return block.getChunk().getPersistentDataContainer().get(blockKey(block), PersistentDataType.LONG);
    }

    private void writeMark(Block block, long mark) {
        block.getChunk().getPersistentDataContainer().set(blockKey(block), PersistentDataType.LONG, mark);
        displays.track(block);
    }

    private void clearMark(Block block) {
        block.getChunk().getPersistentDataContainer().remove(blockKey(block));
        displays.forget(block);
    }

    private void forEachMarkedBlock(Chunk chunk, Consumer<Block> action) {
        var data = chunk.getPersistentDataContainer();
        int minY = chunk.getWorld().getMinHeight();
        int maxY = chunk.getWorld().getMaxHeight();
        for (NamespacedKey key : data.getKeys()) {
            if (!markNamespace.equals(key.getNamespace())) {
                continue;
            }
            var match = BLOCK_MARK.matcher(key.getKey());
            if (!match.matches() || !data.has(key, PersistentDataType.LONG)) {
                continue;
            }
            int x = Integer.parseInt(match.group(1));
            int y = Integer.parseInt(match.group(2));
            int z = Integer.parseInt(match.group(3));
            if (x < 16 && z < 16 && y >= minY && y < maxY) {
                action.accept(chunk.getBlock(x, y, z));
            }
        }
    }

    private NamespacedKey blockKey(Block block) {
        return new NamespacedKey(plugin, "block/" + (block.getX() & 15) + "/" + block.getY() + "/" + (block.getZ() & 15));
    }

    private record SpawnPoint(UUID world, double x, double y, double z) {
    }

    private record PendingSpawn(Block block, Long mark) {
    }

    private record MiningDrop(Block block, UUID player) {
    }
}
