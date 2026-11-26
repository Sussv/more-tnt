package mc.gianttnt;

import java.io.File;
import java.io.IOException;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

public class GiantTntPlugin extends JavaPlugin {
    private static final float DEFAULT_POWER = 16.0F;
    private static final int MAX_GIVE_AMOUNT = 64;

    private NamespacedKey itemKey;
    private float explosionPower = DEFAULT_POWER;
    private TntListener tntListener;

    @Override
    public void onEnable() {
        itemKey = new NamespacedKey(this, "giant_tnt");
        saveDefaultConfig();
        try {
            explosionPower = readExplosionPower();
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
            getLogger().warning(exception.getMessage() + "。本次启动使用默认强度 " + DEFAULT_POWER);
        }
        tntListener = new TntListener(this);
        getServer().getPluginManager().registerEvents(tntListener, this);
        tntListener.startDisplays();
        getServer().getOnlinePlayers().forEach(this::updateInventoryModels);
    }

    @Override
    public void onDisable() {
        if (tntListener != null) {
            tntListener.stopDisplays();
        }
    }

    float explosionPower() {
        return explosionPower;
    }

    boolean isGiantTnt(ItemStack item) {
        return item != null && item.getType() == Material.TNT
                && item.getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    ItemStack createGiantTnt(int amount) {
        ItemStack item = new ItemStack(Material.TNT, amount);
        markGiantTnt(item);
        return item;
    }

    void markGiantTnt(ItemStack item) {
        item.editMeta(meta -> {
            meta.displayName(Component.text("巨型 TNT", NamedTextColor.RED)
                    .decoration(TextDecoration.ITALIC, false));
            meta.setItemModel(itemKey);
            meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        });
    }

    boolean needsItemModel(ItemStack item) {
        return isGiantTnt(item) && !itemKey.equals(item.getItemMeta().getItemModel());
    }

    void updateInventoryModels(Player player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            updateInventoryModel(player, slot);
        }
    }

    void updateInventoryModel(Player player, int slot) {
        var inventory = player.getInventory();
        if (slot < 0 || slot >= inventory.getSize()) {
            return;
        }
        ItemStack item = inventory.getItem(slot);
        if (needsItemModel(item)) {
            item.editMeta(meta -> meta.setItemModel(itemKey));
            inventory.setItem(slot, item);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("gianttnt.reload")) {
                sender.sendMessage("你没有重载巨型 TNT 配置的权限。");
                return true;
            }
            try {
                explosionPower = readExplosionPower();
                sender.sendMessage("巨型 TNT 配置已重载，爆炸强度为 " + explosionPower + "。");
            } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
                sender.sendMessage("重载失败，继续使用爆炸强度 " + explosionPower + "。" + exception.getMessage());
            }
            return true;
        }
        if (args.length == 0 || args.length > 3 || !args[0].equalsIgnoreCase("give")) {
            return false;
        }
        if (!sender.hasPermission("gianttnt.give")) {
            sender.sendMessage("你没有发放巨型 TNT 的权限。");
            return true;
        }
        Player player;
        if (args.length >= 2) {
            player = getServer().getPlayerExact(args[1]);
            if (player == null) {
                sender.sendMessage("找不到在线玩家 " + args[1] + "。");
                return true;
            }
        } else if (sender instanceof Player self) {
            player = self;
        } else {
            sender.sendMessage("请指定在线玩家，例如 /gianttnt give Steve");
            return true;
        }

        int amount = 1;
        if (args.length == 3) {
            try {
                amount = Integer.parseInt(args[2]);
            } catch (NumberFormatException exception) {
                amount = 0;
            }
            if (amount < 1 || amount > MAX_GIVE_AMOUNT) {
                sender.sendMessage("数量须为 1 到 " + MAX_GIVE_AMOUNT + " 之间的整数。");
                return true;
            }
        }
        int remaining = player.getInventory().addItem(createGiantTnt(amount)).values().stream()
                .mapToInt(ItemStack::getAmount).sum();
        sender.sendMessage("已向 " + player.getName() + " 发放 " + (amount - remaining) + " 个巨型 TNT。"
                + (remaining > 0 ? "背包空间不足，剩余 " + remaining + " 个未发放。" : ""));
        return true;
    }

    private float readExplosionPower() throws IOException, InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.load(new File(getDataFolder(), "config.yml"));
        Object value = config.get("explosion-power", DEFAULT_POWER);
        if (value instanceof Number number) {
            double power = number.doubleValue();
            if (Double.isFinite(power) && power >= 0.0 && power <= 128.0) {
                return (float) power;
            }
        }
        throw new IllegalArgumentException("config.yml 中的 explosion-power 必须是 0 到 128 之间的数值");
    }
}
