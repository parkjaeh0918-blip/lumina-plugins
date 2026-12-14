package local.lumina.durability;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.event.player.PlayerItemMendEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.plugin.java.JavaPlugin;

/** Resends authoritative inventory state. Never changes durability or cancels Mending. */
public final class DurabilitySync extends JavaPlugin implements Listener {
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> lastSync = new ConcurrentHashMap<>();
    private Object floodgate;
    private Method isFloodgate;

    @Override public void onEnable() {
        try {
            Class<?> api = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            floodgate = api.getMethod("getInstance").invoke(null);
            isFloodgate = api.getMethod("isFloodgatePlayer", UUID.class);
        } catch (ReflectiveOperationException ex) {
            getLogger().warning("Floodgate API unavailable; durability sync stays disabled (no name-based guessing).");
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("Bedrock durability resync enabled; normal damage and Mending are unchanged.");
    }

    private boolean bedrock(Player player) {
        if (isFloodgate == null || floodgate == null) return false;
        try { return Boolean.TRUE.equals(isFloodgate.invoke(floodgate, player.getUniqueId())); }
        catch (ReflectiveOperationException ex) { return false; }
    }

    private boolean hasElytra(Player player) {
        for (ItemStack item : player.getInventory().getContents())
            if (item != null && item.getType() == Material.ELYTRA) return true;
        return false;
    }

    private void resync(Player player, long delay) {
        if (!bedrock(player)) return;
        UUID id = player.getUniqueId();
        if (!pending.add(id)) return;
        // Player-owned scheduler is required on Folia. Coalesce requests, at most twice/sec.
        long elapsed = System.nanoTime() - lastSync.getOrDefault(id, 0L);
        long ticks = Math.max(delay, elapsed >= 500_000_000L ? 1L : (500_000_000L - elapsed) / 50_000_000L + 1L);
        var task = player.getScheduler().runDelayed(this, scheduled -> {
            pending.remove(id);
            if (!player.isOnline()) return;
            player.updateInventory();
            lastSync.put(id, System.nanoTime());
        }, () -> pending.remove(id), ticks);
        if (task == null) pending.remove(id);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(PlayerItemDamageEvent event) {
        if (event.getItem().getType() == Material.ELYTRA) resync(event.getPlayer(), 2);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void mend(PlayerItemMendEvent event) {
        Player player = event.getPlayer();
        if (event.getItem().getType() != Material.ELYTRA || !bedrock(player)) return;
        int before = event.getItem().getItemMeta() instanceof Damageable meta ? meta.getDamage() : 0;
        getLogger().info("ELYTRA_MEND player=" + player.getName() + " damageBefore=" + before
            + " repairAmount=" + event.getRepairAmount() + " slot=" + event.getSlot());
        resync(player, 2);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void click(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && bedrock(player) && hasElytra(player)) resync(player, 2);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void drag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && bedrock(player) && hasElytra(player)) resync(player, 2);
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void close(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player && bedrock(player) && hasElytra(player)) resync(player, 2);
    }
    @EventHandler public void join(PlayerJoinEvent event) { resync(event.getPlayer(), 20); }
    @EventHandler public void quit(PlayerQuitEvent event) { lastSync.remove(event.getPlayer().getUniqueId()); }
    @Override public void onDisable() { pending.clear(); lastSync.clear(); }
}
