package mc.gianttnt;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

final class TntDisplays {
    private static final int RECHECK_INTERVAL = 20;
    private static final BlockFace[] FACES = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN
    };
    // Keep the render just outside the opaque TNT faces to prevent flickering.
    private static final float MODEL_SCALE = 1.002F;

    private final ItemStack displayItem;
    private final Map<Block, ItemDisplay> tracked = new HashMap<>();
    private final Set<Block> pending = new HashSet<>();
    private int ticks;

    TntDisplays(GiantTntPlugin plugin) {
        displayItem = plugin.createGiantTnt(1);
        displayItem.editMeta(meta -> meta.setItemModel(new NamespacedKey(plugin, "giant_tnt")));
    }

    void track(Block block) {
        if (!tracked.containsKey(block)) {
            tracked.put(block, null);
            pending.add(block);
        }
    }

    void forget(Block block) {
        pending.remove(block);
        var display = tracked.remove(block);
        if (display != null) {
            display.remove();
        }
    }

    void tick() {
        if (++ticks == RECHECK_INTERVAL) {
            ticks = 0;
            pending.addAll(tracked.keySet());
        }
        if (pending.isEmpty()) {
            return;
        }
        // Entity creation can invoke other plugins before it returns.
        var batch = Set.copyOf(pending);
        pending.clear();
        batch.forEach(this::reconcile);
    }

    void close() {
        Set.copyOf(tracked.keySet()).forEach(this::forget);
    }

    private void reconcile(Block block) {
        if (!tracked.containsKey(block)) {
            return;
        }
        var world = block.getWorld();
        if (!world.isChunkLoaded(block.getX() >> 4, block.getZ() >> 4)) {
            forget(block);
            return;
        }
        if (block.getType() == Material.MOVING_PISTON) {
            // The vanilla moving block renders while the piston finishes its move.
            forget(block);
            track(block);
            return;
        }
        if (block.getType() != Material.TNT) {
            forget(block);
            return;
        }
        var current = tracked.get(block);
        Display.Brightness brightness = surfaceBrightness(block);
        if (current != null && current.isValid()) {
            if (!brightness.equals(current.getBrightness())) {
                current.setBrightness(brightness);
            }
            return;
        }
        // Jade finds display entities whose position is inside the targeted block.
        var center = new Location(world, block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5);
        var display = world.spawn(center, ItemDisplay.class, entity -> {
            // Only the TNT mark is saved. Rebuild the render when its chunk loads.
            entity.setPersistent(false);
            entity.setItemStack(displayItem.clone());
            entity.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            entity.setBrightness(brightness);
            entity.setTransformation(new Transformation(
                    new Vector3f(), new AxisAngle4f(), new Vector3f(MODEL_SCALE), new AxisAngle4f()));
        });
        if (tracked.containsKey(block) && block.getType() == Material.TNT) {
            tracked.put(block, display);
        } else {
            display.remove();
        }
    }

    private static Display.Brightness surfaceBrightness(Block block) {
        var world = block.getWorld();
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();
        int blockLight = 0;
        int skyLight = 0;
        // The entity's anchor is inside opaque TNT. Sample the surrounding light instead.
        for (BlockFace face : FACES) {
            int x = block.getX() + face.getModX();
            int y = block.getY() + face.getModY();
            int z = block.getZ() + face.getModZ();
            if (y >= minY && y < maxY && world.isChunkLoaded(x >> 4, z >> 4)) {
                var neighbor = world.getBlockAt(x, y, z);
                blockLight = Math.max(blockLight, neighbor.getLightFromBlocks());
                skyLight = Math.max(skyLight, neighbor.getLightFromSky());
            }
        }
        return new Display.Brightness(blockLight, skyLight);
    }
}
